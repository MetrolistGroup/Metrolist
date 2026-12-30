package com.metrolist.shared.backup

import androidx.sqlite.execSQL
import com.metrolist.shared.constants.DatabaseLikesRecoveryVersionKey
import com.metrolist.shared.db.DATABASE_VERSION
import com.metrolist.shared.db.JdbcSQLiteDriver
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.ArtistEntity
import com.metrolist.shared.db.entities.Event
import com.metrolist.shared.db.entities.PlaylistEntity
import com.metrolist.shared.db.entities.PlaylistSongMap
import com.metrolist.shared.db.entities.SongArtistMap
import com.metrolist.shared.db.entities.SongEntity
import com.metrolist.shared.db.getDatabaseBuilder
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.settings.PortableSetting
import com.metrolist.shared.settings.PortableSettings
import com.metrolist.shared.settings.SettingType
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.SongLikeState
import com.russhwolf.settings.MapSettings
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.Json
import okio.Buffer
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.encoding.Base64
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

// Reduced schemas from upstream Room exports and BitChord Replay JSON.
class ForeignLibraryImportTest {
    private val directory = Files.createTempDirectory("foreign-import").toFile()

    @BeforeTest
    fun setUp() {
        Settings.replaceSharedForTest(Settings(MapSettings()))
        SongLikeState.refreshFromSettings()
    }

    @AfterTest
    fun cleanUp() {
        Settings.replaceSharedForTest(null)
        directory.deleteRecursively()
    }

    @Test
    fun innerTuneBackupMergesIntoExistingLibraryWithoutDuplicatesOnReimport() =
        runBlocking {
            val source =
                sourceDatabase(
                    "innertune.db",
                    INNERTUNE_DDL +
                        listOf(
                            "INSERT INTO song VALUES ('aaaaaaaaaaa','Liked song',200,'https://img/a',NULL,NULL,1,5000,1700000000000)",
                            "INSERT INTO song VALUES ('bbbbbbbbbbb','Playlist song',180,NULL,NULL,NULL,0,0,NULL)",
                            "INSERT INTO song VALUES ('/sdcard/x.mp3','Local file',10,NULL,NULL,NULL,1,0,NULL)",
                            "INSERT INTO song VALUES ('ccccccccccc','Cached only',100,NULL,NULL,NULL,0,0,NULL)",
                            "INSERT INTO artist VALUES ('UCartist0000000000000001','Artist One',NULL,0,1700000000000)",
                            "INSERT INTO artist VALUES ('UCartist0000000000000002','Not saved',NULL,0,NULL)",
                            "INSERT INTO album VALUES ('MPREb_album1','Album One',2020,NULL,NULL,10,3000,0,1700000000000)",
                            "INSERT INTO song_artist_map VALUES ('bbbbbbbbbbb','UCartist0000000000000001',0)",
                            "INSERT INTO playlist VALUES ('p1','Road',NULL)",
                            "INSERT INTO playlist VALUES ('p2','Saved mix','PLremote')",
                            "INSERT INTO playlist_song_map (playlistId,songId,position) VALUES ('p1','aaaaaaaaaaa',1)",
                            "INSERT INTO playlist_song_map (playlistId,songId,position) VALUES ('p1','bbbbbbbbbbb',0)",
                            "INSERT INTO playlist_song_map (playlistId,songId,position) VALUES ('p1','/sdcard/x.mp3',2)",
                            "INSERT INTO playlist_song_map (playlistId,songId,position) VALUES ('p2','aaaaaaaaaaa',0)",
                            "INSERT INTO event (songId,timestamp,playTime) VALUES ('aaaaaaaaaaa',1700000100000,90000)",
                        ),
                )
            val library = read(source)
            assertEquals(ForeignLibraryFamily.INNERTUNE, library.family)

            withDestination { database ->
                val dao = database.dao()
                dao.upsert(SongEntity(id = "aaaaaaaaaaa", title = "Existing title"))
                dao.upsert(SongEntity(id = "bbbbbbbbbbb", title = "Existing B"))
                val road = PlaylistEntity(name = "Road", isLocal = true)
                dao.insert(road)
                dao.insert(PlaylistSongMap(playlistId = road.id, songId = "bbbbbbbbbbb", position = 0))

                val likes = mutableListOf<SongItem>()
                val summary = database.importForeignLibrary(library) { likes += it }

                assertEquals(2, summary.songs)
                assertEquals(1, summary.likes)
                assertEquals(1, summary.plays)
                assertEquals(2, summary.playlists)
                assertEquals(1, summary.skippedSongs)
                assertEquals(listOf("aaaaaaaaaaa"), likes.map(SongItem::id))
                val liked = assertNotNull(dao.getSongById("aaaaaaaaaaa")).song
                assertEquals("Existing title", liked.title)
                assertTrue(liked.liked)
                assertNotNull(liked.inLibrary)
                assertEquals(90000, liked.totalPlayTime)
                assertNull(dao.getSongById("ccccccccccc"))
                assertNull(dao.getSongById("/sdcard/x.mp3"))
                assertEquals(listOf("bbbbbbbbbbb", "aaaaaaaaaaa"), playlistSongIds(database, road.id))
                val remote = assertNotNull(dao.findPlaylistEntity("PLremote"))
                assertFalse(remote.isLocal)
                assertEquals(listOf("aaaaaaaaaaa"), playlistSongIds(database, remote.id))
                assertNotNull(dao.getArtistById("UCartist0000000000000001")?.bookmarkedAt)
                assertNull(dao.getArtistById("UCartist0000000000000002"))
                assertNotNull(
                    dao
                        .album("MPREb_album1")
                        .first()
                        ?.album
                        ?.bookmarkedAt,
                )

                val again = database.importForeignLibrary(library) { likes += it }
                assertEquals(0, again.likes)
                assertEquals(0, again.plays)
                assertEquals(90000, assertNotNull(dao.getSongById("aaaaaaaaaaa")).song.totalPlayTime)
                assertEquals(1, likes.size)
                assertEquals(1, dao.eventCount().first())
                assertEquals(listOf("bbbbbbbbbbb", "aaaaaaaaaaa"), playlistSongIds(database, road.id))
                assertEquals(1, dao.allPlaylists().first().count { it.name == "Road" })
            }
        }

