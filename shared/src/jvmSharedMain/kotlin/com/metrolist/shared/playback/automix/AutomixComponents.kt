package com.metrolist.shared.playback.automix

import java.io.DataInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.URI
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.UUID
import java.util.zip.GZIPInputStream
import java.util.zip.ZipFile
import javax.net.ssl.HttpsURLConnection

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

internal class AutomixArtifactInstaller(
    private val storageDirectory: File,
    private val openArtifact: (String) -> InputStream = ::openHttpsArtifact,
) {
    fun installedFile(artifact: AutomixArtifact): File? {
        val directory = targetDirectory(artifact)
        return File(directory, artifact.fileName).takeIf { it.isFile && File(directory, READY_MARKER).isFile }
    }

    fun install(artifact: AutomixArtifact): File? =
        synchronized(installLock) {
            installedFile(artifact) ?: installInStaging(artifact)
        }

    private fun targetDirectory(artifact: AutomixArtifact) = File(storageDirectory, "${artifact.fileName}-${artifact.sha256.take(12)}")

    private fun installInStaging(artifact: AutomixArtifact): File? {
        if (!storageDirectory.isDirectory && !storageDirectory.mkdirs()) return null
        val target = targetDirectory(artifact)
        val staging = File(storageDirectory, ".automix-${UUID.randomUUID()}.tmp")
        return try {
            target.deleteRecursively()
            if (!staging.mkdir()) throw IOException("Cannot create staging directory")
            val download = File(staging, "download")
            download(artifact, download)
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
        } catch (_: Exception) {
            null
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun download(
        artifact: AutomixArtifact,
        destination: File,
    ) {
        val digest = MessageDigest.getInstance("SHA-256")
        var total = 0L
        val startedAt = System.nanoTime()
        openArtifact(artifact.url).use { input ->
            destination.outputStream().buffered().use { output ->
                val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
                while (true) {
                    val read = input.read(buffer)
                    if (read < 0) break
                    if ((System.nanoTime() - startedAt) / 1_000_000 > MAX_DOWNLOAD_MILLIS) throw IOException("Download timed out")
                    total += read
                    if (total > artifact.maxBytes) throw IOException("Artifact exceeds size limit")
                    digest.update(buffer, 0, read)
                    output.write(buffer, 0, read)
                }
            }
        }
        if (digest.digest().toHexString() != artifact.sha256) throw IOException("Artifact checksum mismatch")
    }

    private companion object {
        val installLock = Object()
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

private fun openHttpsArtifact(url: String): InputStream {
    val connection = URI(url).toURL().openConnection() as HttpsURLConnection
    connection.connectTimeout = 15_000
    connection.readTimeout = 30_000
    // GitHub release assets redirect to their CDN; HttpsURLConnection never follows a downgrade to http.
    connection.instanceFollowRedirects = true
    connection.connect()
    if (connection.responseCode != HttpsURLConnection.HTTP_OK) {
        connection.disconnect()
        throw IOException("Download failed with HTTP ${connection.responseCode}")
    }
    val stream =
        try {
            connection.inputStream
        } catch (error: Exception) {
            connection.disconnect()
            throw error
        }
    return object : FilterInputStream(stream) {
        override fun close() {
            try {
                super.close()
            } finally {
                connection.disconnect()
            }
        }
    }
}
