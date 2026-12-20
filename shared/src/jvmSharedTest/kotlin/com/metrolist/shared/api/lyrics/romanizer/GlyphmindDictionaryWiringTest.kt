/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.api.lyrics.romanizer

import com.metrolist.shared.youtube.playback.PlaybackEventLog
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.HttpTimeout
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import meow.nyx.glyphmind.Dictionaries
import meow.nyx.glyphmind.DictionaryPack
import meow.nyx.glyphmind.LanguageDetector
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.security.MessageDigest
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import meow.nyx.glyphmind.LyricsRomanizer as GlyphmindRomanizer

class GlyphmindDictionaryWiringTest {
    private val pack = Dictionaries.mandarin
    private val core = Dictionaries.core
    private val packBytes by lazy {
        assertNotNull(javaClass.getResourceAsStream("/glyphmind/mandarin.bin")).use { it.readBytes() }
    }
    private val coreBytes by lazy {
        assertNotNull(javaClass.getResourceAsStream("/glyphmind/core.gmd")).use { it.readBytes() }
    }

    private fun responseBytes(url: String): ByteArray =
        when (url) {
            pack.url -> packBytes
            core.url -> coreBytes
            else -> error("Unexpected pack URL: $url")
        }

    @Test
    fun installsVerifiedResponseBeforeCleaningLegacyDirectoryAndReusesItOffline() =
        runBlocking {
            var requests = 0
            withFixture(
                MockEngine { request ->
                    requests++
                    val bytes = responseBytes(request.url.toString())
                    val (first, last) =
                        assertNotNull(request.headers[HttpHeaders.Range])
                            .removePrefix("bytes=")
                            .split('-')
                            .map(String::toInt)
                    respond(
                        bytes.copyOfRange(first, last + 1),
                        HttpStatusCode.PartialContent,
                        headersOf(HttpHeaders.ContentRange, "bytes $first-$last/${bytes.size}"),
                    )
                },
            ) { fixture ->
                assertTrue(fixture.prepare())
                assertContentEquals(packBytes, fixture.installed.readBytes())
                assertEquals("nǐ hǎo", fixture.romanizer.romanizeMandarin("你好"))
                assertFalse(fixture.legacy.exists())
                assertEquals(1, fixture.cleanupCalls)
                assertTrue(fixture.prepare())
                assertEquals(2, requests)
                HttpClient(MockEngine { error("An installed pack must load without a request") }).use { offline ->
                    val dictionaries = createGlyphmindDictionaries(fixture.storage.absolutePath, offline)
                    val restarted = GlyphmindRomanizer(dictionaries)
                    assertTrue(LyricsRomanizer.prepare("你好", setOf("Chinese"), romanizer = { restarted }, removeLegacyDictionary = {}))
                    assertEquals("nǐ hǎo", restarted.romanizeMandarin("你好"))
                    assertTrue(LyricsRomanizer.prepareLanguageDetector(dictionaries))
                    assertTrue(LanguageDetector.isReady)
                    assertTrue(LanguageDetector.hasForeignPassage("こんにちは世界", "pl"))
                }
                assertTrue(PlaybackEventLog.events.value.isEmpty())
            }
        }

    @Test
    fun nonSuccessStatusPreservesLegacyAndCanRetry() =
        runBlocking {
            var status = HttpStatusCode.ServiceUnavailable
            withFixture(
                MockEngine { request ->
                    val url = request.url.toString()
                    respond(responseBytes(url), if (url == pack.url) status else HttpStatusCode.OK)
                },
            ) { fixture ->
                assertFalse(fixture.prepare())
                fixture.assertUninstalled()
                assertContentEquals(coreBytes, fixture.installedCore.readBytes())
                assertPreparationFailure("IllegalStateException")
                status = HttpStatusCode.OK
                assertTrue(fixture.prepare())
                assertFalse(fixture.legacy.exists())
                assertEquals(1, fixture.cleanupCalls)
            }
        }

    @Test
    fun rejectsOversizedContentLengthBeforeAcceptingAnOtherwiseValidPack() =
        runBlocking {
            withFixture(
                MockEngine { request ->
                    val bytes = responseBytes(request.url.toString())
                    respond(bytes, headers = headersOf(HttpHeaders.ContentLength, (bytes.size + 1).toString()))
                },
            ) { fixture ->
                assertFalse(fixture.prepare())
                fixture.assertUninstalled()
                assertPreparationFailure("IllegalStateException")
            }
        }