    @Test
    fun bitChordReplayKeepsMonthlyTotalsAndOnlyRecordedTimestamps() =
        runBlocking {
            val json =
                """
                {
                  "app":"bitchord","version":1,"settings":{"download_liked_songs":{"type":"boolean","value":"true"}},
                  "listening":[
                    {"month":"2025-02","tracks":[
                      {"id":"aaaaaaaaaaa","title":"New title","ms":32000,"last":1738454400000,"plays":2},
                      {"id":"bbbbbbbbbbb","title":"Episode","podcast":true,"ms":5000},
                      {"id":"local:/file","title":"Offline","ms":6000,"last":1738454400000}
                    ]},
                    {"month":"2025-01","tracks":[
                      {"id":"aaaaaaaaaaa","title":"Old title","artist":"Singer","artistId":"UCsinger","album":"Album",
                       "ms":123000,"last":1735776000000,"plays":4,"days":{"2025-01-02":{"ms":123000,"plays":4}}}
                    ]}
                  ]
                }
                """.trimIndent()
            withDestination { database ->
                val dao = database.dao()

                suspend fun load(text: String) =
                    text.byteInputStream().use { database.importForeignBackup(it, directory.resolve("staging"), JdbcSQLiteDriver()) }

                assertFailsWith<UnsupportedForeignLibraryException> { load(json.replace("bitchord", "other")) }
                assertFailsWith<UnsupportedForeignLibraryException> { load(json.replace("\"version\":1", "\"version\":2")) }
                assertFailsWith<UnsupportedForeignLibraryException> { load(json.replace("2025-02", "2025-01")) }
                assertEquals(0, dao.eventCount().first())
                val summary = load(json)
                assertEquals(ForeignLibraryFamily.BITCHORD, summary.family)
                assertEquals(2, summary.songs)
                assertEquals(2, summary.plays)
                assertEquals(0, summary.likes)
                val song = assertNotNull(dao.getSongById("aaaaaaaaaaa"))
                assertEquals("New title", song.title)
                assertEquals("Singer", song.artists.single().name)
                assertEquals("Album", song.song.albumName)
                assertEquals(155000L, song.song.totalPlayTime)
                assertTrue(assertNotNull(dao.getSongById("bbbbbbbbbbb")).song.isEpisode)
                assertTrue(
                    dao
                        .events()
                        .first()
                        .none { it.event.playTimeKnown },
                )
                assertEquals(0, load(json).plays)
                assertEquals(
                    155000L,
                    dao
                        .getSongById("aaaaaaaaaaa")
                        ?.song
                        ?.totalPlayTime,
                )
            }
        }

    @Test
    fun bitChordForksMergeSavedSongsWithReplayAndKeepPlaylistOrder() =
        runBlocking {
            val replay = """[{"month":"2025-02","tracks":[{"id":"aaaaaaaaaaa","title":"Played","ms":42000,"last":1738454400000}]}]"""
            val lists =
                """
                [{"id":"list","title":"Mix","songs":[
                  {"videoId":"bbbbbbbbbbb","title":"Second","artist":"Singer","durationText":"1:30","isVideo":true},
                  {"videoId":"aaaaaaaaaaa","title":"First"},
                  {"videoId":"local:42","title":"Offline"}
                ]},{"id":"other","title":"Mix","songs":[
                  {"videoId":"aaaaaaaaaaa","title":"First"},
                  {"videoId":"bbbbbbbbbbb","title":"Second"}
                ]}]
                """.trimIndent()
            val bitChard =
                assertNotNull(
                    Buffer()
                        .writeUtf8(
                            """
                            {"app":"bitchard","version":1,"listening":$replay,"playlists":$lists,
                             "favorites":[{"videoId":"aaaaaaaaaaa","title":"First","albumName":"Record"}]}
                            """.trimIndent(),
                        ).readBitChordBackupOrNull(),
                )
            val liked = bitChard.songs.single { it.liked }
            assertEquals(42000L, liked.totalPlayTimeMs)
            assertEquals("Record", liked.albumName)
            assertEquals(90, bitChard.songs.single { it.isVideo }.durationSeconds)
            val sonara = """{"app":"bitchord","version":1,"listening":[],"localPlaylists":${Json.encodeToString(lists)}}"""
            val sonaraLibrary = assertNotNull(Buffer().writeUtf8(sonara).readBitChordBackupOrNull())
            assertFailsWith<UnsupportedForeignLibraryException> {
                Buffer().writeUtf8(sonara.replace("other", "list")).readBitChordBackupOrNull()
            }
            val legacy = PlaylistEntity(name = "Mix", isLocal = true)
            withDestination { database ->
                database.dao().insert(legacy)
                database.importForeignLibrary(bitChard.copy(playlists = bitChard.playlists.take(1))) {}
            }
            withDestination { database ->
                val imported = mutableSetOf<String>()
                for (library in listOf(bitChard, sonaraLibrary)) {
                    // The newly added list comes first after reopening the database.
                    database.importForeignLibrary(library.copy(playlists = library.playlists.reversed())) {}
                    assertEquals(listOf("bbbbbbbbbbb", "aaaaaaaaaaa"), playlistSongIds(database, legacy.id))
                    val copies =
                        database
                            .dao()
                            .allPlaylists()
                            .first()
                            .filter { it.id !in imported }
                    assertEquals(2, copies.size)
                    assertTrue(copies.all { it.isLocal && it.browseId == null })
                    val tracks = copies.associate { it.id to playlistSongIds(database, it.id) }
                    assertEquals(setOf(listOf("bbbbbbbbbbb", "aaaaaaaaaaa"), listOf("aaaaaaaaaaa", "bbbbbbbbbbb")), tracks.values.toSet())
                    imported.addAll(tracks.keys)
                    val renamed = library.playlists.map { it.copy(name = "Renamed") }
                    database.importForeignLibrary(library.copy(playlists = renamed)) {}
                    assertEquals(
                        imported,
                        database
                            .dao()
                            .allPlaylists()
                            .first()
                            .map { it.id }
                            .toSet(),
                    )
                    for ((id, order) in tracks) assertEquals(order, playlistSongIds(database, id))
                }
            }
            val auden = """{"app":"auden","version":2,"listening":$replay,"library":{}}"""
            assertEquals(bitChard.plays, Buffer().writeUtf8(auden).readBitChordBackupOrNull()?.plays)
        }

    @Test
    fun archiveTuneAndViviPreserveMediaTypesAndPlaylistMetadata() {
        val source =
            sourceDatabase(
                "song.db",
                INNERTUNE_DDL +
                    listOf(
                        "ALTER TABLE song ADD COLUMN isMusicVideo INTEGER",
                        "ALTER TABLE song ADD COLUMN isPodcast INTEGER",
                        "ALTER TABLE song ADD COLUMN isVideo INTEGER",
                        "ALTER TABLE song ADD COLUMN isPodcastEpisode INTEGER",
                        "ALTER TABLE song ADD COLUMN isUploaded INTEGER",
                        "ALTER TABLE playlist ADD COLUMN createdAt INTEGER",
                        "ALTER TABLE playlist ADD COLUMN lastUpdateTime INTEGER",
                        "ALTER TABLE playlist ADD COLUMN thumbnailUrl TEXT",
                        "INSERT INTO song (id,title,duration,liked,totalPlayTime,isMusicVideo) VALUES ('aaaaaaaaaaa','Clip',90,1,0,1)",
                        "INSERT INTO song (id,title,duration,liked,totalPlayTime,isPodcast) VALUES ('bbbbbbbbbbb','Talk',120,1,0,1)",
                        "INSERT INTO song (id,title,duration,liked,totalPlayTime,isVideo) VALUES ('ccccccccccc','Video',90,1,0,1)",
                        "INSERT INTO song (id,title,duration,liked,totalPlayTime,isUploaded) VALUES ('ddddddddddd','Upload',90,1,0,1)",
                        "INSERT INTO song (id,title,duration,liked,totalPlayTime,isPodcastEpisode) VALUES ('eeeeeeeeeee','Talk',120,1,0,1)",
                        "INSERT INTO playlist VALUES ('p','Mix','VLPLmix',1000,2000,'https://img/cover')",
                    ),
            )
        val library = read(source)
        val songs = library.songs.associateBy(ForeignSong::id)
        assertTrue(songs.getValue("aaaaaaaaaaa").isVideo)
        assertTrue(songs.getValue("bbbbbbbbbbb").isEpisode)
        assertTrue(songs.getValue("ccccccccccc").isVideo)
        assertTrue(songs.getValue("ddddddddddd").isUploaded)
        assertTrue(songs.getValue("eeeeeeeeeee").isEpisode)
        val playlist = library.playlists.single()
        assertEquals("PLmix", playlist.browseId)
        assertEquals(1000L, playlist.createdAt)
        assertEquals(2000L, playlist.updatedAt)
        assertEquals("https://img/cover", playlist.thumbnailUrl)

        runBlocking {
            withDestination { database ->
                val dao = database.dao()
                dao.upsert(SongEntity(id = "aaaaaaaaaaa", title = "Existing", customTitle = "My edit"))
                dao.upsert(SongEntity(id = "bbbbbbbbbbb", title = "Cached episode"))
                dao.upsert(SongEntity(id = "ddddddddddd", title = "Cached upload"))
                database.importForeignLibrary(library) {}

                val video = assertNotNull(dao.getSongById("aaaaaaaaaaa")).song
                assertTrue(video.isVideo)
                assertEquals("Existing", video.title)
                assertEquals("My edit", video.customTitle)
                assertTrue(assertNotNull(dao.getSongById("bbbbbbbbbbb")).song.isEpisode)
                assertTrue(assertNotNull(dao.getSongById("ddddddddddd")).song.isUploaded)
            }
        }
    }

