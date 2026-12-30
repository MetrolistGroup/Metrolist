/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.desktop.update

import com.metrolist.desktop.utils.startDesktopRestartHelper
import com.metrolist.shared.BuildConfig
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.update_not_published_stable
import com.metrolist.shared.network.sharedOkHttpClient
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.update.NIGHTLY_TAG
import com.metrolist.shared.update.ReleaseVersion
import com.metrolist.shared.update.checkNightly
import com.metrolist.shared.update.followsNightlyUpdates
import com.metrolist.shared.utils.OsUtil
import com.sun.jna.platform.win32.Advapi32Util
import com.sun.jna.platform.win32.WinReg
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import okhttp3.Call
import okhttp3.Request
import org.jetbrains.compose.resources.getString
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.io.OutputStream
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.LinkOption
import java.nio.file.Path
import java.nio.file.StandardCopyOption
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.BasicFileAttributes
import java.security.MessageDigest

object DesktopUpdateManager {
    private const val API_BASE = "https://api.github.com/repos/MetrolistGroup/Metrolist"
    internal const val RELEASES_URL = "$API_BASE/releases?per_page=50"
    private const val REGISTRY_PATH = "Software\\Metrolist\\Desktop"
    private const val MAX_MANAGER_BYTES = 128L * 1024 * 1024
    private const val MAX_APPIMAGE_BYTES = 1L shl 30

    private val client = sharedOkHttpClient
    private val json = Json { ignoreUnknownKeys = true }
    private val mutableDownloadProgress = MutableStateFlow<Int?>(null)
    val downloadProgress = mutableDownloadProgress.asStateFlow()

    @Volatile private var activeDownload: Call? = null

    data class RecoveryRelease(
        val tag: String,
        val assetDigest: String?,
        val version: String,
        val url: String,
        val inApp: Boolean,
    )

    suspend fun checkForRecovery(): Result<RecoveryRelease?> =
        withContext(Dispatchers.IO) {
            runCatching {
                val releasesJson = getReleaseJson(RELEASES_URL)
                // A crash offers the nightly even on the stable channel, since it may already carry the fix.
                (findUpdate(releasesJson, BuildConfig.APP_VERSION) ?: newNightly(parseReleases(releasesJson), confirm = false))
                    ?.let {
                        RecoveryRelease(
                            it.tagName,
                            it.installAsset?.digest,
                            it.version,
                            it.url,
                            it.canInstall(installation()),
                        )
                    }
            }
        }

    suspend fun check(): Result<List<GitHubDesktopRelease>> =
        withContext(Dispatchers.IO) {
            runCatching {
                Settings.shared.lastUpdateCheckAttemptTimestamp = System.currentTimeMillis()
                val releases = parseReleases(getReleaseJson(RELEASES_URL))
                currentCoroutineContext().ensureActive()
                Settings.shared.cachedUpdateReleasesJson = json.encodeToString(releases)
                Settings.shared.lastUpdateCheckTimestamp = System.currentTimeMillis()
                releases
            }.onFailure { if (it is CancellationException) throw it }
        }

    suspend fun cachedReleases(): List<GitHubDesktopRelease> =
        withContext(Dispatchers.IO) {
            runCatching {
                if (Settings.shared.updateCacheSource != "desktop-github-releases-metrolist-v1") {
                    Settings.shared.cachedUpdateReleasesJson = ""
                    Settings.shared.lastUpdateCheckTimestamp = 0L
                    Settings.shared.lastUpdateCheckAttemptTimestamp = 0L
                    Settings.shared.updateCacheSource = "desktop-github-releases-metrolist-v1"
                }
                parseReleases(Settings.shared.cachedUpdateReleasesJson)
            }.getOrDefault(emptyList())
        }

