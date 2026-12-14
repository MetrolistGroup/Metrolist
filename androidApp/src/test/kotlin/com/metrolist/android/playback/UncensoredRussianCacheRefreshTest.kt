package com.metrolist.android.playback

import androidx.room3.Room
import androidx.sqlite.driver.AndroidSQLiteDriver
import com.metrolist.shared.api.musicvideo.MusicVideoResolver
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.ArtistEntity
import com.metrolist.shared.db.entities.CachedAudioEntity
import com.metrolist.shared.db.entities.KIND_CACHE
import com.metrolist.shared.db.entities.KIND_DOWNLOAD
import com.metrolist.shared.db.entities.SongArtistMap
import com.metrolist.shared.db.entities.SongEntity
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.AlbumPage
import com.metrolist.shared.model.AlbumTiny
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.ffmpeg.DirectPlaybackCache
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.youtube.playback.PlaybackResource
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(manifest = Config.NONE, sdk = [33])
class UncensoredRussianCacheRefreshTest {
    @Test
    fun uncensoredRussianSongsDefaultsToEnabled() {
        val freshSettings = Settings(MapSettings())
        assertTrue(freshSettings.uncensoredRussianSongs)
    }

    @Test
    fun refreshUpdatesOnlyRussianExplicitCachedSongs() =
        runBlocking {
            val context = RuntimeEnvironment.getApplication()
            val previousSettings = runCatching { Settings.shared }.getOrNull()
            Settings.replaceSharedForTest(Settings(MapSettings()).apply { maxSongCacheSize = 64 })
            val database = Room.inMemoryDatabaseBuilder(context, MusicDatabase::class.java).setDriver(AndroidSQLiteDriver()).build()
            val oldBytes = ByteArray(2048) { 0x11 }
            val newBytes = ByteArray(4096) { 0x22 }
            val cleanBytes = ByteArray(2048) { 0x33 }
            val englishBytes = ByteArray(2048) { 0x44 }
            val downloadBytes = ByteArray(2048) { 0x55 }
            val tempDir = File(context.cacheDir, "ru-refresh-test-${System.nanoTime()}").apply { mkdirs() }
            val ruExplicitFile = File(tempDir, "ru_explicit.m4a").apply { writeBytes(oldBytes) }
            val ruCleanFile = File(tempDir, "ru_clean.m4a").apply { writeBytes(cleanBytes) }
            val enExplicitFile = File(tempDir, "en_explicit.m4a").apply { writeBytes(englishBytes) }
            val ruDownloadFile = File(tempDir, "ru_download.m4a").apply { writeBytes(downloadBytes) }
            try {
                val client =
                    OkHttpClient
                        .Builder()
                        .addInterceptor { chain ->
                            Response
                                .Builder()
                                .request(chain.request())
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .header("Content-Type", "audio/mp4")
                                .header("Content-Length", newBytes.size.toString())
                                .body(newBytes.toResponseBody("audio/mp4".toMediaType()))
                                .build()
                        }.build()
                val manager = AudioCacheManager(context, database, client)

                suspend fun seedSong(
                    id: String,
                    title: String,
                    artist: String,
                    explicit: Boolean,
                    file: File,
                    kind: String,
                ) {
                    database.dao().upsert(
                        SongEntity(
                            id = id,
                            title = title,
                            duration = 200,
                            explicit = explicit,
                            explicitness = explicit,
                            isCached = kind == KIND_CACHE,
                            isDownloaded = kind == KIND_DOWNLOAD,
                        ),
                    )
                    database.dao().upsert(ArtistEntity(id = "artist_$id", name = artist))
                    database.dao().upsert(SongArtistMap(songId = id, artistId = "artist_$id", position = 0))
                    database.dao().upsert(
                        CachedAudioEntity(
                            songId = id,
                            title = title,
                            artist = artist,
                            filePath = file.path,
                            mimeType = "audio/mp4",
                            fileSize = file.length(),
                            cachedAt = 1,
                            lastAccessedAt = 1,
                            cacheLocation = "INTERNAL",
                            kind = kind,
                        ),
                    )
                }

                seedSong("ru_explicit", "Монетка", "ЛСП", explicit = true, ruExplicitFile, KIND_CACHE)
                seedSong("ru_clean", "Спокойная ночь", "Кино", explicit = false, ruCleanFile, KIND_CACHE)
                seedSong("en_explicit", "Lose Yourself", "Eminem", explicit = true, enExplicitFile, KIND_CACHE)
                seedSong("ru_download", "Тело", "ЛСП", explicit = true, ruDownloadFile, KIND_DOWNLOAD)

                val resolvedIds = mutableListOf<String>()
                val refreshed =
                    manager.refreshRussianExplicitCache(
                        enabled = true,
                        isRussianExplicit = { song ->
                            song.isExplicit &&
                                (
                                    song.title.any { it in '\u0400'..'\u04FF' } ||
                                        song.artists.any { artist -> artist.name.any { it in '\u0400'..'\u04FF' } }
                                )
                        },
                        isConnected = { true },
                        preferenceMatches = { true },
                        resolveStream = { song ->
                            resolvedIds += song.id
                            PlaybackResource(
                                videoId = song.id,
                                url = "https://audio.example/${song.id}.m4a",
                                headers = emptyMap(),
                                loudnessDb = null,
                                expiresAt = null,
                                contentLengthBytes = newBytes.size.toLong(),
                                mimeType = "audio/mp4",
                                clientName = "TEST",
                                profileId = "TEST",
                                musicVideoId = "mv_${song.id}",
                                isUncensoredAudio = true,
                            )
                        },
                    )

                assertEquals(listOf("ru_explicit"), refreshed)
                assertEquals(listOf("ru_explicit"), resolvedIds)
                assertFalse(ruExplicitFile.exists())

                val updatedEntry = database.dao().cachedAudio("ru_explicit")
                assertNotNull(updatedEntry)
                assertEquals(KIND_CACHE, updatedEntry!!.kind)
                assertArrayEquals(newBytes, File(updatedEntry.filePath).readBytes())
                assertNull(database.dao().cachedAudio("mv_ru_explicit"))

                assertTrue(ruCleanFile.exists())
                assertArrayEquals(cleanBytes, File(database.dao().cachedAudio("ru_clean")!!.filePath).readBytes())
                assertTrue(enExplicitFile.exists())
                assertArrayEquals(englishBytes, File(database.dao().cachedAudio("en_explicit")!!.filePath).readBytes())
                assertTrue(ruDownloadFile.exists())
                assertArrayEquals(downloadBytes, File(database.dao().cachedAudio("ru_download")!!.filePath).readBytes())
            } finally {
                database.close()
                tempDir.deleteRecursively()
                File(context.cacheDir, "audio_cache").deleteRecursively()
                previousSettings?.let(Settings::replaceSharedForTest)
            }
        }