    @Test
    fun kreate3KeepsTheActiveProfilesLibrarySeparate() {
        val source =
            sourceDatabase(
                "kreate.db",
                listOf(
                    "CREATE TABLE user (id TEXT, active_since INTEGER, last_seen INTEGER)",
                    "CREATE TABLE song (id TEXT, origin TEXT, name TEXT, duration INTEGER, thumbnail TEXT, is_explicit INTEGER, album_id TEXT)",
                    "CREATE TABLE user_song (user_id TEXT, song_id TEXT, name TEXT, artists TEXT, thumbnail TEXT, liked_at INTEGER)",
                    "CREATE TABLE artist (id TEXT, origin TEXT, name TEXT, thumbnail TEXT)",
                    "CREATE TABLE album (id TEXT, origin TEXT, name TEXT, thumbnail TEXT, year INTEGER)",
                    "CREATE TABLE user_artist (user_id TEXT, artist_id TEXT, name TEXT, thumbnail TEXT, follow_since INTEGER)",
                    "CREATE TABLE user_album (user_id TEXT, album_id TEXT, name TEXT, thumbnail TEXT, bookmarked_at INTEGER)",
                    "CREATE TABLE song_artist_map (song_id TEXT, artist_id TEXT)",
                    "CREATE TABLE user_playlist (user_id TEXT, playlist_id INTEGER, name TEXT, origin TEXT, remote_id TEXT)",
                    "CREATE TABLE song_playlist_map (playlist_id INTEGER, song_id TEXT, position INTEGER)",
                    "CREATE TABLE playback_history (id INTEGER, user_id TEXT, song_id TEXT, created_at INTEGER, time_spent INTEGER)",
                    "INSERT INTO user VALUES ('old',1,2), ('current',3,NULL)",
                    "INSERT INTO song VALUES ('aaaaaaaaaaa','YOUTUBE','Song',180,NULL,1,'MPREalbum'),('bbbbbbbbbbb','LOCAL','File',90,NULL,0,NULL)",
                    "INSERT INTO song VALUES ('ccccccccccc','YOUTUBE','Second',120,NULL,0,NULL)",
                    "INSERT INTO user_song VALUES ('old','aaaaaaaaaaa','Private',NULL,NULL,-1),('current','aaaaaaaaaaa','Mine',NULL,NULL,1234)",
                    "INSERT INTO artist VALUES ('UCartist','YOUTUBE','Artist',NULL)",
                    "INSERT INTO user_artist VALUES ('old','UCartist','Private',NULL,100),('current','UCartist',NULL,NULL,200)",
                    "INSERT INTO song_artist_map VALUES ('aaaaaaaaaaa','UCartist')",
                    "INSERT INTO album VALUES ('MPREalbum','YOUTUBE','Record',NULL,2025)",
                    "INSERT INTO user_album VALUES ('current','MPREalbum',NULL,NULL,300)",
                    "INSERT INTO user_playlist VALUES ('old',1,'Private','LOCAL',NULL),('current',2,'List','YOUTUBE','VLPLlist')",
                    "INSERT INTO user_playlist VALUES ('current',3,'Mix','LOCAL',NULL),('current',4,'Mix','LOCAL',NULL)",
                    "INSERT INTO song_playlist_map VALUES (2,'aaaaaaaaaaa',0)",
                    "INSERT INTO song_playlist_map VALUES (3,'aaaaaaaaaaa',0),(3,'ccccccccccc',1),(4,'ccccccccccc',0),(4,'aaaaaaaaaaa',1)",
                    "INSERT INTO playback_history VALUES (1,'old','aaaaaaaaaaa',3000,10),(2,'current','aaaaaaaaaaa',4000,45)",
                ),
            )
        val library = read(source)
        val song = library.songs.single { it.id == "aaaaaaaaaaa" }
        assertEquals("Mine", song.title)
        assertTrue(song.liked)
        assertEquals("Artist", song.artists.single().name)
        assertEquals("Record", song.albumName)
        assertEquals(200L, library.artists.single().bookmarkedAt)
        assertEquals(300L, library.albums.single().bookmarkedAt)
        assertEquals(ForeignPlaylist("List", "PLlist", listOf(song.id)), library.playlists.single { it.browseId != null })
        assertEquals(ForeignPlay(song.id, 4000, 45000), library.plays.single())
        runBlocking {
            withDestination { database ->
                val dao = database.dao()
                val existing = PlaylistEntity(name = "Mix", isLocal = true)
                dao.insert(existing)
                database.importForeignLibrary(library) {}
                database.importForeignLibrary(library.copy(playlists = library.playlists.reversed())) {}
                val copies = dao.allPlaylists().first().filter { it.isLocal && it.id != existing.id }
                assertEquals(listOf("Mix", "Mix"), copies.map { it.name })
                assertEquals(
                    setOf(listOf("aaaaaaaaaaa", "ccccccccccc"), listOf("ccccccccccc", "aaaaaaaaaaa")),
                    copies.map { playlistSongIds(database, it.id) }.toSet(),
                )

                // Another profile's backup can reuse a numeric playlist ID.
                JdbcSQLiteDriver().open(source.absolutePath).use { connection ->
                    connection.execSQL("UPDATE user SET active_since = 4 WHERE id = 'old'")
                    connection.execSQL("UPDATE user_playlist SET user_id = 'old' WHERE playlist_id = 3")
                    connection.execSQL("DELETE FROM song_playlist_map WHERE playlist_id = 3 AND position = 1")
                }
                database.importForeignLibrary(read(source)) {}
                assertTrue(playlistSongIds(database, existing.id).isEmpty())
                val mixes = dao.allPlaylists().first().filter { it.name == "Mix" && it.id != existing.id }
                assertEquals(3, mixes.size)
                val other = mixes.single { mix -> copies.none { it.id == mix.id } }
                assertEquals(listOf(song.id), playlistSongIds(database, other.id))
            }
        }
    }