    @Test
    fun rejectsOversizedStreamWithoutContentLength() =
        runBlocking {
            withFixture(
                MockEngine { request ->
                    val bytes = responseBytes(request.url.toString())
                    respond(bytes.copyOf(bytes.size + 1))
                },
            ) { fixture ->
                assertFalse(fixture.prepare())
                fixture.assertUninstalled()
                // The HTTP limit fails before the dictionary installer's size/hash validation.
                assertPreparationFailure("IllegalStateException")
            }
        }

    @Test
    fun rejectsCorruptedPackWithoutCleaningLegacy() =
        runBlocking {
            withFixture(
                MockEngine { request ->
                    val bytes = responseBytes(request.url.toString()).copyOf()
                    bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
                    respond(bytes)
                },
            ) { fixture ->
                assertFalse(fixture.prepare())
                fixture.assertUninstalled()
                assertPreparationFailure("IllegalArgumentException")
            }
        }

    @Test
    fun detectorDownloadFailurePropagatesAndCanRetry() =
        runBlocking {
            var status = HttpStatusCode.ServiceUnavailable
            withFixture(
                MockEngine { request ->
                    assertEquals(core.url, request.url.toString())
                    respond(coreBytes, status)
                },
            ) { fixture ->
                assertFailsWith<IllegalStateException> { LyricsRomanizer.prepareLanguageDetector(fixture.dictionaries) }
                fixture.assertUninstalled()
                status = HttpStatusCode.OK
                assertTrue(LyricsRomanizer.prepareLanguageDetector(fixture.dictionaries))
                assertContentEquals(coreBytes, fixture.installedCore.readBytes())
                assertTrue(fixture.legacy.exists())
                assertTrue(PlaybackEventLog.events.value.isEmpty())
            }
        }

    @Test
    fun installationFailurePreservesExistingStorageAndLegacy() =
        runBlocking {
            withFixture(MockEngine { request -> respond(responseBytes(request.url.toString())) }) { fixture ->
                fixture.storage.writeText("existing file")
                assertFalse(fixture.prepare())
                fixture.assertUninstalled()
                assertEquals("existing file", fixture.storage.readText())
                assertPreparationFailure()
            }
        }

    @Test
    fun downloadsCoreForKoreanWithoutJapaneseOrMandarin() =
        runBlocking {
            withFixture(
                MockEngine { request ->
                    assertEquals(core.url, request.url.toString())
                    respond(coreBytes)
                },
            ) { fixture ->
                assertTrue(
                    LyricsRomanizer.prepare("한글", setOf("Korean"), romanizer = { fixture.romanizer }, removeLegacyDictionary = {}),
                )
                assertContentEquals(coreBytes, fixture.installedCore.readBytes())
                assertEquals("hangeul", fixture.romanizer.romanize("한글", "한글", setOf("Korean"), false))
                assertFalse(fixture.installed.exists())
                assertTrue(PlaybackEventLog.events.value.isEmpty())
            }
        }

    @Test
    fun propagatesCancellationWithoutCleaningOrLoggingAFailure() =
        runBlocking {
            withFixture(MockEngine { throw CancellationException("download cancelled") }) { fixture ->
                assertFailsWith<CancellationException> { fixture.prepare() }
                assertFailsWith<CancellationException> { LyricsRomanizer.prepareLanguageDetector(fixture.dictionaries) }
                fixture.assertUninstalled()
                assertTrue(PlaybackEventLog.events.value.isEmpty())
            }
        }

    @Test
    fun initializationFailureIsReportedWithoutCleaningLegacy() =
        runBlocking {
            withFixture(MockEngine { error("No request expected") }) { fixture ->
                assertFalse(
                    LyricsRomanizer.prepare(
                        "你好",
                        setOf("Chinese"),
                        romanizer = { throw IOException("Storage unavailable") },
                        removeLegacyDictionary = fixture::cleanup,
                    ),
                )
                fixture.assertUninstalled()
                assertPreparationFailure("IOException")
            }
        }