    @Test
    fun offlineToggleRemovesStaleRussianExplicitCacheWithoutTouchingOthers() =
        runBlocking {
            val context = RuntimeEnvironment.getApplication()
            val previousSettings = runCatching { Settings.shared }.getOrNull()
            Settings.replaceSharedForTest(Settings(MapSettings()).apply { maxSongCacheSize = 64 })
            val database = Room.inMemoryDatabaseBuilder(context, MusicDatabase::class.java).setDriver(AndroidSQLiteDriver()).build()
            val tempDir = File(context.cacheDir, "ru-offline-test-${System.nanoTime()}").apply { mkdirs() }
            val ruExplicitFile = File(tempDir, "ru_explicit.m4a").apply { writeBytes(ByteArray(2048) { 0x11 }) }
            val enExplicitFile = File(tempDir, "en_explicit.m4a").apply { writeBytes(ByteArray(2048) { 0x44 }) }
            try {
                val manager = AudioCacheManager(context, database)
                database.dao().upsert(SongEntity(id = "ru_explicit", title = "Монетка", duration = 200, explicit = true, isCached = true))
                database.dao().upsert(SongEntity(id = "en_explicit", title = "Track", duration = 200, explicit = true, isCached = true))
                database.dao().upsert(
                    CachedAudioEntity(
                        songId = "ru_explicit",
                        title = "Монетка",
                        artist = "ЛСП",
                        filePath = ruExplicitFile.path,
                        fileSize = 2048,
                        cachedAt = 1,
                        lastAccessedAt = 1,
                        cacheLocation = "INTERNAL",
                        kind = KIND_CACHE,
                    ),
                )
                database.dao().upsert(
                    CachedAudioEntity(
                        songId = "en_explicit",
                        title = "Track",
                        artist = "Artist",
                        filePath = enExplicitFile.path,
                        fileSize = 2048,
                        cachedAt = 1,
                        lastAccessedAt = 1,
                        cacheLocation = "INTERNAL",
                        kind = KIND_CACHE,
                    ),
                )

                val refreshed =
                    manager.refreshRussianExplicitCache(
                        enabled = false,
                        isRussianExplicit = { it.id == "ru_explicit" },
                        isConnected = { false },
                        preferenceMatches = { true },
                    )

                assertEquals(listOf("ru_explicit"), refreshed)
                assertNull(database.dao().cachedAudio("ru_explicit"))
                assertFalse(ruExplicitFile.exists())
                assertNotNull(database.dao().cachedAudio("en_explicit"))
                assertTrue(enExplicitFile.exists())
            } finally {
                database.close()
                tempDir.deleteRecursively()
                previousSettings?.let(Settings::replaceSharedForTest)
            }
        }