    @Test
    fun legacySimpMusicReimportsKeepSameNameLocalCopiesSeparateAndOrdered() =
        runBlocking {
            val source =
                sourceDatabase(
                    "legacy.db",
                    listOf(
                        "CREATE TABLE song (videoId TEXT, title TEXT, liked INTEGER, artistName TEXT, durationSeconds INTEGER, duration TEXT, videoType TEXT)",
                        "CREATE TABLE local_playlist (id INTEGER, title TEXT, tracks TEXT, thumbnail TEXT, youtubePlaylistId TEXT)",
                        "INSERT INTO song VALUES ('aaaaaaaaaaa','Video',0,NULL,0,'3:30','MUSIC_VIDEO_TYPE_OMV')",
                        "INSERT INTO song VALUES ('bbbbbbbbbbb','Song',0,NULL,180,NULL,NULL)",
                        """INSERT INTO local_playlist VALUES (1,'Mix','["aaaaaaaaaaa","aaaaaaaaaaa"]','https://img/cover','VLPLmix')""",
                        """INSERT INTO local_playlist VALUES (2,'Mix','["bbbbbbbbbbb","aaaaaaaaaaa"]',NULL,'VLPLother')""",
                        """INSERT INTO local_playlist VALUES (3,'Mix','["bbbbbbbbbbb"]',NULL,NULL)""",
                        """INSERT INTO local_playlist VALUES (4,'Mix','["aaaaaaaaaaa","bbbbbbbbbbb"]',NULL,'VLPLmix')""",
                        """INSERT INTO local_playlist VALUES (5,'Mix','["aaaaaaaaaaa"]',NULL,NULL)""",
                    ),
                )
            val library = read(source)
            val video = library.songs.single { it.id == "aaaaaaaaaaa" }
            assertEquals(210, video.durationSeconds)
            assertTrue(video.isVideo)
            withDestination { database ->
                val dao = database.dao()
                database.importForeignLibrary(library) {}
                database.importForeignLibrary(library.copy(playlists = library.playlists.reversed())) {}
                val copies = dao.allPlaylists().first()
                assertEquals(5, copies.size)
                assertTrue(copies.all { it.isLocal && it.isEditable && it.browseId == null })
                val mix = copies.single { it.thumbnailUrl == "https://img/cover" }
                assertEquals(listOf("aaaaaaaaaaa", "aaaaaaaaaaa"), playlistSongIds(database, mix.id))
                assertEquals(
                    setOf(
                        listOf("bbbbbbbbbbb", "aaaaaaaaaaa"),
                        listOf("bbbbbbbbbbb"),
                        listOf("aaaaaaaaaaa", "bbbbbbbbbbb"),
                        listOf("aaaaaaaaaaa"),
                    ),
                    copies.filterNot { it.id == mix.id }.map { playlistSongIds(database, it.id) }.toSet(),
                )

                // An older importer kept the original browse ID on the local copy.
                val legacy = PlaylistEntity(name = "Mix", browseId = "PLlegacy", isLocal = true)
                dao.insert(legacy)
                val secondLegacy = PlaylistEntity(name = "Mix", browseId = "PLlegacy", isLocal = true)
                dao.insert(secondLegacy)
                val remote = PlaylistEntity(name = "Mix", browseId = "PLlegacy", isLocal = false)
                dao.insert(remote)
                val expanded =
                    library.playlists.single { it.sourceLocalId == "1" }.copy(browseId = "PLlegacy", songIds = List(3) { video.id })
                val other = library.playlists.single { it.sourceLocalId == "4" }.copy(browseId = "PLlegacy")
                database.importForeignLibrary(library.copy(playlists = listOf(expanded, other))) {}
                database.importForeignLibrary(library.copy(playlists = listOf(other, expanded))) {}
                assertEquals(copies.size + 3, dao.allPlaylists().first().size)
                assertEquals(other.songIds, playlistSongIds(database, secondLegacy.id))
                assertEquals(expanded.songIds, playlistSongIds(database, legacy.id))
                assertTrue(playlistSongIds(database, remote.id).isEmpty())
            }
        }

    @Test
    fun outerTuneSchemaWithoutPlayTimeColumnsIsRead() {
        val source =
            sourceDatabase(
                "outertune.db",
                listOf(
                    "CREATE TABLE `song` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `duration` INTEGER NOT NULL, `thumbnailUrl` TEXT, `inLibrary` INTEGER, `isLocal` INTEGER NOT NULL DEFAULT 0, `localPath` TEXT, `dateDownload` INTEGER, `liked` INTEGER NOT NULL, `likedDate` INTEGER, `trackNumber` INTEGER, `discNumber` INTEGER, `albumId` TEXT, `albumName` TEXT, `year` INTEGER, `date` INTEGER, `dateModified` INTEGER, PRIMARY KEY(`id`))",
                    "CREATE TABLE `playlist` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `browseId` TEXT, `isEditable` INTEGER NOT NULL DEFAULT 1, `bookmarkedAt` INTEGER, `thumbnailUrl` TEXT, `remoteSongCount` INTEGER, `playEndpointParams` TEXT, `shuffleEndpointParams` TEXT, `radioEndpointParams` TEXT, `isLocal` INTEGER NOT NULL DEFAULT 0, PRIMARY KEY(`id`))",
                    "CREATE TABLE `playlist_song_map` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `playlistId` TEXT NOT NULL, `songId` TEXT NOT NULL, `position` INTEGER NOT NULL, `setVideoId` TEXT)",
                    "INSERT INTO song (id,title,duration,liked,likedDate,isLocal) VALUES ('aaaaaaaaaaa','Song',100,1,1600000000000,0)",
                    "INSERT INTO song (id,title,duration,liked,isLocal,localPath) VALUES ('dddddddddddd','Local',100,1,1,'/x.mp3')",
                ),
            )
        val library = read(source)
        assertEquals(ForeignLibraryFamily.INNERTUNE, library.family)
        val song = library.songs.single { it.id == "aaaaaaaaaaa" }
        assertTrue(song.liked)
        assertEquals(1600000000000, song.likedAt)
        assertEquals(0, song.totalPlayTimeMs)
        assertTrue(library.songs.single { it.id == "dddddddddddd" }.isLocal)
    }