    internal fun parseReleases(releasesJson: String): List<GitHubDesktopRelease> =
        json
            .decodeFromString<List<GitHubDesktopRelease>>(releasesJson)
            .filter { !it.draft && (ReleaseVersion.parse(it.version) != null || it.isNightly) }
            .sortedByDescending { ReleaseVersion.parse(it.version) }

    /** The nightly when it differs from the installed package and this platform has a build. */
    internal fun newNightly(
        releases: List<GitHubDesktopRelease>,
        confirm: Boolean,
        currentVersion: String = BuildConfig.APP_VERSION,
    ): GitHubDesktopRelease? {
        val nightly = releases.firstOrNull { it.isNightly } ?: return null
        val asset = nightly.nightlyAsset ?: return null
        val result = checkNightly(currentVersion, nightly.targetCommit, asset.digest, Settings.shared.installedNightlyDigest)
        if (confirm) Settings.shared.installedNightlyDigest = result.installedDigest
        return nightly.takeIf { result.available }
    }

    internal fun availableUpdate(releases: List<GitHubDesktopRelease>): GitHubDesktopRelease? =
        releases.firstOrNull { isNewerDesktopVersion(it.version, BuildConfig.APP_VERSION) }
            ?: newNightly(releases, confirm = true)
                ?.takeIf { followsNightlyUpdates(Settings.shared.updateChannel, BuildConfig.APP_VERSION) }

    internal fun findUpdate(
        releasesJson: String,
        currentVersion: String,
        includePrereleases: Boolean = true,
    ): GitHubDesktopRelease? =
        parseReleases(releasesJson)
            .firstOrNull { (includePrereleases || !it.prerelease) && isNewerDesktopVersion(it.version, currentVersion) }

    suspend fun canInstall(release: GitHubDesktopRelease): Boolean = withContext(Dispatchers.IO) { release.canInstall(installation()) }

    fun cancelDownload() {
        activeDownload?.cancel()
    }

    /**
     * Installs the release under [tag]. The nightly tag is rebuilt in place, so a nightly needs [assetDigest] to bind
     * the download to the package that was offered.
     */
    suspend fun downloadAndLaunch(
        tag: String,
        assetDigest: String?,
        onLaunched: suspend () -> Unit = {},
    ): Result<Unit> =
        withContext(Dispatchers.IO) {
            mutableDownloadProgress.value = null
            try {
                runCatching {
                    val installation = checkNotNull(installation()) { "Metrolist installation was not found" }
                    val release =
                        json.decodeFromString<GitHubDesktopRelease>(getReleaseJson("$API_BASE/releases/tags/$tag", installing = true))
                    val errorMsg = getString(Res.string.update_not_published_stable)
                    check(release.tagName == tag && release.canInstall(installation)) { errorMsg }
                    val asset = checkNotNull(release.installAsset) { "Release $tag has no update for this platform" }
                    check(assetDigest != null || !release.isNightly) { "The offered nightly has no digest" }
                    check(assetDigest == null || asset.digest == assetDigest) { "Release $tag changed after it was offered" }
                    check(asset.state == "uploaded") { "The update is not ready" }
                    val expectedDigest = parseGitHubSHA256(asset.digest)
                    when (installation) {
                        is DesktopInstallation.Windows -> installWindowsUpdate(installation.root, asset, expectedDigest, onLaunched)
                        is DesktopInstallation.AppImage -> installAppImageUpdate(installation, release, asset, expectedDigest, onLaunched)
                    }
                }.onFailure { if (it is CancellationException) throw it }
            } finally {
                activeDownload = null
            }
        }