    @Test
    fun directPlaybackCacheDiscardRemovesOnlyMatchingVideoId() {
        val context = RuntimeEnvironment.getApplication()
        val tempDir = File(context.cacheDir, "direct-discard-test-${System.nanoTime()}").apply { mkdirs() }
        val fileA = File(tempDir, "a.m4a").apply { writeBytes(ByteArray(2048) { 0x11 }) }
        val fileB = File(tempDir, "b.m4a").apply { writeBytes(ByteArray(2048) { 0x22 }) }
        val resA =
            PlaybackResource(
                videoId = "ru_song",
                url = "https://audio.example/ru_song.m4a",
                headers = emptyMap(),
                loudnessDb = null,
                expiresAt = null,
                contentLengthBytes = 2048L,
                mimeType = "audio/mp4",
            )
        val resB =
            PlaybackResource(
                videoId = "en_song",
                url = "https://audio.example/en_song.m4a",
                headers = emptyMap(),
                loudnessDb = null,
                expiresAt = null,
                contentLengthBytes = 2048L,
                mimeType = "audio/mp4",
            )
        try {
            assertTrue(DirectPlaybackCache.adoptComplete(resA, fileA, tempDir, 1024L * 1024L))
            assertTrue(DirectPlaybackCache.adoptComplete(resB, fileB, tempDir, 1024L * 1024L))
            assertNotNull(DirectPlaybackCache.completeResource("ru_song"))
            assertNotNull(DirectPlaybackCache.completeResource("en_song"))
            val generationBefore = DirectPlaybackCache.currentGeneration()

            DirectPlaybackCache.discard("ru_song")

            assertTrue(DirectPlaybackCache.currentGeneration() > generationBefore)
            assertNull(DirectPlaybackCache.completeResource("ru_song"))
            assertNotNull(DirectPlaybackCache.completeResource("en_song"))
        } finally {
            DirectPlaybackCache.clear(tempDir)
            tempDir.deleteRecursively()
        }
    }

    @Test
    fun staleToggleDoesNotPublishRefreshedCache() =
        runBlocking {
            val context = RuntimeEnvironment.getApplication()
            val previousSettings = runCatching { Settings.shared }.getOrNull()
            Settings.replaceSharedForTest(Settings(MapSettings()).apply { maxSongCacheSize = 64 })
            val database = Room.inMemoryDatabaseBuilder(context, MusicDatabase::class.java).setDriver(AndroidSQLiteDriver()).build()
            val newBytes = ByteArray(2048) { 0x66 }
            val tempDir = File(context.cacheDir, "ru-stale-test-${System.nanoTime()}").apply { mkdirs() }
            val ruExplicitFile = File(tempDir, "ru_explicit.m4a").apply { writeBytes(ByteArray(2048) { 0x11 }) }
            try {
                var preferenceStillMatches = true
                val client =
                    OkHttpClient
                        .Builder()
                        .addInterceptor { chain ->
                            // Simulate the user flipping the toggle again while the audio download is in flight.
                            preferenceStillMatches = false
                            Response
                                .Builder()
                                .request(chain.request())
                                .protocol(Protocol.HTTP_1_1)
                                .code(200)
                                .message("OK")
                                .header("Content-Type", "audio/mp4")
                                .header("Content-Length", newBytes.size.toString())
                                .body(newBytes.toResponseBody("audio/mp4".toMediaType()))
                                .build()
                        }.build()
                val manager = AudioCacheManager(context, database, client)
                database.dao().upsert(SongEntity(id = "ru_explicit", title = "Монетка", duration = 200, explicit = true, isCached = true))
                database.dao().upsert(
                    CachedAudioEntity(
                        songId = "ru_explicit",
                        title = "Монетка",
                        artist = "ЛСП",
                        filePath = ruExplicitFile.path,
                        fileSize = 2048,
                        cachedAt = 1,
                        lastAccessedAt = 1,
                        cacheLocation = "INTERNAL",
                        kind = KIND_CACHE,
                    ),
                )

                manager.refreshRussianExplicitCache(
                    enabled = false,
                    isRussianExplicit = { it.id == "ru_explicit" },
                    isConnected = { true },
                    preferenceMatches = { preferenceStillMatches },
                    resolveStream = { song ->
                        PlaybackResource(
                            videoId = song.id,
                            url = "https://audio.example/${song.id}.m4a",
                            headers = emptyMap(),
                            loudnessDb = null,
                            expiresAt = null,
                            contentLengthBytes = newBytes.size.toLong(),
                            mimeType = "audio/mp4",
                            clientName = "TEST",
                            profileId = "TEST",
                        )
                    },
                )

                assertNull(database.dao().cachedAudio("ru_explicit"))
                assertFalse(ruExplicitFile.exists())
            } finally {
                database.close()
                tempDir.deleteRecursively()
                File(context.cacheDir, "audio_cache").deleteRecursively()
                previousSettings?.let(Settings::replaceSharedForTest)
            }
        }