    @Test
    fun viMusicFamilyMapsLikesDislikesDurationsArtistsAndHistory() {
        val source =
            sourceDatabase(
                "vimusic.db",
                listOf(
                    "CREATE TABLE `Song` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `artistsText` TEXT, `durationText` TEXT, `thumbnailUrl` TEXT, `likedAt` INTEGER, `totalPlayTimeMs` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                    "CREATE TABLE `Artist` (`id` TEXT NOT NULL, `name` TEXT, `thumbnailUrl` TEXT, `timestamp` INTEGER, `bookmarkedAt` INTEGER, PRIMARY KEY(`id`))",
                    "CREATE TABLE `Album` (`id` TEXT NOT NULL, `title` TEXT, `thumbnailUrl` TEXT, `year` TEXT, `authorsText` TEXT, `shareUrl` TEXT, `timestamp` INTEGER, `bookmarkedAt` INTEGER, PRIMARY KEY(`id`))",
                    "CREATE TABLE `SongArtistMap` (`songId` TEXT NOT NULL, `artistId` TEXT NOT NULL, PRIMARY KEY(`songId`, `artistId`))",
                    "CREATE TABLE `SongAlbumMap` (`songId` TEXT NOT NULL, `albumId` TEXT NOT NULL, `position` INTEGER, PRIMARY KEY(`songId`, `albumId`))",
                    "CREATE TABLE `Playlist` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `name` TEXT NOT NULL, `browseId` TEXT)",
                    "CREATE TABLE `SongPlaylistMap` (`songId` TEXT NOT NULL, `playlistId` INTEGER NOT NULL, `position` INTEGER NOT NULL, PRIMARY KEY(`songId`, `playlistId`))",
                    "CREATE TABLE `Event` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `songId` TEXT NOT NULL, `timestamp` INTEGER NOT NULL, `playTime` INTEGER NOT NULL)",
                    "INSERT INTO Song VALUES ('aaaaaaaaaaa','Liked','A, B','3:25',NULL,1700000000000,1000)",
                    "INSERT INTO Song VALUES ('bbbbbbbbbbb','Disliked','C','1:02:03',NULL,-1,0)",
                    "ALTER TABLE Song ADD COLUMN podcastBrowseId TEXT",
                    "ALTER TABLE Song ADD COLUMN album TEXT",
                    "UPDATE Song SET podcastBrowseId = 'MPSPshow', album = 'Show' WHERE id = 'bbbbbbbbbbb'",
                    "INSERT INTO Artist VALUES ('UCartist0000000000000001','Artist A',NULL,0,1700000000000)",
                    "INSERT INTO Album VALUES ('MPREb_album1','Album',NULL,'2019',NULL,NULL,0,NULL)",
                    "INSERT INTO SongArtistMap VALUES ('aaaaaaaaaaa','UCartist0000000000000001')",
                    "INSERT INTO SongAlbumMap VALUES ('aaaaaaaaaaa','MPREb_album1',0)",
                    "INSERT INTO Playlist (name,browseId) VALUES ('Mine',NULL)",
                    "INSERT INTO Playlist (name,browseId) VALUES ('Imported','VLPLimported')",
                    "INSERT INTO SongPlaylistMap VALUES ('bbbbbbbbbbb',1,1)",
                    "INSERT INTO SongPlaylistMap VALUES ('aaaaaaaaaaa',1,0)",
                    "INSERT INTO Event (songId,timestamp,playTime) VALUES ('aaaaaaaaaaa',1700000100000,1000)",
                ),
            )
        val library = read(source)
        assertEquals(ForeignLibraryFamily.VIMUSIC, library.family)
        val liked = library.songs.single { it.id == "aaaaaaaaaaa" }
        assertTrue(liked.liked)
        assertEquals(205, liked.durationSeconds)
        assertEquals(listOf(ForeignArtist("UCartist0000000000000001", "Artist A")), liked.artists)
        assertEquals("Album", liked.albumName)
        val disliked = library.songs.single { it.id == "bbbbbbbbbbb" }
        assertFalse(disliked.liked)
        assertTrue(disliked.isEpisode)
        assertEquals("Show", disliked.albumName)
        assertEquals(3723, disliked.durationSeconds)
        assertEquals(listOf(ForeignArtist(null, "C")), disliked.artists)
        assertEquals(
            listOf(
                ForeignPlaylist(
                    "Mine",
                    null,
                    listOf("aaaaaaaaaaa", "bbbbbbbbbbb"),
                    isEditable = true,
                    localCopy = true,
                    sourceLocalId = "1",
                ),
                ForeignPlaylist("Imported", "PLimported", emptyList(), isEditable = true, localCopy = true, sourceLocalId = "2"),
            ),
            library.playlists,
        )
        assertEquals(listOf(ForeignPlay("aaaaaaaaaaa", 1700000100000, 1000)), library.plays)
        assertEquals(listOf("UCartist0000000000000001"), library.artists.map(ForeignBookmark::id))
        assertTrue(library.albums.isEmpty())
    }

    @Test
    fun kreateSnakeCaseSchemaIsRead() {
        val source =
            sourceDatabase(
                "data.db",
                listOf(
                    "CREATE TABLE `songs` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `artists` TEXT, `duration` TEXT, `thumbnail_url` TEXT, `liked_at` INTEGER, `total_playtime` INTEGER NOT NULL, `is_explicit` INTEGER NOT NULL, `is_local` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                    "CREATE TABLE `playlists` (`name` TEXT NOT NULL, `browse_id` TEXT, `editable` INTEGER NOT NULL, `youtube` INTEGER NOT NULL, `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `is_pinned` INTEGER NOT NULL, `is_monthly` INTEGER NOT NULL)",
                    "CREATE TABLE `song_playlist_map` (`song_id` TEXT NOT NULL, `playlist_id` INTEGER NOT NULL, `position` INTEGER NOT NULL, `set_video_id` TEXT, PRIMARY KEY(`song_id`, `playlist_id`))",
                    "CREATE TABLE `playback_history` (`song_id` TEXT NOT NULL, `created_at` INTEGER NOT NULL, `time_spent` INTEGER NOT NULL, `id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL)",
                    "INSERT INTO songs VALUES ('aaaaaaaaaaa','Song','Someone','4:00',NULL,1700000000000,240000,1,0)",
                    "INSERT INTO playlists (name,browse_id,editable,youtube,is_pinned,is_monthly) VALUES ('Synced','VLPLsynced',1,1,0,0)",
                    "INSERT INTO song_playlist_map VALUES ('aaaaaaaaaaa',1,0,NULL)",
                    "INSERT INTO playback_history (song_id,created_at,time_spent) VALUES ('aaaaaaaaaaa',1700000200000,240000)",
                ),
            )
        val library = read(source)
        assertEquals(ForeignLibraryFamily.KREATE, library.family)
        val song = library.songs.single()
        assertTrue(song.liked)
        assertTrue(song.explicit)
        assertEquals(240, song.durationSeconds)
        assertEquals(240000, song.totalPlayTimeMs)
        assertEquals(listOf(ForeignPlaylist("Synced", "PLsynced", listOf("aaaaaaaaaaa"), isEditable = true)), library.playlists)
        assertEquals(listOf(ForeignPlay("aaaaaaaaaaa", 1700000200000, 240000)), library.plays)
    }