    private suspend fun installWindowsUpdate(
        root: Path,
        asset: GitHubDesktopAsset,
        expectedDigest: ByteArray,
        onLaunched: suspend () -> Unit,
    ) {
        check(asset.size in 1..MAX_MANAGER_BYTES) { "The update manager has an invalid size" }
        val managerDirectory = root.resolve("manager")
        Files.createDirectories(managerDirectory)
        val partial = managerDirectory.resolve("MetrolistManager.new.exe")
        val destination = managerDirectory.resolve("MetrolistManager.exe")
        Files.deleteIfExists(partial)
        try {
            downloadVerified(asset, partial, expectedDigest)
            Files.move(
                partial,
                destination,
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
        } finally {
            Files.deleteIfExists(partial)
        }

        currentCoroutineContext().ensureActive()
        withContext(NonCancellable) {
            ProcessBuilder(
                destination.toString(),
                "update",
                "--pid",
                ProcessHandle.current().pid().toString(),
            ).directory(managerDirectory.toFile()).start()
            onLaunched()
        }
    }

    private suspend fun installAppImageUpdate(
        installation: DesktopInstallation.AppImage,
        release: GitHubDesktopRelease,
        asset: GitHubDesktopAsset,
        expectedDigest: ByteArray,
        onLaunched: suspend () -> Unit,
    ) {
        check(asset.size in 1..MAX_APPIMAGE_BYTES) { "The AppImage has an invalid size" }
        val target = installation.path
        val parent = checkNotNull(target.parent)
        val partial = Files.createTempFile(parent, ".metrolist-", ".download")
        try {
            // Closing the crash window exits the process without unwinding this coroutine.
            partial.toFile().deleteOnExit()
            if (!tryAssembleZsync(release, asset, target, partial, expectedDigest)) {
                downloadVerified(asset, partial, expectedDigest)
            }
            currentCoroutineContext().ensureActive()
            Files.setPosixFilePermissions(partial, Files.getPosixFilePermissions(target, LinkOption.NOFOLLOW_LINKS))
            check(Files.isExecutable(partial)) { "The updated AppImage cannot be executed" }
            FileChannel.open(partial, StandardOpenOption.WRITE).use { it.force(true) }
            val command =
                buildList {
                    add(target.toString())
                    // The AppImage runtime consumes this flag before launching Metrolist.
                    if (installation.extracted) add("--appimage-extract-and-run")
                }
            currentCoroutineContext().ensureActive()
            // Start the waiting helper before replacement so a launch failure leaves the old image intact.
            withContext(NonCancellable) {
                val helper = startDesktopRestartHelper(command)
                try {
                    check(RunningAppImage.current() == installation) { "The AppImage changed during the update" }
                    Files.move(partial, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
                } catch (error: Exception) {
                    helper.destroyForcibly()
                    throw error
                }
                syncDirectory(parent)
                onLaunched()
            }
        } finally {
            val _ = runCatching { Files.deleteIfExists(partial) }
        }
    }

    private suspend fun tryAssembleZsync(
        release: GitHubDesktopRelease,
        asset: GitHubDesktopAsset,
        source: Path,
        destination: Path,
        expectedDigest: ByteArray,
    ): Boolean {
        val zsyncAsset =
            release.assets.singleOrNull { it.name == "${asset.name}.zsync" && it.state == "uploaded" }
                ?: return false
        if (zsyncAsset.size !in 1..MAX_ZSYNC_CONTROL_BYTES) return false
        return try {
            val output = ByteArrayOutputStream(zsyncAsset.size.toInt())
            downloadTo(zsyncAsset, output, parseGitHubSHA256(zsyncAsset.digest)) {}
            val control = parseZsyncControlFile(output.toByteArray())
            check(control.length == asset.size) { "The zsync control file is for another AppImage" }
            assembleZsync(
                control = control,
                source = source,
                destination = destination,
                dataUrl = asset.downloadUrl,
                onCall = { activeDownload = it },
            ) { knownBytes, totalBytes ->
                if (totalBytes > 0) {
                    mutableDownloadProgress.value = ((knownBytes * 100) / totalBytes).toInt().coerceIn(0, 100)
                }
            }
            Files.newInputStream(destination).use { input ->
                copyVerifiedUpdate(input, OutputStream.nullOutputStream(), asset.size, expectedDigest) {}
            }
            true
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            currentCoroutineContext().ensureActive()
            mutableDownloadProgress.value = null
            false
        }
    }

    private fun syncDirectory(path: Path) {
        val _ =
            runCatching {
                FileChannel.open(path, StandardOpenOption.READ).use { it.force(true) }
            }
    }

    private suspend fun getReleaseJson(
        url: String,
        installing: Boolean = false,
    ): String {
        val request =
            Request
                .Builder()
                .url(url)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2026-03-10")
                .header("User-Agent", "Metrolist-Desktop/${BuildConfig.APP_VERSION}")
                .build()
        val call = client.newCall(request)
        if (installing) activeDownload = call
        currentCoroutineContext().ensureActive()
        return call.execute().use { response ->
            check(response.isSuccessful) { "GitHub returned ${response.code}" }
            checkNotNull(response.body).string()
        }
    }

    private suspend fun downloadVerified(
        asset: GitHubDesktopAsset,
        destination: Path,
        expectedDigest: ByteArray,
    ) {
        Files
            .newOutputStream(destination, StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING, LinkOption.NOFOLLOW_LINKS)
            .buffered()
            .use { output ->
                downloadTo(asset, output, expectedDigest) { mutableDownloadProgress.value = it }
            }
    }

    private suspend fun downloadTo(
        asset: GitHubDesktopAsset,
        output: OutputStream,
        expectedDigest: ByteArray,
        onProgress: (Int) -> Unit,
    ) {
        val request =
            Request
                .Builder()
                .url(asset.downloadUrl)
                .header("User-Agent", "Metrolist-Desktop/${BuildConfig.APP_VERSION}")
                .build()
        val call = client.newCall(request)
        activeDownload = call
        try {
            currentCoroutineContext().ensureActive()
            call.execute().use { response ->
                check(response.isSuccessful) { "Update download returned ${response.code}" }
                val body = checkNotNull(response.body)
                check(body.contentLength() < 0 || body.contentLength() == asset.size) { "Update download size mismatch" }
                body.byteStream().buffered().use { input ->
                    copyVerifiedUpdate(input, output, asset.size, expectedDigest, onProgress)
                }
            }
        } finally {
            activeDownload = null
        }
    }

    private fun installation(): DesktopInstallation? =
        when {
            OsUtil.isWindows -> windowsInstallation()
            OsUtil.isLinux -> RunningAppImage.current()
            else -> null
        }

    private fun windowsInstallation(): DesktopInstallation.Windows? =
        runCatching {
            if (!Advapi32Util.registryKeyExists(WinReg.HKEY_CURRENT_USER, REGISTRY_PATH)) return null
            val root =
                Path.of(
                    Advapi32Util.registryGetStringValue(
                        WinReg.HKEY_CURRENT_USER,
                        REGISTRY_PATH,
                        "InstallLocation",
                    ),
                )
            val registeredVersion =
                Advapi32Util.registryGetStringValue(
                    WinReg.HKEY_CURRENT_USER,
                    REGISTRY_PATH,
                    "Version",
                )
            val marker = json.decodeFromString<DesktopInstallMarker>(Files.readString(root.resolve("manager/install.json")))
            check(marker.schema == 1 && marker.appId == "com.metrolist.desktop" && marker.version == registeredVersion) {
                "Metrolist installation metadata is invalid"
            }
            check(Files.isRegularFile(root.resolve("app/Metrolist.exe"))) { "Metrolist installation is incomplete" }
            check(
                isRunningRegisteredDesktop(
                    root,
                    ProcessHandle
                        .current()
                        .info()
                        .command()
                        .orElse(null),
                ),
            ) {
                "The running application is not the registered installation"
            }
            DesktopInstallation.Windows(root)
        }.getOrNull()
}

// Capture the original file before either the main window or crash recovery can offer an update.
internal object RunningAppImage {
    private var launched: DesktopInstallation.AppImage? = null

    fun recordLaunch() {
        launched = detect()
    }

    fun current(): DesktopInstallation.AppImage? = launched?.takeIf { it == detect() }

    private fun detect(): DesktopInstallation.AppImage? =
        runCatching {
            val path = Path.of(System.getenv("APPIMAGE") ?: return null)
            if (!path.isAbsolute || path.parent == null || !Files.isWritable(path.parent)) return null
            if (!Files.isExecutable(path) || !Files.isWritable(path)) return null
            // A package launched by another AppImage can inherit its APPIMAGE and APPDIR.
            val appDir = Path.of(System.getenv("APPDIR") ?: return null).toRealPath()
            val executable = Path.of("/proc/self/exe").toRealPath()
            if (executable != appDir.resolve("lib/native/Metrolist") && executable != appDir.resolve("bin/Metrolist.bin")) return null
            val attributes = Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
            if (!attributes.isRegularFile) return null
            // Type 2 AppImages carry the AI marker and version at offset 8.
            Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { input ->
                input.skipNBytes(8)
                if (!input.readNBytes(3).contentEquals(byteArrayOf(0x41, 0x49, 0x02))) return null
            }
            DesktopInstallation.AppImage(
                path = path,
                fileKey = checkNotNull(attributes.fileKey()),
                modified = attributes.lastModifiedTime().toMillis(),
                size = attributes.size(),
                extracted = appDir.fileName.toString().startsWith("appimage_extracted_"),
            )
        }.getOrNull()
}

@Serializable
private data class DesktopInstallMarker(
    val schema: Int,
    val appId: String,
    val version: String,
)

@Serializable
data class GitHubDesktopRelease(
    @SerialName("tag_name") val tagName: String,
    val draft: Boolean,
    val prerelease: Boolean,
    val body: String? = null,
    @SerialName("published_at") val publishedAt: String? = null,
    val assets: List<GitHubDesktopAsset>,
    @SerialName("target_commitish") val targetCommit: String? = null,
) {
    val version: String get() = tagName.removePrefix("v")
    val isNightly: Boolean get() = tagName == NIGHTLY_TAG

    /** Nightlies share one tag, so their package digest tells them apart. */
    val updateKey: String get() = if (isNightly) "$NIGHTLY_TAG:${nightlyAsset?.digest}" else version

    // Nightly assets keep fixed names so their download links never change.
    val nightlyAsset: GitHubDesktopAsset?
        get() =
            assets.firstOrNull { asset ->
                asset.state == "uploaded" &&
                    when {
                        OsUtil.isWindows -> asset.name.endsWith("-windows.zip")
                        OsUtil.isMac -> asset.name.endsWith("-macos-${desktopArchitecture()}.dmg", ignoreCase = true)
                        else -> asset.name.endsWith("-linux-${desktopArchitecture()}.AppImage")
                    }
            }
    val installer: GitHubDesktopAsset?
        get() {
            // Nightlies publish only an x64 installer, under a fixed name like their other assets.
            val name =
                when {
                    !isNightly -> windowsInstallerName(version)
                    desktopArchitecture() == "x64" -> NIGHTLY_WINDOWS_INSTALLER
                    else -> return null
                }
            return assets.singleOrNull { it.name == name }
        }
    val appImage: GitHubDesktopAsset?
        get() {
            if (!OsUtil.isLinux) return null
            val name =
                if (isNightly) {
                    "Metrolist-Desktop-linux-${desktopArchitecture()}.AppImage"
                } else {
                    "metrolist-desktop-linux-${desktopArchitecture()}-$version.AppImage"
                }
            return assets.singleOrNull { it.name == name && it.state == "uploaded" }
        }
    val installAsset: GitHubDesktopAsset?
        get() =
            when {
                OsUtil.isWindows -> installer
                OsUtil.isLinux -> appImage
                else -> null
            }
    val url: String get() =
        nightlyAsset?.takeIf { isNightly }?.downloadUrl
            ?: "https://github.com/MetrolistGroup/Metrolist/releases/tag/$tagName"

    internal fun canInstall(installation: DesktopInstallation?): Boolean {
        if (draft || installation == null) return false
        val stable = !prerelease && ReleaseVersion.parse(version)?.prerelease?.isEmpty() == true
        return when (installation) {
            is DesktopInstallation.Windows -> {
                if (isNightly) prerelease && installer?.digest != null else stable
            }

            is DesktopInstallation.AppImage -> {
                val asset = appImage ?: return false
                val digestValid = runCatching { parseGitHubSHA256(asset.digest) }.isSuccess
                if (isNightly) prerelease && digestValid else stable && digestValid
            }
        }
    }
}

@Serializable
data class GitHubDesktopAsset(
    val name: String,
    val state: String,
    val size: Long,
    val digest: String? = null,
    @SerialName("browser_download_url") val downloadUrl: String,
)

internal fun parseGitHubSHA256(value: String?): ByteArray {
    val digest = value?.takeIf { it.startsWith("sha256:") }?.removePrefix("sha256:")
    require(digest != null && digest.length == 64 && digest.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) {
        "The GitHub asset is missing a valid SHA-256 digest"
    }
    return digest.chunked(2).map { it.toInt(16).toByte() }.toByteArray()
}

internal fun isNewerDesktopVersion(
    candidate: String,
    current: String,
): Boolean {
    val candidateVersion = ReleaseVersion.parse(candidate) ?: return false
    val currentVersion = ReleaseVersion.parse(current) ?: return false
    return candidateVersion > currentVersion
}

internal sealed interface DesktopInstallation {
    data class Windows(
        val root: Path,
    ) : DesktopInstallation

    data class AppImage(
        val path: Path,
        val fileKey: Any,
        val modified: Long,
        val size: Long,
        val extracted: Boolean,
    ) : DesktopInstallation
}

internal fun isRunningRegisteredDesktop(
    root: Path,
    command: String?,
): Boolean = command != null && runCatching { Files.isSameFile(root.resolve("app/Metrolist.exe"), Path.of(command)) }.getOrDefault(false)

internal suspend fun copyVerifiedUpdate(
    input: InputStream,
    output: OutputStream,
    expectedSize: Long,
    expectedDigest: ByteArray,
    onProgress: (Int) -> Unit,
) {
    require(expectedSize > 0)
    val digest = MessageDigest.getInstance("SHA-256")
    var downloaded = 0L
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    onProgress(0)
    while (true) {
        currentCoroutineContext().ensureActive()
        val count = input.read(buffer)
        if (count < 0) break
        check(downloaded + count <= expectedSize) { "Update download exceeded its expected size" }
        output.write(buffer, 0, count)
        digest.update(buffer, 0, count)
        downloaded += count
        onProgress(((downloaded * 100) / expectedSize).toInt())
    }
    currentCoroutineContext().ensureActive()
    check(downloaded == expectedSize) { "Update download was incomplete" }
    check(MessageDigest.isEqual(digest.digest(), expectedDigest)) { "Update SHA-256 verification failed" }
}

internal fun desktopUpdateCheckIsDue(
    lastAttempt: Long,
    now: Long,
): Boolean = lastAttempt !in 1..now || now - lastAttempt >= 60 * 60 * 1_000L

private const val NIGHTLY_WINDOWS_INSTALLER = "Metrolist-Installer-windows-x64.exe"

// Each manager installs only its own architecture's portable ZIP, so updates keep the installed architecture.
private fun windowsInstallerName(version: String): String = "metrolist-installer-windows-${desktopArchitecture()}-$version.exe"

private fun desktopArchitecture(): String =
    when (System.getProperty("os.arch").lowercase()) {
        "aarch64", "arm64" -> "arm64"
        else -> "x64"
    }
