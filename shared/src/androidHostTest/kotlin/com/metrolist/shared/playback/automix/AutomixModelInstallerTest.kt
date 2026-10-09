package com.metrolist.shared.playback.automix

import org.junit.Assume.assumeTrue
import org.metrolist.beatweave.learned.BeatThisModelVariant
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull

class AutomixModelInstallerTest {
    private fun sha256(bytes: ByteArray) = MessageDigest.getInstance("SHA-256").digest(bytes).toHexString()

    private fun distribution(model: ByteArray): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry("learned-beats/models/beat-this-small0.onnx"))
            zip.write(byteArrayOf(9, 8, 7))
            zip.closeEntry()
            zip.putNextEntry(ZipEntry("learned-beats/models/beat-this-final0.onnx"))
            zip.write(model)
            zip.closeEntry()
        }
        return output.toByteArray()
    }

    private fun <T> withStorage(block: (File) -> T): T {
        val storage = Files.createTempDirectory("automix-model-install").toFile()
        try {
            return block(storage)
        } finally {
            storage.deleteRecursively()
        }
    }

    @Test
    fun installsOnlyFinal0FromThePublishedDistributionLayout() =
        withStorage { storage ->
            val model = byteArrayOf(1, 3, 5, 7)
            val archive = distribution(model)
            val artifact = modelArtifact.copy(sha256 = sha256(archive))
            val installer = AutomixArtifactInstaller(storage) { archive.inputStream() }

            val installed = assertNotNull(installer.install(artifact))
            assertEquals(BeatThisModelVariant.FINAL0.assetFileName, installed.name)
            assertContentEquals(model, installed.readBytes())
            assertEquals(setOf(installed.name, ".ready"), installed.parentFile.list()!!.toSet())
            assertEquals(installed, AutomixArtifactInstaller(storage) { error("Already installed") }.install(artifact))
        }

    @Test
    fun failedDistributionDownloadCanRetryWithoutKeepingPartialFiles() =
        withStorage { storage ->
            val model = byteArrayOf(2, 4, 6)
            val archive = distribution(model)
            val artifact = modelArtifact.copy(sha256 = sha256(archive))
            var attempts = 0
            val installer =
                AutomixArtifactInstaller(storage) {
                    attempts++
                    if (attempts == 1) archive.copyOf(archive.size / 2).inputStream() else archive.inputStream()
                }

            assertNull(installer.install(artifact))
            assertNull(installer.installedFile(artifact))
            assertEquals(emptyList(), storage.list()!!.toList())
            assertContentEquals(model, assertNotNull(installer.install(artifact)).readBytes())
            assertEquals(2, attempts)
        }

    /** Opt-in integration check against the published bytes, optionally through the real HTTPS downloader. */
    @Test
    fun installsTheVerifiedPublishedDistribution() {
        val archivePath = System.getenv("AUTOMIX_TEST_MODEL_ARCHIVE")
        val downloadLive = System.getenv("AUTOMIX_TEST_LIVE_DOWNLOAD") == "true"
        assumeTrue("Enable live download or supply AUTOMIX_TEST_MODEL_ARCHIVE", downloadLive || archivePath != null)
        withStorage { storage ->
            val installer =
                if (downloadLive) {
                    AutomixArtifactInstaller(storage)
                } else {
                    AutomixArtifactInstaller(storage) { url ->
                        assertEquals(
                            "https://github.com/adrielGGmotion/BeatWeave/releases/download/v0.10.0/BeatWeave-models-0.10.0.zip",
                            url,
                        )
                        File(requireNotNull(archivePath)).inputStream()
                    }
                }
            val installed = assertNotNull(installer.install(modelArtifact))
            assertEquals(BeatThisModelVariant.FINAL0.sha256, sha256(installed.readBytes()))
            assertEquals(installed, installer.installedFile(modelArtifact))
        }
    }
}