    @Test
    fun simpMusicZipBackupIsStagedDetectedAndMapped() =
        runBlocking {
            val source =
                sourceDatabase(
                    "Music Database",
                    listOf(
                        "CREATE TABLE `song` (`videoId` TEXT NOT NULL, `albumId` TEXT, `albumName` TEXT, `artistId` TEXT, `artistName` TEXT, `duration` TEXT NOT NULL, `durationSeconds` INTEGER NOT NULL, `isAvailable` INTEGER NOT NULL, `isExplicit` INTEGER NOT NULL, `likeStatus` TEXT NOT NULL, `thumbnails` TEXT, `title` TEXT NOT NULL, `videoType` TEXT NOT NULL, `category` TEXT, `resultType` TEXT, `liked` INTEGER NOT NULL, `totalPlayTime` INTEGER NOT NULL, `downloadState` INTEGER NOT NULL, `favoriteAt` INTEGER, `downloadedAt` INTEGER, `inLibrary` INTEGER NOT NULL, `canvasUrl` TEXT, `canvasThumbUrl` TEXT, PRIMARY KEY(`videoId`))",
                        "CREATE TABLE `local_playlist` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `title` TEXT NOT NULL, `thumbnail` TEXT, `inLibrary` INTEGER NOT NULL, `downloadedAt` INTEGER, `downloadState` INTEGER NOT NULL, `youtubePlaylistId` TEXT, `youtube_sync_state` INTEGER NOT NULL DEFAULT 0, `tracks` TEXT)",
                        "CREATE TABLE `pair_song_local_playlist` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `playlistId` INTEGER NOT NULL, `songId` TEXT NOT NULL, `position` INTEGER NOT NULL, `inPlaylist` INTEGER NOT NULL)",
                        "CREATE TABLE `playback_event` (`eventId` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `timestamp` INTEGER NOT NULL, `videoId` TEXT NOT NULL, `albumBrowseId` TEXT, `durationSecond` INTEGER NOT NULL, `listenedSecond` INTEGER NOT NULL)",
                        "CREATE TABLE `playlist` (`id` TEXT NOT NULL, `author` TEXT, `description` TEXT NOT NULL, `duration` TEXT NOT NULL, `durationSeconds` INTEGER NOT NULL, `privacy` TEXT NOT NULL, `thumbnails` TEXT NOT NULL, `title` TEXT NOT NULL, `trackCount` INTEGER NOT NULL, `tracks` TEXT, `year` TEXT, `liked` INTEGER NOT NULL, `inLibrary` INTEGER NOT NULL, `favoriteAt` INTEGER, `downloadedAt` INTEGER, `downloadState` INTEGER NOT NULL, PRIMARY KEY(`id`))",
                        "CREATE TABLE `artist` (`channelId` TEXT NOT NULL, `name` TEXT NOT NULL, `thumbnails` TEXT, `followed` INTEGER NOT NULL, `followedAt` INTEGER, `inLibrary` INTEGER NOT NULL, `nameLogoUrl` TEXT, `nameLogoColor` TEXT, PRIMARY KEY(`channelId`))",
                        "INSERT INTO song VALUES ('aaaaaaaaaaa','MPREb_album1','Album','[\"UCartist0000000000000001\",null]','[\"First\",\"Second\"]','3:00',180,1,0,'LIKE','https://img/a','Song','MUSIC_VIDEO_TYPE_ATV',NULL,NULL,1,7,0,1700000000000,NULL,1700000000000,NULL,NULL)",
                        "INSERT INTO local_playlist (title,inLibrary,downloadState) VALUES ('Local',0,0)",
                        "INSERT INTO pair_song_local_playlist (playlistId,songId,position,inPlaylist) VALUES (1,'aaaaaaaaaaa',0,1700000000000)",
                        "INSERT INTO playback_event (timestamp,videoId,durationSecond,listenedSecond) VALUES (1700000300000,'aaaaaaaaaaa',180,120)",
                        "INSERT INTO playlist VALUES ('VLPLsaved',NULL,'','',0,'PUBLIC','','Saved',1,'[\"aaaaaaaaaaa\"]',NULL,1,0,NULL,NULL,0)",
                        "INSERT INTO artist VALUES ('UCartist0000000000000001','First',NULL,1,1700000000000,0,NULL,NULL)",
                    ),
                )
            val archive = directory.resolve("simpmusic.backup")
            ZipOutputStream(archive.outputStream()).use { zip ->
                zip.putNextEntry(ZipEntry("settings.preferences_pb"))
                zip.write(byteArrayOf(1, 2, 3))
                zip.putNextEntry(ZipEntry("Music Database"))
                source.inputStream().use { it.copyTo(zip) }
                zip.putNextEntry(ZipEntry("exoplayer_internal.db"))
                source.inputStream().use { it.copyTo(zip) }
            }
            val staged = archive.inputStream().use { stageForeignDatabases(it, directory.resolve("staging").apply { mkdirs() }) }
            assertEquals(listOf("Music Database"), staged.map(File::getName))

            val library = read(staged.single())
            assertEquals(ForeignLibraryFamily.SIMPMUSIC, library.family)
            val song = library.songs.single()
            assertEquals(listOf(ForeignArtist("UCartist0000000000000001", "First"), ForeignArtist(null, "Second")), song.artists)
            assertEquals(0, song.totalPlayTimeMs)
            assertEquals(1700000000000, song.likedAt)
            assertEquals(
                listOf(
                    ForeignPlaylist("Local", null, listOf("aaaaaaaaaaa"), true, localCopy = true, sourceLocalId = "1"),
                    ForeignPlaylist("Saved", "PLsaved", listOf("aaaaaaaaaaa")),
                ),
                library.playlists,
            )
            assertEquals(listOf(ForeignPlay("aaaaaaaaaaa", 1700000300000, 120000)), library.plays)

            withDestination { database ->
                val summary = database.importForeignLibrary(library) {}
                assertEquals(1, summary.likes)
                assertEquals(2, summary.playlists)
                assertNotNull(database.dao().findPlaylistByName("Local"))
                assertNotNull(database.dao().getArtistById("UCartist0000000000000001")?.bookmarkedAt)
            }
        }

    @Test
    fun rawDatabasesAreStagedAndUnknownFilesAreRejected() {
        val source = sourceDatabase("raw.db", listOf("CREATE TABLE unrelated (id INTEGER)"))
        val staged = source.inputStream().use { stageForeignDatabases(it, directory.resolve("raw").apply { mkdirs() }) }
        assertNull(JdbcSQLiteDriver().open(staged.single().path).use { it.detectForeignLibraryFamily() })

        val zip = ByteArrayOutputStream()
        ZipOutputStream(zip).use {
            it.putNextEntry(ZipEntry("notes.txt"))
            it.write("hello".encodeToByteArray())
        }
        assertFailsWith<UnsupportedForeignLibraryException> {
            stageForeignDatabases(zip.toByteArray().inputStream(), directory.resolve("zip").apply { mkdirs() })
        }
    }