    @Test
    fun musicVideoResolverIdentifiesRussianExplicitSongs() =
        runBlocking {
            val resolver = MusicVideoResolver()
            val ruExplicit =
                SongItem(
                    id = "ru_1",
                    title = "Монетка",
                    thumbnail = null,
                    artists = listOf(ArtistTiny(null, "ЛСП")),
                    album = null,
                    duration = 200L,
                    isExplicit = true,
                )
            val ruClean = ruExplicit.copy(id = "ru_2", isExplicit = false)
            val ruLocal = ruExplicit.copy(id = "local_1", isLocal = true)

            assertTrue(resolver.isRussianExplicitSong(ruExplicit))
            assertFalse(resolver.isRussianExplicitSong(ruClean))
            assertFalse(resolver.isRussianExplicitSong(ruLocal))
        }

    @Test
    fun uncensoredVersionUsesTheVideosOwnDuration() =
        runBlocking {
            val artists = listOf(ArtistTiny(null, "Скриптонит"))
            val track =
                SongItem(
                    id = "yak2_track",
                    title = "Як 2",
                    thumbnail = null,
                    artists = artists,
                    album = AlbumTiny("album_2004", "2004"),
                    duration = 164L,
                    isExplicit = true,
                    musicVideoType = "MUSIC_VIDEO_TYPE_ATV",
                )
            // The album video page lists the 4:50 video with the 2:44 album track duration.
            val listedVideo = track.copy(id = "yak2_video", isExplicit = false, musicVideoType = "MUSIC_VIDEO_TYPE_OMV")
            val realDurations = mapOf("yak2_track" to 164L, "yak2_video" to 290L)

            fun resolver(videoDuration: Long) =
                MusicVideoResolver(
                    counterpartLookup = { null },
                    albumLookup = {
                        AlbumPage(AlbumItem("album_2004", "2004", null, artists), listOf(track, listedVideo))
                    },
                    songLookup = { id ->
                        val duration = if (id == "yak2_video") videoDuration else realDurations[id]
                        (if (id == "yak2_video") listedVideo else track).copy(duration = duration)
                    },
                    onClearCounterpartCache = {},
                    onEvictCounterpartCache = {},
                )

            assertNull(resolver(290L).findUncensoredVersion(track))
            assertEquals("yak2_video", resolver(166L).findUncensoredVersion(track)?.id)
        }

    @Test
    fun uncensoredVersionChecksTheExplicitBadgeWhenTheQueueLostIt() =
        runBlocking {
            val artists = listOf(ArtistTiny(null, "ЛСП"))
            // A library song saved without the explicit flag.
            val track =
                SongItem(
                    id = "library_track",
                    title = "Монетка",
                    thumbnail = null,
                    artists = artists,
                    album = AlbumTiny("album_lsp", "Магия"),
                    duration = 200L,
                    musicVideoType = "MUSIC_VIDEO_TYPE_ATV",
                )
            val video = track.copy(id = "library_video", duration = 201L, musicVideoType = "MUSIC_VIDEO_TYPE_OMV")

            fun resolver(explicitOnYouTube: Boolean) =
                MusicVideoResolver(
                    counterpartLookup = { null },
                    albumLookup = { AlbumPage(AlbumItem("album_lsp", "Магия", null, artists), listOf(track, video)) },
                    songLookup = { id -> if (id == video.id) video else track.copy(isExplicit = explicitOnYouTube) },
                    onClearCounterpartCache = {},
                    onEvictCounterpartCache = {},
                )

            assertEquals("library_video", resolver(true).findUncensoredVersion(track)?.id)
            assertTrue(resolver(true).isRussianExplicitSong(track))
            assertNull(resolver(false).findUncensoredVersion(track))
            assertFalse(resolver(false).isRussianExplicitSong(track))
        }
}
