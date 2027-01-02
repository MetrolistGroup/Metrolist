package com.metrolist.android.playback

import androidx.media3.common.ParserException
import androidx.media3.common.PlaybackException
import androidx.media3.extractor.DefaultExtractorInput
import androidx.media3.extractor.ExtractorOutput
import androidx.media3.extractor.PositionHolder
import androidx.media3.extractor.mkv.MatroskaExtractor
import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.CachedAudioEntity
import com.metrolist.shared.db.entities.KIND_CACHE
import com.metrolist.shared.db.entities.KIND_DOWNLOAD
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.CACHED_AUDIO_PROFILE_ID
import com.metrolist.shared.youtube.playback.PlaybackResource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.EOFException
import java.io.File
import java.io.IOException

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [33])
class AudioCacheCorruptionTest {
    @Test
    fun onlyParserFailuresOfCachedAudioCountAsCorruptCache() {
        val cached = PlaybackResource("song", "file:///cache/song", emptyMap(), null, null, profileId = CACHED_AUDIO_PROFILE_ID)
        val streamed = cached.copy(url = "https://audio.example/song", profileId = "WEB_REMIX")
        val parse =
            PlaybackException(
                "Source error",
                ParserException.createForMalformedContainer("Skipping atom with length > 2147483647 (unsupported).", null),
                PlaybackException.ERROR_CODE_PARSING_CONTAINER_MALFORMED,
            )

        assertTrue(isCorruptCachedAudioFailure(cached, parse))
        assertFalse(isCorruptCachedAudioFailure(streamed, parse))
        assertFalse(isCorruptCachedAudioFailure(cached, EOFException()))
        assertFalse(isCorruptCachedAudioFailure(cached, IOException("timeout")))
        assertFalse(isCorruptCachedAudioFailure(null, parse))
    }

    private fun readDamagedWebm(bytes: ByteArray): ParserException {
        val extractor = CachedAudioExtractorsFactory().createExtractors().first { it.underlyingImplementation is MatroskaExtractor }
        extractor.init(ExtractorOutput.PLACEHOLDER)
        val input = DefaultExtractorInput(bytes.inputStream()::read, 0L, bytes.size.toLong())
        return assertThrows(ParserException::class.java) { extractor.read(input, PositionHolder()) }
    }

    @Test
    fun damagedWebmSkipsDownloadsAndOnlyRemovesTheFailedCacheFile() =
        runBlocking {
            val context = RuntimeEnvironment.getApplication()
            val database = Room.inMemoryDatabaseBuilder(context, MusicDatabase::class.java).setDriver(AndroidSQLiteDriver()).build()
            // Empty EBML header, unknown-length segment and a Void element that extends past EOF.
            val truncated = "1a45dfa38018538067ffec4800".hexToByteArray().copyOf(2048)
            val invalidVarint = truncated.copyOf().apply { this[11] = 0 }
            val eof = readDamagedWebm(truncated)
            val varint = readDamagedWebm(invalidVarint)
            assertTrue(eof.cause is EOFException)
            assertTrue(varint.cause is IllegalStateException)
            val cacheFile =
                File(context.filesDir, "audio_cache/corrupt-cache").apply {
                    parentFile!!.mkdirs()
                    writeBytes(truncated)
                }
            val downloadFile = File(context.cacheDir, "corrupt-download").apply { writeBytes(invalidVarint) }
            try {
                val manager = AudioCacheManager(context, database)

                suspend fun resource(id: String) = manager.getCachedPlaybackResource(SongItem(id, id, null, emptyList(), null))
                for ((id, file, kind) in listOf(
                    Triple("cached", cacheFile, KIND_CACHE),
                    Triple("downloaded", downloadFile, KIND_DOWNLOAD),
                )) {
                    database.dao().upsert(
                        CachedAudioEntity(
                            id,
                            id,
                            "Artist",
                            filePath = file.path,
                            fileSize = 2048,
                            cachedAt = 1,
                            lastAccessedAt = 1,
                            cacheLocation = "INTERNAL",
                            kind = kind,
                        ),
                    )
                }

                val old = checkNotNull(resource("cached"))
                val entry = checkNotNull(database.dao().cachedAudio("cached"))
                database.dao().upsert(entry.copy(cachedAt = 2))
                assertFalse(manager.removeCorruptCache(old, eof))
                assertTrue(cacheFile.exists())
                assertTrue(manager.removeCorruptCache(checkNotNull(resource("cached")), eof))
                assertNull(database.dao().cachedAudio("cached"))
                assertFalse(cacheFile.exists())
                assertFalse(manager.removeCorruptCache(checkNotNull(resource("downloaded")), varint))
                assertNotNull(database.dao().cachedAudio("downloaded"))
                assertTrue(downloadFile.exists())
                assertNull(resource("downloaded"))
                assertFalse(manager.isDownloaded("downloaded"))
                assertTrue(manager.downloadedIds(listOf("downloaded")).isEmpty())
                val saved = checkNotNull(database.dao().cachedAudio("downloaded"))
                database.dao().upsert(saved.copy(cachedAt = 3))
                assertNotNull(resource("downloaded"))

                // Changing the size of the padding leaves a complete container.
                for (length in listOf(1500, 2500)) {
                    val edited = truncated.copyOf(length)
                    val padding = length - 13
                    edited[11] = (0x40 or (padding shr 8)).toByte()
                    edited[12] = padding.toByte()
                    downloadFile.writeBytes(edited)
                    assertNotNull(resource("downloaded"))
                    assertTrue(manager.isDownloaded("downloaded"))
                    assertTrue("downloaded" in manager.downloadedIds(listOf("downloaded")))
                    assertFalse(manager.removeCorruptCache(checkNotNull(resource("downloaded")), eof))
                    assertNotNull(resource("downloaded"))
                }

                // A short read of a complete Void element must not evict the cache.
                cacheFile.writeBytes(downloadFile.readBytes())
                database.dao().upsert(entry.copy(cachedAt = 4))
                assertNull(resource("cached"))
                assertFalse(manager.isCached("cached"))
                database.dao().upsert(entry.copy(cachedAt = 5, fileSize = cacheFile.length()))
                assertFalse(manager.removeCorruptCache(checkNotNull(resource("cached")), eof))
                assertNotNull(resource("cached"))
                cacheFile.writeBytes(truncated.copyOf(1500))
                assertNull(resource("cached"))
                assertFalse(cacheFile.exists())
            } finally {
                database.close()
                cacheFile.delete()
                downloadFile.delete()
            }
        }
}