    @Test
    fun recoverOnlyReviewedArtistEditsFromTheSameV13Account() =
        runBlocking {
            // Reduced Android 13.7 Room export. Its DataStore contains dataSyncId=channel-a and innerTubeAuthUser=0.
            val source =
                sourceDatabase(
                    "v13.db",
                    listOf(
                        "PRAGMA user_version=38",
                        "CREATE TABLE room_master_table(id INTEGER PRIMARY KEY,identity_hash TEXT)",
                        "INSERT INTO room_master_table VALUES(42,'bcf76ed36a3cb785f239e5cfbd28440e')",
                        "CREATE TABLE song(id TEXT PRIMARY KEY, isLocal INTEGER, isUploaded INTEGER, isEpisode INTEGER)",
                        "CREATE TABLE artist(id TEXT PRIMARY KEY, name TEXT, channelId TEXT, isLocal INTEGER, isPodcastChannel INTEGER)",
                        "CREATE TABLE song_artist_map(songId TEXT,artistId TEXT,position INTEGER,PRIMARY KEY(songId,artistId))",
                        "INSERT INTO artist VALUES ('LAabcdefgh','First',NULL,1,0),('LAABCDEFGH','Guest',NULL,1,0)," +
                            "('UCchannel','Channel',NULL,0,0),('LAabcd1234','Unlinked',NULL,1,0)",
                        "INSERT INTO song VALUES ('aaaaaaaaaaa',0,0,0),('bbbbbbbbbbb',0,0,0),('ccccccccccc',0,0,0)," +
                            "('ddddddddddd',0,0,0),('eeeeeeeeeee',0,0,0),('fffffffffff',1,0,0),('ggggggggggg',0,0,0)," +
                            "('hhhhhhhhhhh',0,0,0),('iiiiiiiiiii',0,0,0),('jjjjjjjjjjj',0,0,0)",
                        "INSERT INTO song_artist_map VALUES ('aaaaaaaaaaa','LAABCDEFGH',1),('aaaaaaaaaaa','LAabcdefgh',0)," +
                            "('bbbbbbbbbbb','LAabcdefgh',0),('ccccccccccc','LAabcdefgh',0),('ddddddddddd','LAabcdefgh',0)," +
                            "('eeeeeeeeeee','LAabcdefgh',0),('eeeeeeeeeee','UCchannel',0),('fffffffffff','LAabcdefgh',0)," +
                            "('ggggggggggg','LAabcd1234',0),('hhhhhhhhhhh','LAabcdefgh',0),('iiiiiiiiiii','LAabcdefgh',0)," +
                            "('jjjjjjjjjjj','LAabcdefgh',0)",
                    ),
                )
            val staging = directory.resolve("staging")
            Settings.shared.dataSyncId = "channel-a"
            Settings.shared.innerTubeCookie = "SAPISID=fixture"
            withDestination { database ->
                suspend fun preview(): LegacyArtistRecovery {
                    val archive = ByteArrayOutputStream()
                    ZipOutputStream(archive).use { zip ->
                        zip.putNextEntry(ZipEntry("settings.preferences_pb"))
                        zip.write(Base64.decode("ChkKCmRhdGFTeW5jSWQSCyoJY2hhbm5lbC1hChgKEWlubmVyVHViZUF1dGhVc2VyEgMqATA="))
                        zip.putNextEntry(ZipEntry("song.db"))
                        source.inputStream().use { it.copyTo(zip) }
                    }
                    return database.previewLegacyArtistEdits(archive.toByteArray().inputStream(), staging, JdbcSQLiteDriver())
                }

                val dao = database.dao()
                val songs =
                    ('a'..'i').map {
                        SongEntity(
                            id = it.toString().repeat(11),
                            title = "Song $it",
                            customArtist = if (it == 'c') "My artist" else null,
                            customTitle = if (it == 'd') "My title" else null,
                            isLocal = it == 'i',
                        )
                    }
                dao.upsertSongEntities(songs)
                dao.upsert(ArtistEntity("UCchannel", "Channel"))
                dao.upsert(SongArtistMap("aaaaaaaaaaa", "UCchannel", 0))
                val original = assertNotNull(dao.getSongById("aaaaaaaaaaa"))
                val review = preview()
                assertEquals(listOf("aaaaaaaaaaa", "bbbbbbbbbbb", "hhhhhhhhhhh"), review.edits.map { it.songId })
                assertEquals("Channel", review.edits.first().currentArtists)
                assertEquals("First, Guest", review.edits.first().savedArtists)
                assertEquals(original, dao.getSongById("aaaaaaaaaaa"))
                assertEquals(0, review.applySelected(emptySet()))
                Settings.shared.dataSyncId = "channel-b"
                assertFailsWith<ArtistRecoveryAccountMismatch> { preview() }
                assertFailsWith<ArtistRecoveryAccountMismatch> { review.applySelected(setOf("aaaaaaaaaaa")) }
                Settings.shared.dataSyncId = "channel-a"
                Settings.shared.innerTubeAuthUser = "1"
                assertFailsWith<ArtistRecoveryAccountMismatch> { preview() }
                Settings.shared.innerTubeAuthUser = "0"
                Settings.shared.innerTubeCookie = ""
                assertFailsWith<ArtistRecoveryAccountMismatch> { review.applySelected(setOf("aaaaaaaaaaa")) }
                Settings.shared.innerTubeCookie = "SAPISID=fixture"
                val newer = songs[7].copy(customArtist = "New edit")
                dao.upsertSongEntity(newer)
                val selected = setOf("aaaaaaaaaaa", "hhhhhhhhhhh", "eeeeeeeeeee")
                assertEquals(1, review.applySelected(selected))
                assertEquals(0, review.applySelected(selected))
                val recovered = original.song.copy(customArtist = "First, Guest")
                assertEquals(original.copy(song = recovered), dao.getSongById("aaaaaaaaaaa"))
                assertEquals(
                    songs.toMutableList().apply {
                        set(0, recovered)
                        set(7, newer)
                    },
                    dao.getSongsByIds(songs.map { it.id }).sortedBy { it.id }.map { it.song },
                )
                assertNull(dao.getSongById("jjjjjjjjjjj"))
                JdbcSQLiteDriver().open(source.path).use { it.execSQL("UPDATE room_master_table SET identity_hash='foreign'") }
                assertFailsWith<IllegalArgumentException> { preview() }
                assertTrue(staging.listFiles().orEmpty().isEmpty())
            }
        }

