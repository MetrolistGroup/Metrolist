/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.desktop.update

import com.metrolist.desktop.utils.delayedLinuxRelaunchCommand
import com.metrolist.desktop.utils.desktopRestartCommand
import com.metrolist.desktop.utils.prepareDesktopRelaunch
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
import java.nio.file.attribute.PosixFilePermissions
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

    data class UpdateInstallOption(
        val canInstall: Boolean,
        val installsAppImage: Boolean,
    )

    suspend fun checkForRecovery(): Result<RecoveryRelease?> =
        withContext(Dispatchers.IO) {
            runCatching {
                val releasesJson = getReleaseJson(RELEASES_URL)
                val target = installation()
                // A crash offers the nightly even on the stable channel, since it may already carry the fix.
                (findUpdate(releasesJson, BuildConfig.APP_VERSION) ?: newNightly(parseReleases(releasesJson), confirm = false))
                    ?.let {
                        RecoveryRelease(
                            it.tagName,
                            it.installAsset?.digest,
                            it.version,
                            it.url,
                            target != null && it.canInstall(target),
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

    suspend fun installOption(release: GitHubDesktopRelease?): UpdateInstallOption =
        withContext(Dispatchers.IO) {
            val target = installation()
            if (release == null) {
                UpdateInstallOption(canInstall = false, installsAppImage = false)
            } else {
                UpdateInstallOption(
                    canInstall = release.canInstall(target),
                    installsAppImage = target is DesktopInstallation.AppImage,
                )
            }
        }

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
                    val release = getRelease("$API_BASE/releases/tags/$tag")
                    val errorMsg = getString(Res.string.update_not_published_stable)
                    check(release.tagName == tag && release.canInstall(installation)) { errorMsg }
                    when (installation) {
                        is DesktopInstallation.Windows -> installWindowsUpdate(release, installation, assetDigest, onLaunched)
                        is DesktopInstallation.AppImage -> installAppImageUpdate(release, installation, assetDigest, onLaunched)
                    }
                    Unit
                }.onFailure { if (it is CancellationException) throw it }
            } finally {
                activeDownload = null
            }
        }

    private suspend fun installWindowsUpdate(
        release: GitHubDesktopRelease,
        installation: DesktopInstallation.Windows,
        assetDigest: String?,
        onLaunched: suspend () -> Unit,
    ) {
        val asset = checkNotNull(release.installer) { "Release ${release.tagName} does not contain an installer" }
        check(assetDigest != null || !release.isNightly) { "The offered nightly installer has no digest" }
        check(assetDigest == null || asset.digest == assetDigest) { "Release ${release.tagName} changed after it was offered" }
        check(asset.state == "uploaded") { "The update manager is not ready" }
        check(asset.size in 1..MAX_MANAGER_BYTES) { "The update manager has an invalid size" }
        val expectedDigest = parseGitHubSHA256(asset.digest)

        val managerDirectory = installation.root.resolve("manager")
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
        release: GitHubDesktopRelease,
        installation: DesktopInstallation.AppImage,
        assetDigest: String?,
        onLaunched: suspend () -> Unit,
    ) {
        val asset = checkNotNull(release.appImage) { "Release ${release.tagName} does not contain an AppImage" }
        check(assetDigest != null || !release.isNightly) { "The offered nightly AppImage has no digest" }
        check(assetDigest == null || asset.digest == assetDigest) { "Release ${release.tagName} changed after it was offered" }
        check(asset.state == "uploaded") { "The AppImage update is not ready" }
        check(asset.size in 1..MAX_APPIMAGE_BYTES) { "The AppImage has an invalid size" }
        val expectedDigest = parseGitHubSHA256(asset.digest)
        val target = installation.path
        val parent = checkNotNull(target.parent) { "The AppImage has no parent directory" }
        val partial = Files.createTempFile(parent, ".${target.fileName}.", ".download")
        try {
            if (!tryAssembleZsync(release, asset, target, partial, expectedDigest)) {
                downloadVerified(asset, partial, expectedDigest)
            }
            currentCoroutineContext().ensureActive()
            check(Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS) && Files.isWritable(target)) {
                "The AppImage is no longer writable"
            }
            applyAppImagePermissions(partial, target)
            syncFile(partial)
            currentCoroutineContext().ensureActive()
            Files.move(
                partial,
                target,
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING,
            )
            syncDirectory(parent)
            currentCoroutineContext().ensureActive()
            withContext(NonCancellable) {
                ProcessBuilder(delayedLinuxRelaunchCommand(desktopRestartCommand()))
                    .prepareDesktopRelaunch()
                    .inheritIO()
                    .start()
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
            val control = parseZsyncControlFile(downloadControl(zsyncAsset))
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
            verifyFileSha256(destination, asset.size, expectedDigest)
            true
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            currentCoroutineContext().ensureActive()
            val _ = runCatching { Files.deleteIfExists(destination) }
            false
        }
    }

    private fun applyAppImagePermissions(
        partial: Path,
        target: Path,
    ) {
        val permissions = runCatching { Files.getPosixFilePermissions(target) }.getOrNull()
        if (permissions != null) {
            Files.setPosixFilePermissions(partial, permissions)
        } else {
            val defaultPermissions = PosixFilePermissions.fromString("rwxr-xr-x")
            val _ =
                runCatching { Files.setPosixFilePermissions(partial, defaultPermissions) }
                    .onFailure {
                        partial.toFile().setReadable(true, false)
                        partial.toFile().setExecutable(true, false)
                    }
        }
    }

    private fun syncFile(path: Path) {
        FileChannel.open(path, StandardOpenOption.WRITE).use { it.force(true) }
    }

    private fun syncDirectory(path: Path) {
        val _ =
            runCatching {
                FileChannel.open(path, StandardOpenOption.READ).use { it.force(true) }
            }
    }

    private suspend fun verifyFileSha256(
        path: Path,
        expectedSize: Long,
        expectedDigest: ByteArray,
    ) {
        check(Files.size(path) == expectedSize) { "Update size mismatch" }
        val digest = MessageDigest.getInstance("SHA-256")
        Files.newInputStream(path).use { input ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                currentCoroutineContext().ensureActive()
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        check(MessageDigest.isEqual(digest.digest(), expectedDigest)) { "Update SHA-256 verification failed" }
    }

    private fun getRelease(url: String): GitHubDesktopRelease = json.decodeFromString(getReleaseJson(url))

    private fun getReleaseJson(url: String): String {
        val request =
            Request
                .Builder()
                .url(url)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2026-03-10")
                .header("User-Agent", "Metrolist-Desktop/${BuildConfig.APP_VERSION}")
                .build()
        return client.newCall(request).execute().use { response ->
            check(response.isSuccessful) { "GitHub returned ${response.code}" }
            checkNotNull(response.body).string()
        }
    }

    private suspend fun downloadControl(asset: GitHubDesktopAsset): ByteArray {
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
                val output = ByteArrayOutputStream()
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                var total = 0L
                body.byteStream().use { input ->
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        check(total <= MAX_ZSYNC_CONTROL_BYTES) { "Zsync control file is too large" }
                        output.write(buffer, 0, count)
                    }
                }
                check(total == asset.size) { "Update download size mismatch" }
                return output.toByteArray()
            }
        } finally {
            activeDownload = null
        }
    }

    private suspend fun downloadVerified(
        asset: GitHubDesktopAsset,
        destination: Path,
        expectedDigest: ByteArray,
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
                    Files.newOutputStream(destination).buffered().use { output ->
                        copyVerifiedUpdate(input, output, asset.size, expectedDigest) { mutableDownloadProgress.value = it }
                    }
                }
            }
        } finally {
            activeDownload = null
        }
    }

    private fun installation(): DesktopInstallation? =
        when {
            OsUtil.isWindows -> windowsInstallation()
            OsUtil.isLinux -> appImageInstallation()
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
            DesktopInstallation.Windows(root, registeredVersion)
        }.getOrNull()

    private fun appImageInstallation(): DesktopInstallation.AppImage? =
        runCatching {
            val value = System.getenv("APPIMAGE")?.takeIf { it.isNotBlank() } ?: return null
            val path = Path.of(value)
            if (!path.isAbsolute) return null
            val parent = path.parent ?: return null
            if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) return null
            if (!Files.isWritable(path) || !Files.isWritable(parent)) return null
            DesktopInstallation.AppImage(path)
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
        val version: String,
    ) : DesktopInstallation

    data class AppImage(
        val path: Path,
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
