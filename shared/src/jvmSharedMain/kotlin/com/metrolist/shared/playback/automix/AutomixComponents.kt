package com.metrolist.shared.playback.automix

import com.metrolist.shared.network.sharedOkHttpClient
import com.metrolist.shared.playback.ffmpeg.executeCancellable
import com.metrolist.shared.youtube.playback.PlaybackNetworkState
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.Request
import java.io.DataInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import java.util.zip.ZipFile

internal enum class AutomixArtifactFormat { FILE, ZIP, TAR_GZ }

/** A pinned download; [entryPath] selects the one file kept from an archive. */
internal data class AutomixArtifact(
    val url: String,
    val sha256: String,
    /** The exact download size, shown before downloading. */
    val bytes: Long,
    val maxBytes: Long,
    val format: AutomixArtifactFormat,
    val fileName: String,
    val entryPath: String? = null,
)

private const val MAX_DOWNLOAD_MILLIS = 300_000L
private const val READY_MARKER = ".ready"

internal class ComponentDownloadDeferred : CancellationException()

internal fun PlaybackNetworkState.allowsComponents(allowCellular: Boolean) = connected && (!isCellular || allowCellular)

internal class AutomixArtifactInstaller(
    private val storageDirectory: File,
) {
    fun installedFile(artifact: AutomixArtifact): File? {
        fun readyFile(directory: File) = File(directory, artifact.fileName).takeIf { it.isFile && File(directory, READY_MARKER).isFile }

        return try {
            readyFile(targetDirectory(artifact))?.let { return it }
            // Earlier Android installs keyed the whole archive by checksum, without the process ABI.
            val entry = artifact.entryPath?.takeIf { it.startsWith("jni/") } ?: return null
            readyFile(targetDirectory(artifact.copy(entryPath = null)))?.takeIf {
                it.matchesAndroidAbi(entry.removePrefix("jni/").substringBefore('/'))
            }
        } catch (_: IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    }

    private fun File.matchesAndroidAbi(abi: String): Boolean {
        val header = ByteArray(20)
        DataInputStream(inputStream()).use { it.readFully(header) }
        val elf = ByteBuffer.wrap(header)
        if (elf.int != 0x7f454c46 || header[5].toInt() != 1) return false // Little-endian ELF
        val elfClass = header[4].toInt()
        val machine = elf.order(ByteOrder.LITTLE_ENDIAN).getShort(18).toInt()
        return when (abi) {
            "arm64-v8a" -> elfClass == 2 && machine == 183
            "armeabi-v7a" -> elfClass == 1 && machine == 40
            "x86_64" -> elfClass == 2 && machine == 62
            else -> false
        }
    }

    fun invalidate(artifact: AutomixArtifact) {
        installedFile(artifact)?.parentFile?.resolve(READY_MARKER)?.delete()
    }

    suspend fun install(
        artifact: AutomixArtifact,
        allowCellular: Boolean,
    ): File? =
        installLock.withLock {
            installedFile(artifact) ?: installInStaging(artifact, allowCellular)
        }

    private fun targetDirectory(artifact: AutomixArtifact): File {
        // A single Android archive contains a different runtime for each process ABI.
        val entry =
            artifact.entryPath
                ?.takeIf { it.startsWith("jni/") }
                ?.let { "-" + it.replace('/', '-') }
                .orEmpty()
        return File(storageDirectory, "${artifact.fileName}-${artifact.sha256.take(12)}$entry")
    }

    private suspend fun installInStaging(
        artifact: AutomixArtifact,
        allowCellular: Boolean,
    ): File? {
        if (!storageDirectory.mkdirs() && !storageDirectory.isDirectory) return null
        val target = targetDirectory(artifact)
        val staging = File(storageDirectory, ".automix-${UUID.randomUUID()}.tmp")
        return try {
            target.deleteRecursively()
            if (!staging.mkdir()) throw IOException("Cannot create staging directory")
            val download = File(staging, "download")
            download(artifact, download, allowCellular)
            val file = File(staging, artifact.fileName)
            when (artifact.format) {
                AutomixArtifactFormat.FILE -> Files.move(download.toPath(), file.toPath())
                AutomixArtifactFormat.ZIP -> extractZipEntry(download, artifact.entryPath!!, file)
                AutomixArtifactFormat.TAR_GZ -> extractTarGzEntry(download, artifact.entryPath!!, file)
            }
            download.delete()
            File(staging, READY_MARKER).writeText("")
            Files.move(staging.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
            installedFile(artifact)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        } finally {
            staging.deleteRecursively()
        }
    }

    private suspend fun download(
        artifact: AutomixArtifact,
        destination: File,
        allowCellular: Boolean,
    ) = coroutineScope {
        val watcher =
            launch(start = CoroutineStart.UNDISPATCHED) {
                PlaybackNetworkStateStore.state.first { !it.allowsComponents(allowCellular) }
                this@coroutineScope.cancel(ComponentDownloadDeferred())
            }
        try {
            val call = client.newCall(Request.Builder().url(artifact.url).build())
            if (!PlaybackNetworkStateStore.current.allowsComponents(allowCellular)) throw ComponentDownloadDeferred()
            call.executeCancellable { response ->
                if (response.code != 200) throw IOException("Download failed with HTTP ${response.code}")
                copyArtifact(artifact, destination, response.body.byteStream(), allowCellular)
            }
        } finally {
            watcher.cancel()
        }
    }

    private fun copyArtifact(
        artifact: AutomixArtifact,
        destination: File,
        input: InputStream,
        allowCellular: Boolean,
    ) {
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        val startedAt = System.nanoTime()
        destination.outputStream().buffered().use { output ->
            val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
            while (true) {
                if (!PlaybackNetworkStateStore.current.allowsComponents(allowCellular)) throw ComponentDownloadDeferred()
                val read = input.read(buffer)
                if (read < 0) break
                if ((System.nanoTime() - startedAt) / 1_000_000 > MAX_DOWNLOAD_MILLIS) throw IOException("Download timed out")
                total += read
                if (total > artifact.maxBytes) throw IOException("Artifact exceeds size limit")
                digest.update(buffer, 0, read)
                output.write(buffer, 0, read)
            }
        }
        if (digest.digest().toHexString() != artifact.sha256) throw IOException("Artifact checksum mismatch")
    }

    private companion object {
        val installLock = Mutex()
        val client by lazy {
            sharedOkHttpClient
                .newBuilder()
                .followSslRedirects(false)
                .connectTimeout(15, TimeUnit.SECONDS)
                .readTimeout(30, TimeUnit.SECONDS)
                .build()
        }
    }
}

private fun extractZipEntry(
    archive: File,
    entryPath: String,
    destination: File,
) {
    ZipFile(archive).use { zip ->
        val entry = zip.getEntry(entryPath)?.takeIf { !it.isDirectory } ?: throw IOException("Missing archive entry")
        zip.getInputStream(entry).use { input -> destination.outputStream().use { input.copyTo(it) } }
    }
}

/** Reads ustar headers until [entryPath]; the archive's checksum is verified before this runs. */
internal fun extractTarGzEntry(
    archive: File,
    entryPath: String,
    destination: File,
) {
    DataInputStream(GZIPInputStream(archive.inputStream().buffered())).use { input ->
        val header = ByteArray(512)
        while (true) {
            input.readFully(header)
            if (header.all { it.toInt() == 0 }) throw IOException("Missing archive entry")

            fun field(
                offset: Int,
                length: Int,
            ) = String(header, offset, length, Charsets.US_ASCII).substringBefore('\u0000').trim()
            val prefix = field(345, 155)
            val name = field(0, 100).let { if (prefix.isEmpty()) it else "$prefix/$it" }
            val size = field(124, 12).toLong(8)
            val padded = (size + 511) / 512 * 512
            val type = header[156].toInt()
            if (name == entryPath && (type == '0'.code || type == 0)) {
                destination.outputStream().use { output ->
                    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                    var remaining = size
                    while (remaining > 0) {
                        val read = input.read(buffer, 0, minOf(buffer.size.toLong(), remaining).toInt())
                        if (read < 0) throw IOException("Truncated archive entry")
                        output.write(buffer, 0, read)
                        remaining -= read
                    }
                }
                return
            }
            var skip = padded
            while (skip > 0) {
                val skipped = input.skip(skip)
                if (skipped > 0) {
                    skip -= skipped
                } else {
                    if (input.read() < 0) throw IOException("Truncated archive")
                    skip--
                }
            }
        }
    }
}