    @Test
    fun metrolistBackupAddsOnlyWhatThisDeviceIsMissing() =
        runBlocking {
            val first = "aaaaaaaaaaa"
            val second = "bbbbbbbbbbb"
            val shared = Event(songId = first, timestamp = at(1), playTime = 60_000)
            val synced =
                Event(
                    songId = first,
                    timestamp = at(10),
                    playTime = 0,
                    playTimeKnown = false,
                    source = "YOUTUBE",
                    remoteFeedbackToken = "source-token",
                    remoteSynced = true,
                    remoteAccountKey = "account",
                )
            val source = directory.resolve("other-device.db")
            withDestination(source) { database ->
                val dao = database.dao()
                dao.upsert(SongEntity(id = first, title = "First", totalPlayTime = 100_000))
                dao.upsert(SongEntity(id = second, title = "Unliked later", liked = true, inLibrary = at(1)))
                dao.insert(shared)
                dao.insert(shared.copy(timestamp = at(2), playTime = 40_000, utcOffsetMinutes = 60))
                repeat(2) { dao.insert(synced.copy(remoteOrder = -it, remoteFeedbackToken = "source-token-$it")) }
                // Databases older than version 60 have neither a token nor an order for these.
                repeat(2) { dao.insert(synced.copy(timestamp = at(11), remoteFeedbackToken = null)) }
                dao.insert(PlaylistEntity(id = "LPshared01", name = "Renamed there", isLocal = true))
                dao.insert(PlaylistSongMap(playlistId = "LPshared01", songId = second))
                dao.insert(PlaylistEntity(id = "LPsource01", name = "Only there", isLocal = true))
                dao.insert(PlaylistSongMap(playlistId = "LPsource01", songId = first))
                dao.insert(PlaylistEntity(name = "Opened once", browseId = "PLopened", bookmarkedAt = null))
            }
            val edited = SongItem("ccccccccccc", "Edited title", null, emptyList(), null, canonicalTitle = "Settings like")
            val likes = Json.encodeToString(listOf(edited))
            val settings =
                PortableSettings(
                    entries =
                        listOf(
                            PortableSetting(LIKED_SONGS_SETTING_KEY, SettingType.STRING, likes),
                            PortableSetting(DatabaseLikesRecoveryVersionKey, SettingType.INT, "4"),
                        ),
                )

            fun backup(databaseVersion: Int): ByteArray {
                val archive = ByteArrayOutputStream()
                ZipOutputStream(archive).use { zip ->
                    val manifest = BackupManifest(platform = BackupPlatform.ANDROID, databaseVersion = databaseVersion)
                    zip.putNextEntry(ZipEntry(BACKUP_MANIFEST_ENTRY))
                    zip.write(Json.encodeToString(manifest).encodeToByteArray())
                    zip.putNextEntry(ZipEntry(BACKUP_SETTINGS_ENTRY))
                    zip.write(Json.encodeToString(settings).encodeToByteArray())
                    zip.putNextEntry(ZipEntry(BACKUP_DATABASE_ENTRY))
                    zip.write(source.readBytes())
                }
                return archive.toByteArray()
            }

            withDestination { database ->
                val dao = database.dao()

                suspend fun merge(databaseVersion: Int = DATABASE_VERSION) =
                    database.importForeignBackup(backup(databaseVersion).inputStream(), directory.resolve("staging"), JdbcSQLiteDriver())

                dao.upsert(SongEntity(id = first, title = "First", totalPlayTime = 90_000))
                dao.insert(shared)
                dao.insert(shared.copy(timestamp = at(3), playTime = 30_000))
                // The same YouTube play, synced here under another token.
                dao.insert(synced.copy(remoteFeedbackToken = "local-token"))
                dao.insert(PlaylistEntity(id = "LPshared01", name = "Named here", isLocal = true))

                assertFailsWith<BackupValidationException> { merge(DATABASE_VERSION + 1) }
                assertEquals(3, dao.eventCount().first())

                val summary = merge()
                assertEquals(1, summary.likes)
                assertEquals(4, summary.plays)
                val liked = assertNotNull(dao.getSongById("ccccccccccc")).song
                assertTrue(liked.liked)
                assertEquals("Settings like", liked.title)
                assertFalse(assertNotNull(dao.getSongById(second)).song.liked)
                assertEquals(130_000, assertNotNull(dao.getSongById(first)).song.totalPlayTime)
                val events = dao.events().first().map { it.event }
                assertEquals(listOf(at(1), at(2), at(3)), events.filter { it.source == "LOCAL" }.map { it.timestamp }.sorted())
                assertEquals(60, events.single { it.timestamp == at(2) }.utcOffsetMinutes)
                assertEquals(List(4) { "account" }, events.filter { it.source == "YOUTUBE" }.map { it.remoteAccountKey })
                assertEquals(
                    mapOf("LPshared01" to "Named here", "LPsource01" to "Only there"),
                    dao.allPlaylists().first().associate { it.id to it.name },
                )
                assertEquals(listOf(second), playlistSongIds(database, "LPshared01"))

                assertEquals(0, merge().plays)
                assertEquals(130_000, assertNotNull(dao.getSongById(first)).song.totalPlayTime)
                assertEquals(2, dao.allPlaylists().first().size)
            }
        }

    @Test
    fun durationTextParsing() {
        assertEquals(59, parseDurationText("0:59"))
        assertEquals(3723, parseDurationText("1:02:03"))
        assertNull(parseDurationText("live"))
        assertNull(parseDurationText("-1:00"))
    }

    private fun sourceDatabase(
        name: String,
        statements: List<String>,
    ): File {
        val file = directory.resolve(name)
        JdbcSQLiteDriver().open(file.absolutePath).use { connection -> statements.forEach(connection::execSQL) }
        return file
    }

    private fun read(file: File): ForeignLibrary = JdbcSQLiteDriver().open(file.absolutePath).use { it.readForeignLibrary() }

    private fun at(day: Int) = LocalDateTime(2025, 1, day, 12, 0)

    private suspend fun withDestination(
        file: File = directory.resolve("metrolist.db"),
        block: suspend (MusicDatabase) -> Unit,
    ) {
        val database = getDatabaseBuilder(file).build()
        try {
            block(database)
        } finally {
            database.close()
        }
    }

    private suspend fun playlistSongIds(
        database: MusicDatabase,
        playlistId: String,
    ): List<String> =
        database
            .dao()
            .playlistSongs(playlistId)
            .first()
            .map { it.song.id }

    private companion object {
        val INNERTUNE_DDL =
            listOf(
                "CREATE TABLE `song` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `duration` INTEGER NOT NULL, `thumbnailUrl` TEXT, `albumId` TEXT, `albumName` TEXT, `liked` INTEGER NOT NULL, `totalPlayTime` INTEGER NOT NULL, `inLibrary` INTEGER, PRIMARY KEY(`id`))",
                "CREATE TABLE `artist` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `thumbnailUrl` TEXT, `lastUpdateTime` INTEGER NOT NULL, `bookmarkedAt` INTEGER, PRIMARY KEY(`id`))",
                "CREATE TABLE `album` (`id` TEXT NOT NULL, `title` TEXT NOT NULL, `year` INTEGER, `thumbnailUrl` TEXT, `themeColor` INTEGER, `songCount` INTEGER NOT NULL, `duration` INTEGER NOT NULL, `lastUpdateTime` INTEGER NOT NULL, `bookmarkedAt` INTEGER, PRIMARY KEY(`id`))",
                "CREATE TABLE `playlist` (`id` TEXT NOT NULL, `name` TEXT NOT NULL, `browseId` TEXT, PRIMARY KEY(`id`))",
                "CREATE TABLE `song_artist_map` (`songId` TEXT NOT NULL, `artistId` TEXT NOT NULL, `position` INTEGER NOT NULL, PRIMARY KEY(`songId`, `artistId`), FOREIGN KEY(`songId`) REFERENCES `song`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`artistId`) REFERENCES `artist`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                "CREATE TABLE `playlist_song_map` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `playlistId` TEXT NOT NULL, `songId` TEXT NOT NULL, `position` INTEGER NOT NULL, FOREIGN KEY(`playlistId`) REFERENCES `playlist`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE , FOREIGN KEY(`songId`) REFERENCES `song`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
                "CREATE TABLE `event` (`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, `songId` TEXT NOT NULL, `timestamp` INTEGER NOT NULL, `playTime` INTEGER NOT NULL, FOREIGN KEY(`songId`) REFERENCES `song`(`id`) ON UPDATE NO ACTION ON DELETE CASCADE )",
            )
    }

    @Test
    fun repeatedPlaylistOccurrencesSurviveFirstImportAndReimport() =
        runBlocking {
            val ids = listOf("aaaaaaaaaaa", "bbbbbbbbbbb", "aaaaaaaaaaa")
            val library =
                ForeignLibrary(
                    family = ForeignLibraryFamily.INNERTUNE,
                    songs = ids.distinct().map { ForeignSong(it, it) },
                    playlists = listOf(ForeignPlaylist("Repeats", null, ids)),
                    plays = emptyList(),
                    artists = emptyList(),
                    albums = emptyList(),
                )
            withDestination { database ->
                repeat(2) {
                    database.importForeignLibrary(library) {}
                    val playlist = assertNotNull(database.dao().findPlaylistByName("Repeats"))
                    assertEquals(ids, playlistSongIds(database, playlist.id))
                }
            }
        }
}
