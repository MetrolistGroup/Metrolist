package com.metrolist.shared.db

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL
import com.metrolist.innertubex.InnerTube
import com.metrolist.shared.api.ContinuationBranch
import com.metrolist.shared.api.PlaylistPage
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.AlbumPage
import com.metrolist.shared.model.AlbumTiny
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.SongItem
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import kotlin.io.path.createTempDirectory
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class DesktopDatabaseMigrationTest {
    @Test
    fun version73HistoryMigrationPreservesLocalListenWithUnknownOrigin() =
        runBlocking<Unit> {
            val directory = createTempDirectory("history-sync-migration").toFile()
            val file = File(directory, "library.db")
            try {
                createHistoricalLibrary(file.path, 73, JdbcSQLiteDriver())
                val migrated = getDesktopDatabaseBuilder(file).build()
                val syncId = try {
                    val record = migrated.exportHistorySyncBatch().records.single()
                    assertEquals("UNKNOWN", record.origin)
                    assertEquals("song", record.song?.id)
                    assertEquals(30_000L, record.playTimeMs)
                    record.syncId
                } finally {
                    migrated.close()
                }
                val reopened = getDesktopDatabaseBuilder(file).build()
                try {
                    assertEquals(syncId, reopened.exportHistorySyncBatch().records.single().syncId)
                } finally {
                    reopened.close()
                }
            } finally {
                directory.deleteRecursively()
            }
        }

    @Test
    fun historySyncKeepsOriginAndDeletionAcrossRetries() =
        runBlocking<Unit> {
            val directory = createTempDirectory("history-sync").toFile()
            val left = getDesktopDatabaseBuilder(File(directory, "left.db")).build()
            val right = getDesktopDatabaseBuilder(File(directory, "right.db")).build()
            try {
                val song = SongItem("history-sync-song", "Shared listen", null, emptyList(), null)
                val leftId = requireNotNull(left.recordHistoryPlay(song, 1_700_000_000_000L, playTimeMs = 60_000, origin = "ANDROID"))
                right.recordHistoryPlay(song, 1_700_000_200_000L, playTimeMs = 90_000, origin = "DESKTOP")
                val leftBatch = left.exportHistorySyncBatch()
                val rightBatch = right.exportHistorySyncBatch()
                right.mergeHistorySyncBatch(leftBatch)
                left.mergeHistorySyncBatch(rightBatch)
                assertEquals(2, right.exportHistorySyncBatch().records.size)
                assertEquals(
                    setOf("ANDROID", "DESKTOP"),
                    right
                        .exportHistorySyncBatch()
                        .records
                        .map { it.origin }
                        .toSet(),
                )
                right.mergeHistorySyncBatch(leftBatch)
                assertEquals(2, right.exportHistorySyncBatch().records.size)
                left.deleteHistoryEntries(setOf(leftId))
                right.mergeHistorySyncBatch(left.exportHistorySyncBatch())
                assertEquals(1, right.history().size)
                assertEquals(2, right.exportHistorySyncBatch().records.size)
                assertTrue(right.exportHistorySyncBatch().records.any { it.origin == "ANDROID" && it.deleted })
            } finally {
                left.close()
                right.close()
                directory.deleteRecursively()
            }
        }

    @Test
    fun version71PreservesAlbumSnapshotsAndMixedCollectionsAcrossReopen() =
        runBlocking<Unit> {
            val directory = createTempDirectory("mixed-personal-library-migration").toFile()
            val file = File(directory, "library.db")
            val album = AlbumItem("shared-id", "Saved album", "album-cover", emptyList())
            val playlist = PlaylistItem(album.id, "Saved playlist", "playlist-cover", author = "Owner")
            val browsePlaylist = playlist.copy(id = "VL${playlist.id}")
            try {
                createHistoricalLibrary(file.path, 71, JdbcSQLiteDriver())
                JdbcSQLiteDriver().open(file.path).use { connection ->
                    connection.execSQL("INSERT INTO personal_album_playlist (id, name) VALUES (1, 'Collection')")
                    connection.prepare("INSERT INTO personal_album_playlist_entry VALUES (1, ?, 17, ?)").use {
                        it.bindText(1, album.id)
                        it.bindText(2, Json.encodeToString(album))
                        it.step()
                    }
                }
                val migrated = getDesktopDatabaseBuilder(file).build()
                try {
                    assertEquals(listOf(album), migrated.observeAlbumPlaylistItems(1).first())
                    assertTrue(migrated.addItemToAlbumPlaylist(1, playlist))
                    assertFalse(migrated.addItemToAlbumPlaylist(1, playlist))
                    assertFalse(migrated.addItemToAlbumPlaylist(1, browsePlaylist))
                    migrated.moveItemInAlbumPlaylist(1, browsePlaylist, -1)
                    assertEquals(listOf(playlist, album), migrated.observeAlbumPlaylistItems(1).first())
                } finally {
                    migrated.close()
                }
                val reopened = getDesktopDatabaseBuilder(file).build()
                try {
                    assertEquals(listOf(playlist, album), reopened.observeAlbumPlaylistItems(1).first())
                    val preview = reopened.observeAlbumPlaylistPreviews().first().single()
                    assertEquals(2, preview.albumCount)
                    assertEquals(listOf("playlist-cover", "album-cover"), preview.artworkThumbnails)
                    reopened.removeItemFromAlbumPlaylist(1, browsePlaylist)
                    assertEquals(listOf(album), reopened.observeAlbumPlaylistItems(1).first())
                    reopened.deleteAlbumPlaylist(1)
                    assertEquals(emptyList(), reopened.observeAlbumPlaylistItems(1).first())
                } finally {
                    reopened.close()
                }
            } finally {
                directory.deleteRecursively()
            }
        }

    @Test
    fun version70PreservesPersonalCollectionsAcrossReopen() =
        runBlocking<Unit> {
            val directory = createTempDirectory("personal-library-migration").toFile()
            val file = File(directory, "library.db")
            val first = AlbumItem("album-one", "First album", null, emptyList())
            val second = AlbumItem("album-two", "Second album", null, emptyList())
            val song = SongItem(first.id, "Same identifier, different media", null, emptyList(), null)
            try {
                createHistoricalLibrary(file.absolutePath, 70, JdbcSQLiteDriver())
                JdbcSQLiteDriver().open(file.absolutePath).use { connection ->
                    connection.prepare("INSERT INTO personal_media_rating VALUES ('album', ?, 5, 0, ?)").use {
                        it.bindText(1, first.id)
                        it.bindText(2, Json.encodeToString(first))
                        it.step()
                    }
                }
                val migrated = getDesktopDatabaseBuilder(file).build()
                val playlistId =
                    try {
                        val id = migrated.createAlbumPlaylist("My albums")
                        migrated.addAlbumToPlaylist(id, first)
                        migrated.addAlbumToPlaylist(id, second)
                        assertFalse(migrated.addAlbumToPlaylist(id, second))
                        migrated.moveAlbumInPlaylist(id, second.id, -1)
                        assertEquals(10, migrated.observeMediaRating(first).first())
                        migrated.setMediaRating(song, 10)
                        migrated.setMediaRating(song, 7)
                        id
                    } finally {
                        migrated.close()
                    }
                val reopened = getDesktopDatabaseBuilder(file).build()
                try {
                    assertEquals(
                        "Keep my music",
                        reopened
                            .dao()
                            .song("song")
                            .first()
                            ?.song
                            ?.title,
                    )
                    assertEquals(
                        "My albums",
                        reopened
                            .observeAlbumPlaylists()
                            .first()
                            .single()
                            .name,
                    )
                    assertEquals(listOf(second, first), reopened.observeAlbumsInPlaylist(playlistId).first())
                    assertEquals(listOf(RatedMedia(first, 10)), reopened.observeRatedAlbums().first())
                    assertEquals(emptyList(), reopened.observeRatedSongs(10).first())
                    assertEquals(listOf(RatedMedia(song, 7)), reopened.observeRatedSongs(7).first())
                    reopened.setMediaRating(song, null)
                    assertEquals(emptyList(), reopened.observeRatedSongs().first())
                    assertEquals(10, reopened.observeMediaRating(first).first())
                } finally {
                    reopened.close()
                }
            } finally {
                directory.deleteRecursively()
            }
        }

    @Test
    fun reportedSchemasUpgradeThroughRoomWithoutLosingLibraryData() =
        runBlocking<Unit> {
            val directory = createTempDirectory("database-migration").toFile()
            try {
                (DATABASE_VERSION downTo 36).forEach { version ->
                    val file = File(directory, "library-$version.db")
                    createHistoricalLibrary(file.absolutePath, version, JdbcSQLiteDriver())
                    val database = getDesktopDatabaseBuilder(file).build()
                    try {
                        assertEquals(
                            "Keep my music",
                            database
                                .dao()
                                .song("song")
                                .first()
                                ?.song
                                ?.title,
                        )
                        assertEquals(
                            listOf("song"),
                            database
                                .dao()
                                .playlistSongs("playlist")
                                .first()
                                .map { it.song.id },
                        )
                        assertFalse(
                            database
                                .dao()
                                .song("song")
                                .first()!!
                                .song.isUnavailable,
                        )
                        assertEquals(1, database.dao().eventCount().first())
                        assertTrue(database.pendingScrobbleDao().all().isEmpty())
                        assertEquals(listOf(historicalSpeedDialItem(version)), database.speedDialDao().getAllOnce())
                        val cached = requireNotNull(database.dao().cachedLyrics("song"))
                        assertEquals("[00:01]Saved source", cached.lyrics)
                        assertEquals("SimpMusic", cached.provider)
                        assertEquals(425, cached.offsetMs)
                        assertEquals("Saved translation", cached.translatedLyrics)
                        assertFalse(cached.isUserSelected)
                        assertEquals(version < 66, cached.isLegacyProtected)
                        assertNull(cached.missLookupKey)
                        assertNull(cached.missExpiresAt)
                        assertTrue(requireNotNull(database.dao().cachedLyrics("local")).let { it.isUserSelected || it.userLyrics != null })
                    } finally {
                        database.close()
                    }
                    JdbcSQLiteDriver().open(file.absolutePath).use { connection ->
                        connection.prepare("PRAGMA user_version").use {
                            assertTrue(it.step())
                            assertEquals(DATABASE_VERSION.toLong(), it.getLong(0))
                        }
                        connection.prepare("PRAGMA foreign_key_check").use { assertFalse(it.step()) }
                    }
                }
            } finally {
                directory.deleteRecursively()
            }
        }

    @Test
    fun version38PreservesExistingSpeedDialMetadataColumns() =
        runBlocking<Unit> {
            val directory = createTempDirectory("speed-dial-migration").toFile()
            val columns = listOf("subtitleIds", "albumId", "albumName")
            val values = listOf("artist", "album", "Saved album")
            try {
                for (shape in 0..7) {
                    val file = File(directory, "library-$shape.db")
                    createHistoricalLibrary(file.absolutePath, 38, JdbcSQLiteDriver())
                    JdbcSQLiteDriver().open(file.path).use { connection ->
                        columns.forEachIndexed { index, column ->
                            if (shape and (1 shl index) != 0) {
                                connection.execSQL("ALTER TABLE speed_dial ADD COLUMN `$column` TEXT")
                                connection.execSQL("UPDATE speed_dial SET `$column` = '${values[index]}'")
                            }
                        }
                    }
                    val database = getDesktopDatabaseBuilder(file).build()
                    try {
                        val expected =
                            historicalSpeedDialItem(38).copy(
                                subtitleIds = values[0].takeIf { shape and 1 != 0 },
                                albumId = values[1].takeIf { shape and 2 != 0 },
                                albumName = values[2].takeIf { shape and 4 != 0 },
                            )
                        assertEquals(listOf(expected), database.speedDialDao().getAllOnce(), "shape $shape")
                    } finally {
                        database.close()
                    }
                }
            } finally {
                directory.deleteRecursively()
            }
        }

    @Test
    fun version38MergesLegacySpeedDialTableIntoExistingOne() =
        runBlocking<Unit> {
            val directory = createTempDirectory("speed-dial-merge").toFile()
            try {
                val file = File(directory, "library.db")
                createHistoricalLibrary(file.absolutePath, 38, JdbcSQLiteDriver())
                JdbcSQLiteDriver().open(file.path).use { connection ->
                    connection.execSQL("CREATE TABLE speed_dial_item AS SELECT * FROM speed_dial")
                    connection.execSQL("UPDATE speed_dial_item SET title = 'Stale copy'")
                    connection.execSQL(
                        "INSERT INTO speed_dial_item SELECT 'legacy', secondaryId, title, subtitle, thumbnailUrl, type, " +
                            "explicit, 5, createDate FROM speed_dial",
                    )
                }
                val database = getDesktopDatabaseBuilder(file).build()
                try {
                    val current = historicalSpeedDialItem(38)
                    assertEquals(listOf(current, current.copy(id = "legacy", index = 5)), database.speedDialDao().getAllOnce())
                } finally {
                    database.close()
                }
            } finally {
                directory.deleteRecursively()
            }
        }

    @Test
    fun booleanDefaultsMigrationPreservesRelationsAndNormalizesLegacyTextDefaults() =
        runBlocking<Unit> {
            val directory = createTempDirectory("database-boolean-defaults").toFile()
            val file = File(directory, "library.db")
            try {
                createHistoricalLibrary(file.absolutePath, 58, JdbcSQLiteDriver())
                val tables =
                    listOf(
                        "song_artist_map",
                        "song_album_map",
                        "album_artist_map",
                        "playlist_song_map",
                        "import_track_match",
                        "related_song_map",
                        "history_snapshot",
                        "history_provenance",
                    )
                val before =
                    JdbcSQLiteDriver().open(file.absolutePath).use { connection ->
                        connection.execSQL("PRAGMA foreign_keys = ON")
                        connection.execSQL("INSERT INTO artist (id, name, lastUpdateTime) VALUES ('artist', 'Artist', 0)")
                        connection.execSQL(
                            "INSERT INTO album (id, title, songCount, duration, lastUpdateTime) VALUES ('album', 'Album', 1, 240, 0)",
                        )
                        connection.execSQL("INSERT INTO song_artist_map VALUES ('song', 'artist', 0)")
                        connection.execSQL("INSERT INTO song_album_map VALUES ('song', 'album', 0)")
                        connection.execSQL("INSERT INTO album_artist_map VALUES ('album', 'artist', 0)")
                        connection.execSQL("INSERT INTO import_track_match VALUES ('playlist', 'provider', 'key', 'song')")
                        connection.execSQL("INSERT INTO related_song_map (songId, relatedSongId) VALUES ('song', 'song')")
                        connection.execSQL(
                            "INSERT INTO history_snapshot (eventId, title, artists) VALUES (1, 'Saved title', 'Saved artist')",
                        )
                        connection.execSQL(
                            "INSERT INTO history_provenance (source, legacyId, songId, playedAt, eventId) VALUES ('legacy', 7, 'song', 1000, 1)",
                        )
                        // SQLite before 3.23 stored bare boolean defaults as text.
                        connection.execSQL("UPDATE song SET explicit = 'false', romanizeLyrics = 'true', isDownloaded = 1")
                        connection.execSQL("UPDATE lyrics SET translationNotNeeded = 'false'")
                        connection.execSQL("UPDATE sqlite_sequence SET seq = 100 WHERE name = 'event'")
                        tables.associateWith { rows(connection, it) }
                    }
                val database = getDesktopDatabaseBuilder(file).build()
                try {
                    val song = requireNotNull(database.dao().song("song").first()).song
                    assertFalse(song.explicit)
                    assertTrue(song.romanizeLyrics)
                    assertTrue(song.isDownloaded)
                    assertTrue(requireNotNull(database.dao().cachedLyrics("local")).let { it.isUserSelected || it.userLyrics != null })
                } finally {
                    database.close()
                }
                JdbcSQLiteDriver().open(file.absolutePath).use { connection ->
                    assertEquals(before, tables.associateWith { rows(connection, it) })
                    connection.prepare("PRAGMA foreign_key_check").use { assertFalse(it.step()) }
                    listOf("song", "artist", "album", "playlist", "lyrics", "event").forEach { table ->
                        connection.prepare("PRAGMA table_info(`$table`)").use { statement ->
                            while (statement.step()) {
                                if (!statement.isNull(4)) {
                                    assertFalse(statement.getText(4) in setOf("true", "false"), "$table.${statement.getText(1)}")
                                }
                            }
                        }
                    }
                    connection.execSQL("INSERT INTO song (id, title, duration, liked, totalPlayTime) VALUES ('new', 'New', 1, 0, 0)")
                    connection
                        .prepare(
                            "SELECT explicit, romanizeLyrics, typeof(explicit), typeof(romanizeLyrics) FROM song WHERE id = 'new'",
                        ).use {
                            assertTrue(it.step())
                            assertEquals(0L, it.getLong(0))
                            assertEquals(1L, it.getLong(1))
                            assertEquals("integer", it.getText(2))
                            assertEquals("integer", it.getText(3))
                        }
                    connection.execSQL("INSERT INTO event (songId, timestamp, playTime) VALUES ('song', 2000, 1)")
                    connection.prepare("SELECT MAX(id) FROM event").use {
                        assertTrue(it.step())
                        assertEquals(101L, it.getLong(0))
                    }
                }
            } finally {
                directory.deleteRecursively()
            }
        }

    private fun rows(
        connection: SQLiteConnection,
        table: String,
    ): List<List<String?>> {
        val columns = if (table == "playlist_song_map") "id, playlistId, songId, position, setVideoId" else "*"
        return connection.prepare("SELECT $columns FROM `$table` ORDER BY rowid").use { statement ->
            buildList {
                while (statement.step()) {
                    add(List(statement.getColumnCount()) { if (statement.isNull(it)) null else statement.getText(it) })
                }
            }
        }
    }

    @Test
    fun downloadedAlbumOpensLocallyOnceHeaderMetadataIsCached() =
        runBlocking<Unit> {
            val directory = createTempDirectory("album-header-migration").toFile()
            val file = File(directory, "library.db")
            try {
                createHistoricalLibrary(file.absolutePath, 67, JdbcSQLiteDriver())
                JdbcSQLiteDriver().open(file.absolutePath).use { connection ->
                    connection.execSQL(
                        "INSERT INTO album (id, playlistId, title, songCount, duration, lastUpdateTime) " +
                            "VALUES ('MPREb_test', 'OLAK5uy_test', 'Saved Album', 1, 240, 1000)",
                    )
                    connection.execSQL(
                        "UPDATE song SET albumId = 'MPREb_test', albumName = 'Saved Album', isDownloaded = 1 WHERE id = 'song'",
                    )
                    connection.execSQL("INSERT INTO song_album_map (songId, albumId, `index`) VALUES ('song', 'MPREb_test', 0)")
                }
                val database = getDesktopDatabaseBuilder(file).build()
                try {
                    assertNull(database.loadOfflineAlbum("MPREb_test", requireComplete = true))
                    assertNull(database.loadCachedAlbum("MPREb_test"))
                    assertEquals(listOf("song"), database.loadOfflineAlbum("MPREb_test")?.songs?.map(SongItem::id))

                    val artists = listOf(ArtistTiny("artist", "Artist"))
                    val album = AlbumItem("MPREb_test", "Saved Album", null, artists, playlistId = "OLAK5uy_test", songCount = 1)
                    val song = SongItem("song", "Keep my music", null, artists, AlbumTiny(album.id, album.title), 240L)
                    val deluxe = AlbumItem("MPREb_deluxe", "Saved Album (Deluxe)", null, artists)
                    database.storeAlbumPage(
                        AlbumPage(album, listOf(song), otherVersions = listOf(deluxe), description = "Liner notes"),
                        hasHeaderMetadata = true,
                    )
                    // Continuation saves have no header and must keep the stored one.
                    database.storeAlbumPage(AlbumPage(album, listOf(song)))

                    val local = requireNotNull(database.loadOfflineAlbum("MPREb_test", requireComplete = true))
                    assertEquals("Liner notes", local.description)
                    assertEquals(listOf(deluxe), local.otherVersions)
                    assertNull(database.loadOfflineAlbum("MPREb_test", availableSongIds = emptySet(), requireComplete = true))
                    database.dao().update(
                        database
                            .dao()
                            .getSongById("song")!!
                            .song
                            .copy(isDownloaded = false, isCached = false),
                    )
                    assertEquals(emptyList(), database.loadOfflineAlbum("MPREb_test")?.songs.orEmpty())
                    val cached = requireNotNull(database.loadCachedAlbum("MPREb_test"))
                    assertEquals(listOf("song"), cached.songs.map(SongItem::id))
                    assertEquals("Liner notes", cached.description)
                    assertEquals(listOf(deluxe), cached.otherVersions)

                    // A first page whose merged rows match the new total is still unfinished.
                    val grown = album.copy(songCount = 2)
                    val next = song.copy(id = "next")
                    val partial =
                        PlaylistPage(
                            sections = mapOf("songs" to listOf(next)),
                            pending = listOf(ContinuationBranch("more", "songs")),
                            seen = emptySet(),
                            session = InnerTube.SessionSnapshot(),
                            album = grown,
                        )
                    database.storeAlbumPage(AlbumPage(grown, partial.songs, playlistPage = partial), hasHeaderMetadata = true)
                    assertNull(database.loadOfflineAlbum("MPREb_test", setOf(song.id, next.id), requireComplete = true))
                    assertNull(database.loadCachedAlbum("MPREb_test"))
                } finally {
                    database.close()
                }
            } finally {
                directory.deleteRecursively()
            }
        }

    @Test
    fun unknownMigrationPathIsRejectedWithoutDeletingLibraryData() =
        runBlocking<Unit> {
            val directory = createTempDirectory("database-unknown-version").toFile()
            val file = File(directory, "library.db")
            try {
                createHistoricalLibrary(file.absolutePath, 47, JdbcSQLiteDriver())
                JdbcSQLiteDriver().open(file.absolutePath).use { it.execSQL("PRAGMA user_version = 35") }
                val database = getDesktopDatabaseBuilder(file).build()
                try {
                    val error = assertFailsWith<IllegalStateException> { database.dao().historyRows() }
                    assertTrue(error.message.orEmpty().contains("A migration from 35 to $DATABASE_VERSION was required but not found"))
                } finally {
                    database.close()
                }
                JdbcSQLiteDriver().open(file.absolutePath).use { connection ->
                    connection.prepare("PRAGMA user_version").use {
                        assertTrue(it.step())
                        assertEquals(35L, it.getLong(0))
                    }
                    connection.prepare("SELECT title FROM song WHERE id = 'song'").use {
                        assertTrue(it.step())
                        assertEquals("Keep my music", it.getText(0))
                    }
                    connection.prepare("SELECT songId FROM playlist_song_map WHERE playlistId = 'playlist'").use {
                        assertTrue(it.step())
                        assertEquals("song", it.getText(0))
                    }
                    connection.prepare("SELECT playTime FROM event WHERE id = 1").use {
                        assertTrue(it.step())
                        assertEquals(30_000L, it.getLong(0))
                    }
                }
            } finally {
                directory.deleteRecursively()
            }
        }

    @Test
    fun version72MigrationSeedsStableSyncIdentities() =
        runBlocking<Unit> {
            val directory = createTempDirectory("personal-library-sync-migration").toFile()
            val file = File(directory, "library.db")
            val album = AlbumItem("album-sync", "Sync album", null, emptyList())
            val song = SongItem("song-sync", "Sync song", null, emptyList(), null, 240L)
            try {
                createHistoricalLibrary(file.absolutePath, 72, JdbcSQLiteDriver())
                JdbcSQLiteDriver().open(file.absolutePath).use { connection ->
                    connection.execSQL("INSERT INTO personal_album_playlist (id, name) VALUES (7, 'Keep collection')")
                    connection.prepare("INSERT INTO personal_album_playlist_entry VALUES (7, 'album', ?, 0, ?)").use {
                        it.bindText(1, album.id)
                        it.bindText(2, Json.encodeToString(album))
                        it.step()
                    }
                    connection.prepare("INSERT INTO personal_media_rating VALUES ('song', ?, 8, 100, ?)").use {
                        it.bindText(1, song.id)
                        it.bindText(2, Json.encodeToString(song))
                        it.step()
                    }
                }
                val first =
                    getDesktopDatabaseBuilder(file).build().let { database ->
                        try {
                            database.exportPersonalLibrarySync()
                        } finally {
                            database.close()
                        }
                    }
                val collection = first.records.single { it.kind == "collection" }
                assertTrue(collection.collectionId.isNotBlank())
                assertEquals("Keep collection", Json.decodeFromString<String>(collection.payloadJson))
                assertTrue(first.records.any { it.kind == "member" && it.mediaId == album.id })
                assertTrue(first.records.any { it.kind == "order" && it.collectionId == collection.collectionId })
                assertTrue(first.records.any { it.kind == "rating" && it.mediaId == song.id && it.updatedAt == 100L })

                val reopened = getDesktopDatabaseBuilder(file).build()
                try {
                    assertEquals(first, reopened.exportPersonalLibrarySync())
                } finally {
                    reopened.close()
                }
            } finally {
                directory.deleteRecursively()
            }
        }

    @Test
    fun personalLibrarySyncKeepsSameNameCollectionsSeparateAndIsIdempotent() =
        runBlocking<Unit> {
            val directory = createTempDirectory("personal-library-sync-merge").toFile()
            val albumA = AlbumItem("album-a", "Album A", null, emptyList())
            val albumB = AlbumItem("album-b", "Album B", null, emptyList())
            val song = SongItem("song-shared", "Shared song", null, emptyList(), null, 240L)
            val databaseA = getDesktopDatabaseBuilder(File(directory, "a.db")).build()
            val databaseB = getDesktopDatabaseBuilder(File(directory, "b.db")).build()
            try {
                val playlistA = databaseA.createAlbumPlaylist("Same name")
                databaseA.addItemToAlbumPlaylist(playlistA, albumA)
                databaseA.setMediaRating(song, 8)
                val playlistB = databaseB.createAlbumPlaylist("Same name")
                databaseB.addItemToAlbumPlaylist(playlistB, albumB)

                val fromA = databaseA.exportPersonalLibrarySync()
                val fromB = databaseB.exportPersonalLibrarySync()
                databaseA.mergePersonalLibrarySync(fromB)
                databaseB.mergePersonalLibrarySync(fromA)

                for (database in listOf(databaseA, databaseB)) {
                    val collections = database.observeAlbumPlaylists().first()
                    assertEquals(2, collections.size)
                    assertEquals(
                        setOf(albumA.id, albumB.id),
                        collections.flatMap { database.observeAlbumPlaylistItems(it.id).first() }.map { it.id }.toSet(),
                    )
                }
                assertEquals(8, databaseB.observeMediaRating(song).first())

                val mergedA = databaseA.exportPersonalLibrarySync()
                val mergedB = databaseB.exportPersonalLibrarySync()
                databaseA.mergePersonalLibrarySync(mergedA)
                databaseB.mergePersonalLibrarySync(mergedB)
                assertEquals(mergedA, databaseA.exportPersonalLibrarySync())
                assertEquals(mergedB, databaseB.exportPersonalLibrarySync())
                assertEquals(2, databaseA.observeAlbumPlaylists().first().size)
            } finally {
                databaseA.close()
                databaseB.close()
                directory.deleteRecursively()
            }
        }

    @Test
    fun personalLibrarySyncUsesNewestRatingAndKeepsDeletions() =
        runBlocking<Unit> {
            val directory = createTempDirectory("personal-library-sync-delete").toFile()
            val album = AlbumItem("album-delete", "Album", null, emptyList())
            val song = SongItem("song-delete", "Song", null, emptyList(), null, 240L)
            val databaseA = getDesktopDatabaseBuilder(File(directory, "a.db")).build()
            val databaseB = getDesktopDatabaseBuilder(File(directory, "b.db")).build()
            try {
                val playlist = databaseA.createAlbumPlaylist("Shared")
                databaseA.addItemToAlbumPlaylist(playlist, album)
                databaseA.setMediaRating(song, 8)
                databaseB.mergePersonalLibrarySync(databaseA.exportPersonalLibrarySync())
                assertEquals(8, databaseB.observeMediaRating(song).first())

                databaseB.setMediaRating(song, 4)
                databaseA.mergePersonalLibrarySync(databaseB.exportPersonalLibrarySync())
                assertEquals(4, databaseA.observeMediaRating(song).first())

                databaseA.deleteAlbumPlaylist(
                    databaseA
                        .observeAlbumPlaylists()
                        .first()
                        .single()
                        .id,
                )
                databaseB.mergePersonalLibrarySync(databaseA.exportPersonalLibrarySync())
                assertEquals(emptyList(), databaseB.observeAlbumPlaylists().first())
                databaseA.mergePersonalLibrarySync(databaseB.exportPersonalLibrarySync())
                assertEquals(emptyList(), databaseA.observeAlbumPlaylists().first())

                databaseB.setMediaRating(song, null)
                databaseA.mergePersonalLibrarySync(databaseB.exportPersonalLibrarySync())
                assertNull(databaseA.observeMediaRating(song).first())
                databaseB.mergePersonalLibrarySync(databaseA.exportPersonalLibrarySync())
                assertNull(databaseB.observeMediaRating(song).first())
            } finally {
                databaseA.close()
                databaseB.close()
                directory.deleteRecursively()
            }
        }

    @Test
    fun personalLibrarySyncKeepsLosingOrderAdditionsInRelativeOrder() =
        runBlocking<Unit> {
            val directory = createTempDirectory("personal-library-sync-order").toFile()
            val first = AlbumItem("first", "First", null, emptyList())
            val second = AlbumItem("second", "Second", null, emptyList())
            val third = AlbumItem("third", "Third", null, emptyList())
            val fourth = AlbumItem("fourth", "Fourth", null, emptyList())
            val fifth = AlbumItem("fifth", "Fifth", null, emptyList())
            val databaseA = getDesktopDatabaseBuilder(File(directory, "a.db")).build()
            val databaseB = getDesktopDatabaseBuilder(File(directory, "b.db")).build()
            try {
                val playlistA = databaseA.createAlbumPlaylist("Order")
                listOf(first, second, third).forEach { databaseA.addItemToAlbumPlaylist(playlistA, it) }
                databaseB.mergePersonalLibrarySync(databaseA.exportPersonalLibrarySync())
                val playlistB =
                    databaseB
                        .observeAlbumPlaylists()
                        .first()
                        .single()
                        .id
                // Separate mutations keep the two additions strictly ordered by timestamp.
                databaseB.addItemToAlbumPlaylist(playlistB, fourth)
                databaseB.addItemToAlbumPlaylist(playlistB, fifth)

                databaseA.moveItemInAlbumPlaylist(playlistA, third, -2)
                val fromA = databaseA.exportPersonalLibrarySync()
                val collectionId = fromA.records.single { it.kind == "collection" }.collectionId
                val newerOrder =
                    fromA.copy(
                        records =
                            fromA.records.map {
                                if (it.kind == "order" && it.collectionId == collectionId) {
                                    it.copy(updatedAt = 9_000_000_000_000L, changeId = "newest-order")
                                } else {
                                    it
                                }
                            },
                    )
                databaseB.mergePersonalLibrarySync(newerOrder)
                assertEquals(
                    listOf(third.id, first.id, second.id, fourth.id, fifth.id),
                    databaseB.observeAlbumPlaylistItems(playlistB).first().map { it.id },
                )

                databaseA.mergePersonalLibrarySync(databaseB.exportPersonalLibrarySync())
                assertEquals(
                    listOf(third.id, first.id, second.id, fourth.id, fifth.id),
                    databaseA.observeAlbumPlaylistItems(playlistA).first().map { it.id },
                )
            } finally {
                databaseA.close()
                databaseB.close()
                directory.deleteRecursively()
            }
        }
}