    @Test
    fun interruptedMultiRangeDownloadResumesFromTheSavedOffset() =
        runBlocking {
            val bytes = Random(6521).nextBytes(2 * 1024 * 1024 + 4096)
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
            val large = DictionaryPack("resume-test-v1", "https://example.invalid/resume.bin", bytes.size.toLong(), digest)
            val requested = mutableListOf<String>()
            var failedRange: String? = null
            val engine =
                MockEngine { request ->
                    val range = assertNotNull(request.headers[HttpHeaders.Range])
                    requested += range
                    val (first, last) = range.removePrefix("bytes=").split('-').map(String::toInt)
                    if (first > 0 && failedRange == null) {
                        failedRange = range
                        throw IOException("connection dropped")
                    }
                    respond(
                        bytes.copyOfRange(first, last + 1),
                        HttpStatusCode.PartialContent,
                        headersOf(HttpHeaders.ContentRange, "bytes $first-$last/${bytes.size}"),
                    )
                }
            val root = Files.createTempDirectory("glyphmind-resume-").toFile()
            try {
                HttpClient(engine) { install(HttpTimeout) }.use { client ->
                    val dictionaries = createGlyphmindDictionaries(root.absolutePath, client)
                    assertFailsWith<IOException> { dictionaries.install(large) }
                    assertContentEquals(bytes, dictionaries.install(large))
                    assertContentEquals(bytes, dictionaries.readInstalled(large))
                }
                // The retry continues at the failed range instead of downloading the saved prefix again.
                val failedAt = requested.indexOf(assertNotNull(failedRange))
                assertEquals(failedRange, requested.getOrNull(failedAt + 1))
                assertEquals(1, requested.count { it.startsWith("bytes=0-") })
            } finally {
                root.deleteRecursively()
            }
        }

    @Test
    fun noRequiredPackDoesNotFetchOrCleanLegacy() =
        runBlocking {
            withFixture(MockEngine { error("Disabled languages must not fetch a pack") }) { fixture ->
                assertFalse(fixture.prepare(emptySet()))
                fixture.assertUninstalled()
                assertTrue(PlaybackEventLog.events.value.isEmpty())
            }
        }

    private suspend fun withFixture(
        engine: MockEngine,
        block: suspend (Fixture) -> Unit,
    ) {
        val root = Files.createTempDirectory("glyphmind-wiring-").toFile()
        PlaybackEventLog.clear()
        try {
            HttpClient(engine) { install(HttpTimeout) }.use { client -> block(Fixture(root, client)) }
        } finally {
            root.deleteRecursively()
            PlaybackEventLog.clear()
        }
    }

    private fun assertPreparationFailure(exceptionType: String? = null) {
        val event = PlaybackEventLog.events.value.single()
        assertTrue(event.message.startsWith("[Glyphmind] Dictionary preparation failed"))
        if (exceptionType != null) assertEquals(exceptionType, event.details["exceptionTypes"])
    }

    private inner class Fixture(
        root: File,
        client: HttpClient,
    ) {
        val storage = File(root, "glyphmind")
        val legacy = File(root, "japanese-dictionary").apply { mkdirs() }
        val legacyFile = File(legacy, "old-pack").apply { writeText("retained until success") }
        val installed = File(storage, "${pack.id}/pack.bin")
        val installedCore = File(storage, "${core.id}/pack.bin")
        val dictionaries = createGlyphmindDictionaries(storage.absolutePath, client)
        val romanizer = GlyphmindRomanizer(dictionaries)
        var cleanupCalls = 0

        suspend fun prepare(languages: Set<String> = setOf("Chinese")): Boolean =
            LyricsRomanizer.prepare("你好", languages, romanizer = { romanizer }, removeLegacyDictionary = ::cleanup)

        fun cleanup() {
            assertContentEquals(packBytes, installed.readBytes())
            assertContentEquals(coreBytes, installedCore.readBytes())
            cleanupCalls++
            assertTrue(legacy.deleteRecursively())
        }

        fun assertUninstalled() {
            assertFalse(installed.exists())
            assertFalse(File(storage, ".${pack.id}.staging").exists())
            assertFalse(File(storage, ".${core.id}.staging").exists())
            assertEquals("retained until success", legacyFile.readText())
            assertEquals(0, cleanupCalls)
        }
    }
}
