package com.metrolist.shared.playback.automix

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.GZIPOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AutomixArtifactInstallerTest {
    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()

    private fun zip(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { zip ->
            for ((name, data) in entries) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(data)
                zip.closeEntry()
            }
        }
        return out.toByteArray()
    }

    private fun tarGz(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        GZIPOutputStream(out).use { gzip ->
            for ((name, data) in entries) {
                val header = ByteArray(512)
                name.toByteArray().copyInto(header)
                "%011o".format(data.size).toByteArray().copyInto(header, 124)
                header[156] = '0'.code.toByte()
                gzip.write(header)
                gzip.write(data)
                gzip.write(ByteArray((512 - data.size % 512) % 512))
            }
            gzip.write(ByteArray(1024))
        }
        return out.toByteArray()
    }

    private fun <T> withStorage(block: (File) -> T): T {
        val storage = Files.createTempDirectory("automix-installer").toFile()
        try {
            return block(storage)
        } finally {
            storage.deleteRecursively()
        }
    }

    private fun artifact(
        archive: ByteArray,
        format: AutomixArtifactFormat,
        entryPath: String? = null,
        sha256: String = sha256(archive),
    ) = AutomixArtifact("https://example.test/a", sha256, 1L shl 20, format, "lib.so", entryPath)

    @Test
    fun keepsOnlyTheSelectedArchiveEntry() =
        withStorage { storage ->
            val wanted = byteArrayOf(1, 2, 3, 4)
            val unwanted = ByteArray(2000) { 9 }
            for ((format, archive) in listOf(
                AutomixArtifactFormat.ZIP to zip("other" to unwanted, "jni/arm64/lib.so" to wanted),
                AutomixArtifactFormat.TAR_GZ to tarGz("other" to unwanted, "jni/arm64/lib.so" to wanted),
            )) {
                val item = artifact(archive, format, "jni/arm64/lib.so")
                val file = AutomixArtifactInstaller(File(storage, format.name)) { ByteArrayInputStream(archive) }.install(item)
                assertNotNull(file)
                assertContentEquals(wanted, file.readBytes())
                assertEquals(setOf("lib.so", ".ready"), file.parentFile.list()!!.toSet())
            }
        }

    @Test
    fun rejectsChecksumMismatchWithoutLeavingAnInstall() =
        withStorage { storage ->
            val bytes = byteArrayOf(1, 2, 3)
            val item = artifact(bytes, AutomixArtifactFormat.FILE, sha256 = "00")
            val installer = AutomixArtifactInstaller(storage) { ByteArrayInputStream(bytes) }
            assertNull(installer.install(item))
            assertNull(installer.installedFile(item))
            assertEquals(emptyList(), storage.list()!!.filter { it.startsWith(".automix-") })
        }

    @Test
    fun rejectsMissingEntryAndOversizedDownloads() =
        withStorage { storage ->
            val archive = zip("a" to byteArrayOf(1))
            assertNull(
                AutomixArtifactInstaller(storage) {
                    ByteArrayInputStream(archive)
                }.install(artifact(archive, AutomixArtifactFormat.ZIP, "missing")),
            )
            val big = ByteArray(100)
            val capped = artifact(big, AutomixArtifactFormat.FILE).copy(maxBytes = 10)
            assertNull(AutomixArtifactInstaller(storage) { ByteArrayInputStream(big) }.install(capped))
        }

    @Test
    fun reusesAnInstalledArtifactWithoutDownloading() {
        withStorage { storage ->
            val bytes = byteArrayOf(5, 6, 7)
            val item = artifact(bytes, AutomixArtifactFormat.FILE)
            AutomixArtifactInstaller(storage) { ByteArrayInputStream(bytes) }.install(item)
            val installer = AutomixArtifactInstaller(storage) { error("must not download again") }
            assertNotNull(installer.install(item))
        }
    }
}
