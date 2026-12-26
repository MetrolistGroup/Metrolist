package com.metrolist.shared.api

import androidx.room3.useWriterConnection
import com.metrolist.innertubex.InnerTube
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.OfflineSongAvailability
import com.metrolist.shared.db.entities.PlaylistEntity
import com.metrolist.shared.db.entities.PlaylistSongMap
import com.metrolist.shared.db.getDatabaseBuilder
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playlist.PlaylistChanges
import com.metrolist.shared.playlistimport.ImportErrorKey
import com.metrolist.shared.playlistimport.ImportException
import com.metrolist.shared.playlistimport.ImportProgressState
import com.metrolist.shared.playlistimport.PendingImportReviewStore
import com.metrolist.shared.playlistimport.PlaylistImportFallbackTitles
import com.metrolist.shared.playlistimport.PlaylistImportManager
import com.metrolist.shared.playlistimport.PlaylistImportManager.CsvTrack
import com.metrolist.shared.playlistimport.PlaylistImportManager.Destination
import com.metrolist.shared.playlistimport.ReviewBatch
import com.metrolist.shared.playlistimport.ReviewChoice
import com.metrolist.shared.playlistimport.ReviewPlaylist
import com.metrolist.shared.playlistimport.ReviewWriter
import com.metrolist.shared.playlistimport.SavedOccurrence
import com.metrolist.shared.playlistimport.UnifiedPlaylistImporter
import com.metrolist.shared.playlistimport.searchReviewRecordings
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.SongLikeState
import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlaylistCopyImportTest {
    @Test
    fun recoverConfirmedPlaylistByIdWithoutRecreatingItOrLosingTheLocalSong() =
        runBlocking {
            val path = Files.createTempFile("review-create", ".db")
            Files.deleteIfExists(path)
            val journal = path.resolveSibling("${path.fileName}.json")
            val database = getDatabaseBuilder(path.toFile()).build()
            val song = SongItem("abcdefghijk", "Recording", null, emptyList(), null)
            var creates = 0
            var adds = 0
            val client =
                HttpClient(
                    MockEngine { request ->
                        val body = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
                        val headers = headersOf(HttpHeaders.ContentType, "application/json")
                        when {
                            "browseId" in body -> {
                                respond(playlist(listOf(song.id)), headers = headers)
                            }

                            "actions" in body -> {
                                adds++
                                respond("""{"status":"STATUS_SUCCEEDED"}""", headers = headers)
                            }

                            else -> {
                                creates++
                                if (creates > 1) {
                                    respond("""{"playlistId":"PLconfirmed"}""", headers = headers)
                                } else {
                                    respond("{}", status = HttpStatusCode.Forbidden, headers = headers)
                                }
                            }
                        }
                    },
                ) { install(ContentNegotiation) { json() } }
            val tube = InnerTube(client, retryDelay = {}).apply { cookie = "SAPISID=test" }
            Settings.replaceSharedForTest(Settings(MapSettings()))
            try {
                Settings.shared.innerTubeCookie = "SAPISID=test"
                val writer = ReviewWriter(database, YouTubeRepository(tube), journal.toFile())
                val track = CsvTrack("Source", "Artist", null, customTitle = "My title")
                val group = ReviewPlaylist("New playlist", listOf(track), Destination.NewSynced, null)
                val approval = listOf(ReviewChoice(song))
                val staged = writer.stageBatch(listOf(group), listOf(approval)).single()
                val failed = writer.save(staged, approval)
                assertEquals(1, failed.pending)
                assertIs<PlaylistCreationRejectedException>(failed.error)
                assertEquals(1, creates)
                Settings.shared.accountEmail = "updated@example.invalid"
                val provisional = writer.pending().single()
                assertEquals(Destination.NewSynced, provisional.destination)
                Settings.shared.dataSyncId = "channel"
                Settings.shared.delegatedSessionDataSyncId = "channel"
                Settings.shared.delegatedSessionId = "page"
                val discovered = writer.pending().single()
                // Both an open provisional review and an already migrated journal belong to this session.
                val retry = writer.stageBatch(listOf(provisional), listOf(approval)).single()
                assertEquals(discovered.account, retry.account)
                assertEquals(listOf("Recording"), writer.pending().single().selectedLabels)
                assertFalse(retry.blocked)
                assertEquals(listOf(song.id), writer.pending().single().selectedIds)
                Settings.shared.delegatedSessionId = "different-page"
                assertTrue(writer.pending().isEmpty())
                Settings.shared.delegatedSessionId = "page"

                val store = PendingImportReviewStore(journal.toFile())
                store.locked {
                    val entry = read().values.single().copy(writing = true, creatingRemote = true)
                    write(mapOf(entry.id to entry))
                }
                // The process stopped before recording any response. A retry could create a duplicate.
                val uncertain = writer.pending().single()
                assertTrue(uncertain.blocked && uncertain.creationUncertain)
                assertTrue(writer.stageBatch(listOf(uncertain), listOf(approval)).single().blocked)
                val verified = writer.stageBatch(listOf(uncertain.copy(blocked = false)), listOf(approval)).single()
                assertFalse(verified.creationUncertain)
                assertEquals(1, creates)
                store.locked {
                    val entry =
                        read().values.single().copy(
                            writing = true,
                            creatingRemote = true,
                            playlistId = "local-cache",
                            browseId = "PLdestination",
                        )
                    write(mapOf(entry.id to entry))
                }
                val recovered = writer.pending().single()
                assertFalse(recovered.blocked)
                assertEquals("PLdestination", (recovered.destination as Destination.EXISTING).playlist.browseId)
                assertEquals(listOf(song.id), recovered.selectedIds)
                val resumed = writer.stageBatch(listOf(recovered), listOf(approval)).single()
                assertEquals(0, writer.save(resumed, approval).pending)
                assertTrue(writer.pending().isEmpty())
                assertEquals(1, database.dao().checkInPlaylist("local-cache", song.id))
                assertEquals(
                    "My title",
                    database
                        .dao()
                        .getSongById(song.id)
                        ?.song
                        ?.customTitle,
                )
                assertEquals(1, creates)
                assertEquals(0, adds)

                // The user found a playlist after creation returned no ID. Adopt it only on confirmation.
                writer.stageBatch(listOf(group), listOf(approval))
                store.locked {
                    val entry = read().values.single().copy(writing = true, creatingRemote = true)
                    write(mapOf(entry.id to entry))
                }
                val found = writer.pending().single().copy(blocked = false, destination = recovered.destination)
                val adopted = writer.stageBatch(listOf(found), listOf(approval)).single()
                assertEquals(0, writer.save(adopted, approval).pending)
                assertTrue(writer.pending().isEmpty())
                assertEquals(1, creates)
                assertEquals(0, adds)

                // The server created this playlist, but the very first local write failed.
                val manager = PlaylistImportManager(database, YouTubeRepository(tube))
                database.useWriterConnection { connection ->
                    connection.usePrepared(
                        "CREATE TRIGGER reject_playlist BEFORE INSERT ON playlist BEGIN SELECT RAISE(ABORT, 'test'); END",
                    ) { it.step() }
                }
                val partial =
                    try {
                        val failedCreate = manager.importVerbose("Confirmed", listOf(song), Destination.NewSynced)
                        val failure = assertIs<PlaylistImportManager.IncompleteImportException>(failedCreate.exceptionOrNull())
                        val creation = checkNotNull(failure.pendingCreation)
                        assertFailsWith<Exception> { manager.recoverCreatedPlaylist(creation) }
                        failure
                    } finally {
                        database.useWriterConnection { connection ->
                            connection.usePrepared("DROP TRIGGER reject_playlist") { it.step() }
                        }
                    }
                val pendingCreation = checkNotNull(partial.pendingCreation)
                assertNull(database.dao().findPlaylistEntity("PLconfirmed"))
                val restored = manager.recoverCreatedPlaylist(pendingCreation)
                assertEquals(partial.playlist.id, restored.playlist.id)
                assertEquals("PLconfirmed", restored.playlist.browseId)
                assertEquals(restored.playlist.id, manager.recoverCreatedPlaylist(pendingCreation).playlist.id)
                manager.importVerbose("Confirmed", listOf(song), restored).getOrThrow()
                assertEquals(1, database.dao().checkInPlaylist(restored.playlist.id, song.id))
                assertEquals(2, creates)
                assertEquals(0, adds)
            } finally {
                Settings.replaceSharedForTest(null)
                tube.close()
                client.close()
                database.close()
                Files.deleteIfExists(journal)
                Files.deleteIfExists(path)
            }
        }

    @Test
    fun retryAfterAccountChangePreservesReviewedSelectionsAndDoesNotApproveDeferredSongs() =
        runBlocking {
            val path = Files.createTempFile("review-session", ".db")
            Files.deleteIfExists(path)
            val journal = path.resolveSibling("${path.fileName}.json")
            val database = getDatabaseBuilder(path.toFile()).build()
            val client = HttpClient(MockEngine { error("Local imports need no network") })
            val tube = InnerTube(client, retryDelay = {})
            Settings.replaceSharedForTest(Settings(MapSettings()))
            try {
                val repository = YouTubeRepository(tube)
                val manager = PlaylistImportManager(database, repository)
                val writer = ReviewWriter(database, repository, journal.toFile())
                val tracks =
                    listOf("A", "B", "C", "D").map {
                        CsvTrack(it, "Artist", null, directReference = "file:///$it.flac", isResolvedLocalReference = true)
                    }
                val first = ReviewPlaylist("First", tracks.take(3), Destination.NewLocal, null)
                val second = ReviewPlaylist("Second", tracks.takeLast(1), Destination.NewLocal, null)
                val resolved = manager.resolveForReview(tracks, Destination.NewLocal, null)
                val choices =
                    listOf(
                        listOf(ReviewChoice(resolved[2].match), ReviewChoice(), ReviewChoice(skipped = true)),
                        listOf(ReviewChoice(resolved[3].match)),
                    )
                val batch = ReviewBatch(listOf(first, second), choices)

                suspend fun resume(restored: List<ReviewPlaylist>) {
                    val decisions =
                        restored.map { playlist ->
                            manager
                                .resolveForReview(playlist.tracks, playlist.destination, playlist.provider, playlist.selectedIds)
                                .mapIndexed { index, row ->
                                    val selected = playlist.selectedIds[index]
                                    ReviewChoice(row.match?.takeIf { it.id == selected }, unavailableId = selected)
                                }
                        }
                    ReviewBatch(restored, decisions).stage(writer).save {}
                }

                Settings.shared.dataSyncId = "other-account"
                assertFailsWith<IllegalStateException> { batch.stage(writer) }
                assertTrue(writer.pending().isEmpty())
                Settings.shared.dataSyncId = ""
                batch.stage(writer)
                assertNull(database.dao().findPlaylistByName("First"))
                // Simulate exit between confirmation and the first write. Only the approved replacement may be restored.
                val reopened = ReviewWriter(database, repository, journal.toFile())
                val recovered = reopened.pending()
                assertEquals(listOf("file:///C.flac", null), recovered.first().selectedIds)
                resume(recovered)

                suspend fun songs(name: String): List<String> {
                    val playlist = checkNotNull(database.dao().findPlaylistByName(name))
                    return database.dao().playlistSongMaps(playlist.id, 0).map { it.songId }
                }
                assertEquals(listOf("file:///C.flac"), songs("First"))
                assertEquals(listOf("file:///D.flac"), songs("Second"))
                Settings.shared.dataSyncId = "other-account"
                assertTrue(writer.pending().isEmpty())
                Settings.shared.dataSyncId = ""
                resume(writer.pending())
                assertEquals(
                    listOf("B"),
                    writer
                        .pending()
                        .single()
                        .tracks
                        .map { it.title },
                )
                assertEquals(listOf("file:///C.flac"), songs("First"))
            } finally {
                Settings.replaceSharedForTest(null)
                tube.close()
                client.close()
                database.close()
                Files.deleteIfExists(journal)
                Files.deleteIfExists(path)
            }
        }

    @Test
    fun manualReplacementLinksOnlyAcceptTheRequestedYouTubeRecording() =
        runBlocking {
            val queue =
                """{"queueDatas":[{"content":{"playlistPanelVideoRenderer":{
                    "videoId":"abcdefghijk","title":{"runs":[{"text":"Recording"}]}
                }}}]}"""
            val client =
                HttpClient(
                    MockEngine { respond(queue, headers = headersOf(HttpHeaders.ContentType, "application/json")) },
                ) { install(ContentNegotiation) { json() } }
            val tube = InnerTube(client, retryDelay = {})
            Settings.replaceSharedForTest(Settings(MapSettings()))
            try {
                val repository = YouTubeRepository(tube)
                for (link in listOf("https://music.youtube.com/watch?v=abcdefghijk", "youtu.be/abcdefghijk?si=share")) {
                    assertEquals("abcdefghijk", searchReviewRecordings(repository, link).single().id)
                }
                assertFailsWith<NoSuchElementException> {
                    searchReviewRecordings(repository, "https://www.youtube.com/watch?v=bcdefghijkl")
                }
                for (link in listOf(
                    "https://www.youtube.com/playlist?list=PLsource12345",
                    "https://youtube.com.example.org/watch?v=abcdefghijk",
                    "https://open.spotify.com/track/abcdefghijk",
                    "spotify:track:abcdefghijk",
                    "file:///music/song.flac",
                    "https://youtu.be/short",
                )) {
                    assertFailsWith<IllegalArgumentException> { searchReviewRecordings(repository, link) }
                }
            } finally {
                Settings.replaceSharedForTest(null)
                tube.close()
                client.close()
            }
        }

    @Test
    fun laterApprovalRestoresRepeatedRecordingsWithoutReplayingCompletedAdds() =
        runBlocking {
            val path = Files.createTempFile("playlist-review", ".db")
            Files.deleteIfExists(path)
            val journal = path.resolveSibling("${path.fileName}.json")
            val database = getDatabaseBuilder(path.toFile()).build()
            val client = HttpClient(MockEngine { error("Local imports need no network") })
            val tube = InnerTube(client, retryDelay = {})
            Settings.replaceSharedForTest(Settings(MapSettings()))
            try {
                val repository = YouTubeRepository(tube)
                val manager = PlaylistImportManager(database, repository)
                val writer = ReviewWriter(database, repository, journal.toFile())
                val tracks =
                    listOf("A", "B", "A", "C").map {
                        CsvTrack(it, "Artist", null, directReference = "file:///$it.flac", isResolvedLocalReference = true)
                    }
                val rows = manager.resolveForReview(tracks, Destination.NewLocal, null)
                assertEquals(tracks, rows.map { it.source })
                assertEquals(tracks.map { it.directReference }, rows.map { it.match?.id })
                assertNull(database.dao().findPlaylistByName("Reviewed"))

                val group = ReviewPlaylist("Reviewed", tracks, Destination.NewLocal, null)
                val first = listOf(ReviewChoice(rows[0].match), ReviewChoice(), ReviewChoice(), ReviewChoice(rows[3].match))
                val staged = ReviewBatch(listOf(group), listOf(first)).stage(writer)
                assertEquals(
                    2,
                    staged
                        .save {}
                        .results
                        .single()
                        .added,
                )
                val deferred = writer.pending().single()
                assertEquals(listOf(tracks[1], tracks[2]), deferred.tracks)
                val approved = listOf(ReviewChoice(rows[1].match), ReviewChoice(rows[2].match))
                val second = ReviewBatch(listOf(deferred), listOf(approved)).stage(writer)
                assertFalse(second.save {}.needsAttention)
                assertTrue(writer.pending().isEmpty())
                assertTrue(second.save {}.needsAttention)
                val playlist = checkNotNull(database.dao().findPlaylistByName("Reviewed"))
                val entries = database.dao().playlistSongMaps(playlist.id, 0)
                assertEquals(tracks.map { it.directReference }, entries.map { it.songId })

                // Stop after an insert but before the deferred move. The journal still has the original anchor.
                val interrupted = group.copy(name = "Interrupted", tracks = tracks.take(2))
                val partial = listOf(ReviewChoice(), ReviewChoice(rows[1].match))
                ReviewBatch(listOf(interrupted), listOf(partial)).stage(writer).save {}
                val resume = writer.pending().single()
                val id = (resume.destination as Destination.EXISTING).playlist.id
                val anchor = database.dao().playlistSongMaps(id, 0).single()
                val next = listOf(ReviewChoice(rows[0].match))
                writer.stageBatch(listOf(resume), listOf(next))
                val store = PendingImportReviewStore(journal.toFile())
                store.locked {
                    val entry = read().values.single().copy(writing = true, beforeMappings = setOf(anchor.id))
                    write(mapOf(entry.id to entry))
                }
                database.dao().insert(PlaylistSongMap(playlistId = id, songId = entries.first().songId, position = 1))
                assertTrue(writer.pending().isEmpty())
                assertEquals(tracks.take(2).map { it.directReference }, database.dao().playlistSongMaps(id, 0).map { it.songId })

                // Simulate exit after moving two equal songs ahead of an earlier saved occurrence.
                val repeated = group.copy(name = "Repeated", tracks = tracks.take(3) + tracks.first())
                val a = ReviewChoice(rows[0].match)
                val initial = listOf(ReviewChoice(), ReviewChoice(), ReviewChoice(), a)
                ReviewBatch(listOf(repeated), listOf(initial)).stage(writer).save {}
                val copies = writer.pending().single()
                val repeatedId = (copies.destination as Destination.EXISTING).playlist.id
                val last = database.dao().playlistSongMaps(repeatedId, 0).single()
                writer.stageBatch(listOf(copies), listOf(listOf(a, ReviewChoice(), a)))
                for (position in 1..2) {
                    database.dao().insert(PlaylistSongMap(playlistId = repeatedId, songId = last.songId, position = position))
                    val inserted = database.dao().playlistSongMaps(repeatedId, 0).last()
                    database.dao().moveMappingBefore(repeatedId, inserted.id, last.id)
                }
                val moved = database.dao().playlistSongMaps(repeatedId, 0)
                store.locked {
                    val entry =
                        read().values.single().copy(
                            writing = true,
                            beforeMappings = setOf(last.id),
                            placing =
                                listOf(
                                    SavedOccurrence(0, last.songId, moved[0].id, null),
                                    SavedOccurrence(2, last.songId, moved[1].id, null),
                                ),
                        )
                    write(mapOf(entry.id to entry))
                }
                val deferredB = writer.pending().single()
                assertEquals(listOf(tracks[1]), deferredB.tracks)
                val addB = listOf(ReviewChoice(rows[1].match))
                val stagedB = writer.stageBatch(listOf(deferredB), listOf(addB)).single()
                assertFalse(writer.save(stagedB, addB).placementFailed)
                val restored = database.dao().playlistSongMaps(repeatedId, 0)
                assertEquals(repeated.tracks.map { it.directReference }, restored.map { it.songId })
                assertEquals(moved.map { it.id }, restored.filter { it.songId == last.songId }.map { it.id })
                assertTrue(writer.pending().isEmpty())

                // Restoring an older local playlist must not silently drop missing songs or approve their re-add.
                ReviewBatch(listOf(interrupted.copy(name = "Rollback")), listOf(partial)).stage(writer).save {}
                val rollback = checkNotNull(database.dao().findPlaylistByName("Rollback"))
                database.dao().delete(database.dao().playlistSongMaps(rollback.id, 0).single())
                val reopened = writer.pending().single()
                assertEquals(tracks.take(2), reopened.tracks)
                assertEquals(listOf<String?>(null, null), reopened.selectedIds)
                writer.stageBatch(listOf(reopened), listOf(List(2) { ReviewChoice(skipped = true) }))

                // Membership alone cannot confirm an interrupted title update.
                val rename =
                    group.copy(
                        tracks = listOf(tracks[1].copy(customTitle = "My B")),
                        destination = Destination.EXISTING(playlist),
                    )
                val renameChoice = listOf(ReviewChoice(rows[1].match))
                writer.stageBatch(listOf(rename), listOf(renameChoice))
                store.locked {
                    val entry = read().values.single().copy(writing = true)
                    write(mapOf(entry.id to entry))
                }
                val retryTitle = writer.pending().single()
                assertEquals("My B", retryTitle.tracks.single().customTitle)
                val renamed = writer.stageBatch(listOf(retryTitle), listOf(renameChoice)).single()
                assertEquals(0, writer.save(renamed, renameChoice).pending)
                assertEquals(
                    "My B",
                    database
                        .dao()
                        .getSongById(entries[1].songId)
                        ?.song
                        ?.customTitle,
                )
                assertEquals(entries, database.dao().playlistSongMaps(playlist.id, 0))

                // An existing title wins over a different imported one. There is no title write to retry.
                val preserved = rename.copy(tracks = listOf(tracks[1].copy(customTitle = "Another title")))
                writer.stageBatch(listOf(preserved), listOf(renameChoice))
                store.locked {
                    val entry = read().values.single().copy(writing = true)
                    write(mapOf(entry.id to entry))
                }
                assertTrue(writer.pending().isEmpty())
                assertEquals(
                    "My B",
                    database
                        .dao()
                        .getSongById(entries[1].songId)
                        ?.song
                        ?.customTitle,
                )

                // A small selection from a large source must not save the other songs as pending.
                val large = List(1200) { index -> CsvTrack("Track $index", "Artist", null) }
                val repeatImport = group.copy(tracks = large, destination = Destination.EXISTING(playlist))
                assertEquals(setOf("file:///A.flac", "file:///B.flac", "file:///C.flac"), manager.existingRecordingIds(repeatImport))
                val selection = MutableList(large.size) { ReviewChoice(skipped = true) }
                selection[17] = ReviewChoice(SongItem("first", "First", null, emptyList(), null))
                selection[1199] = ReviewChoice(SongItem("last", "Last", null, emptyList(), null))
                val chosen = ReviewBatch(listOf(repeatImport), listOf(selection)).stage(writer).save {}
                assertEquals(2, chosen.results.single().added)
                assertEquals(
                    entries.map { it.songId } + listOf("first", "last"),
                    database.dao().playlistSongMaps(playlist.id, 0).map { it.songId },
                )
                assertTrue(writer.pending().isEmpty())

                // An earlier like is not proof that the new title was committed.
                val liked = checkNotNull(rows[0].match)
                SongLikeState.replaceLikesLocally(listOf(liked))
                val favorite = group.copy(tracks = listOf(tracks[0].copy(customTitle = "New title")), destination = Destination.Favorites)
                writer.stageBatch(listOf(favorite), listOf(next))
                store.locked {
                    val entry = read().values.single().copy(writing = true)
                    write(mapOf(entry.id to entry))
                }
                val recovered = writer.pending().single()
                assertEquals("New title", recovered.tracks.single().customTitle)
                ReviewBatch(listOf(recovered), listOf(next)).stage(writer).save {}
                assertEquals(
                    "New title",
                    database
                        .dao()
                        .getSongById(liked.id)
                        ?.song
                        ?.customTitle,
                )
                assertTrue(writer.pending().isEmpty())
                SongLikeState.replaceLikesLocally(emptyList())

                val link = "https://example.invalid/Friday.mp3?token=private"
                val unsupported = CsvTrack(link, "", null, directReference = link, customTitle = link)
                val later = group.copy(tracks = listOf(unsupported))
                ReviewBatch(listOf(later), listOf(listOf(ReviewChoice()))).stage(writer).save {}
                val pending =
                    writer
                        .pending()
                        .single()
                        .tracks
                        .single()
                assertNull(pending.directReference)
                assertNull(pending.customTitle)
                assertFalse(Files.readString(journal).contains(link))
                assertFalse(pending.canSearchByMetadata)
            } finally {
                Settings.replaceSharedForTest(null)
                tube.close()
                client.close()
                database.close()
                Files.deleteIfExists(journal)
                Files.deleteIfExists(path)
            }
        }

    @Test
    fun importKeepsExplicitRecordingsAndLocalFilesWithoutSubstitutingLookalikes() =
        runTest {
            val path = Files.createTempFile("playlist-ids", ".db")
            Files.deleteIfExists(path)
            val database = getDatabaseBuilder(path.toFile()).build()
            val queue =
                """{"queueDatas":[{"content":{"playlistPanelVideoRenderer":{
                    "videoId":"abcdefghijk","title":{"runs":[{"text":"Recording"}]}
                }}}]}"""
            val truncated = AtomicBoolean(true)
            val outage = AtomicBoolean(true)
            val refusals = AtomicInteger(2)
            val availableCopies = AtomicInteger(1)
            val client =
                HttpClient(
                    MockEngine { request ->
                        val body = (request.body as TextContent).text
                        val payload =
                            when {
                                "efghijklmno" in body && availableCopies.getAndDecrement() > 0 -> {
                                    queue.replace("abcdefghijk", "efghijklmno")
                                }

                                "defghijklmn" in body && refusals.getAndDecrement() > 0 -> {
                                    val page = "<html>Sorry...</html>"
                                    val length = headersOf(HttpHeaders.ContentLength, page.length.toString())
                                    return@MockEngine respond(page, HttpStatusCode.Forbidden, length)
                                }

                                "defghijklmn" in body -> {
                                    queue.replace("abcdefghijk", "defghijklmn")
                                }

                                "cdefghijklm" in body && outage.get() -> {
                                    return@MockEngine respond("", HttpStatusCode.BadGateway)
                                }

                                "cdefghijklm" in body -> {
                                    queue.replace("abcdefghijk", "cdefghijklm")
                                }

                                "abcdefghijk" in body && truncated.getAndSet(false) -> {
                                    "{"
                                }

                                else -> {
                                    queue
                                }
                            }
                        respond(payload, headers = headersOf(HttpHeaders.ContentType, "application/json"))
                    },
                ) { install(ContentNegotiation) { json() } }
            val tube = InnerTube(client, retryDelay = {})
            Settings.replaceSharedForTest(Settings(MapSettings()))
            try {
                val manager = PlaylistImportManager(database, YouTubeRepository(tube))
                val direct = CsvTrack("Recording", "Artist", "abcdefghijk", customTitle = "Local name")
                val missing = direct.copy(videoId = "bcdefghijkl")
                val file = CsvTrack("Recording", "Artist", null, directReference = "file:///song.flac")
                val local = file.copy(isResolvedLocalReference = true)
                val resolution =
                    manager.resolveImportTracks(
                        listOf(direct, missing, local, file, direct),
                        PlaylistImportManager.Destination.NewLocal,
                        provider = null,
                    )
                assertEquals(listOf(missing, file), resolution.unmatched)
                val matches = resolution.matches
                assertEquals(listOf(direct, local, direct), matches.map { it.first })
                assertEquals(listOf("abcdefghijk", "file:///song.flac", "abcdefghijk"), matches.map { it.second.id })
                assertEquals("Local name", matches.first().second.title)
                assertEquals("Recording", matches.first().second.canonicalTitle)
                assertTrue(matches[1].second.isLocal)

                val unreachable = direct.copy(videoId = "cdefghijklm")
                val destination = PlaylistImportManager.Destination.NewLocal
                val tracks = listOf(direct, unreachable, missing, direct)
                val partial = manager.resolveImportTracks(tracks, destination, provider = null)
                assertEquals(tracks, partial.outcomes.map { it.track })
                assertEquals(listOf(direct, direct), partial.matches.map { it.first })
                assertEquals(listOf(unreachable, missing), partial.unresolved)
                assertEquals(listOf(unreachable), partial.failed)
                assertEquals(listOf(missing), partial.unmatched)
                val saved = manager.importResolvedTracks("Partial", partial, destination, null).getOrThrow()
                assertEquals(2, saved.importedSongCount)

                // Only one more copy resolves on each pass. Reuse the destination even after a rename.
                val copy = direct.copy(videoId = "efghijklmno")

                suspend fun resume(
                    previous: ImportProgressState.Completed,
                    target: Destination,
                ): ImportProgressState.Completed {
                    availableCopies.set(1)
                    val remaining = previous.unresolvedTracks
                    return UnifiedPlaylistImporter.executeImport(manager, "Copies", remaining, target, retry = previous) {}.getOrThrow()
                }

                val source = listOf(copy, local, copy, copy)
                val start = UnifiedPlaylistImporter.executeImport(manager, "Copies", source, destination) {}.getOrThrow()
                assertEquals(listOf(copy, copy), start.unresolvedTracks)
                val target = assertIs<Destination.EXISTING>(start.retryDestination)
                val renamed = Destination.EXISTING(target.playlist.copy(name = "Renamed"))
                val middle = resume(start, renamed)
                assertEquals(1, middle.importedTracks)
                assertEquals(listOf(copy), middle.unresolvedTracks)
                val end = resume(middle, target)
                assertEquals(1, end.importedTracks)
                assertTrue(end.completedOccurrences.isEmpty())
                assertEquals(3, database.dao().checkInPlaylist(target.playlist.id, checkNotNull(copy.videoId)))

                // A different destination already has its own copy. Don't reuse the first playlist's counts.
                availableCopies.set(1)
                UnifiedPlaylistImporter.executeImport(manager, "Fresh", listOf(copy), destination) {}.getOrThrow()
                val another = Destination.EXISTING(checkNotNull(database.dao().findPlaylistByName("Fresh")))
                assertEquals(0, resume(middle, another).importedTracks)

                val failed = UnifiedPlaylistImporter.executeImport(manager, "Outage", partial.failed, destination) {}
                assertEquals(ImportErrorKey.ResolutionFailed, assertIs<ImportException>(failed.exceptionOrNull()).errorKey)
                assertNull(database.dao().findPlaylistByName("Outage"))
                val unmatched = UnifiedPlaylistImporter.executeImport(manager, "Missing", partial.unmatched, destination) {}
                assertEquals(ImportErrorKey.NoLibraryMatches, assertIs<ImportException>(unmatched.exceptionOrNull()).errorKey)
                assertNull(database.dao().findPlaylistByName("Missing"))

                val refused = direct.copy(videoId = "defghijklmn")
                val resumed = manager.resolveImportTracks(listOf(refused, direct), destination, provider = null)
                assertEquals(listOf("defghijklmn", "abcdefghijk"), resumed.matches.map { it.second.id })
                refusals.set(Int.MAX_VALUE)
                val blocked = UnifiedPlaylistImporter.executeImport(manager, "Refused", listOf(refused), destination) {}
                assertEquals(ImportErrorKey.SearchLimited, assertIs<ImportException>(blocked.exceptionOrNull()).errorKey)

                outage.set(false)
                val existing = PlaylistImportManager.Destination.EXISTING(saved.playlist)
                val retry = UnifiedPlaylistImporter.executeImport(manager, "Partial", partial.failed, existing) {}.getOrThrow()
                assertEquals(1, retry.importedTracks)
                assertEquals(
                    listOf(direct.videoId, direct.videoId, unreachable.videoId),
                    database.dao().playlistSongMaps(saved.playlist.id, 0).map { it.songId },
                )
                val repeated = UnifiedPlaylistImporter.executeImport(manager, "Partial", tracks + unreachable, existing) {}.getOrThrow()
                assertEquals(1, repeated.importedTracks)
                assertEquals(2, database.dao().checkInPlaylist(saved.playlist.id, "cdefghijklm"))
                outage.set(true)
                val unavailableCache =
                    YouTubeRepository(
                        tube,
                        databaseProvider = { database },
                        offlineSongAvailabilityProvider = { OfflineSongAvailability { error("Offline index unavailable") } },
                    )
                val isolated = PlaylistImportManager(database, unavailableCache).resolveImportTracks(tracks, destination, null)
                assertEquals(listOf(unreachable), isolated.failed)
                assertEquals(listOf(direct, direct), isolated.matches.map { it.first })
                val offline =
                    YouTubeRepository(
                        tube,
                        databaseProvider = { database },
                        offlineSongAvailabilityProvider = { OfflineSongAvailability { setOf("cdefghijklm") } },
                    )
                val recovered = PlaylistImportManager(database, offline).resolveImportTracks(partial.failed, destination, null)
                assertEquals(
                    unreachable.videoId,
                    recovered.matches
                        .single()
                        .second.id,
                )

                assertFailsWith<CancellationException> {
                    manager.resolveImportTracks(listOf(direct), destination, null) { _, _, _ -> throw CancellationException() }
                }
                tube.cookie = "SAPISID=other-account"
                assertFailsWith<CancellationException> { manager.importResolvedTracks("Stale", partial, destination, null) }
                assertFailsWith<CancellationException> {
                    manager
                        .importVerbose(
                            "Stale",
                            partial.matches.map { it.second },
                            PlaylistImportManager.Destination.NewSynced,
                            session = partial.session,
                        ).getOrThrow()
                }
                assertNull(database.dao().findPlaylistByName("Stale"))
            } finally {
                Settings.replaceSharedForTest(null)
                tube.close()
                client.close()
                database.close()
                Files.deleteIfExists(path)
            }
        }

    @Test
    fun pastedYouTubePlaylistsPreserveOccurrencesAndRejectInvalidOrEmptySources() =
        runBlocking {
            val path = Files.createTempFile("playlist-input", ".db")
            Files.deleteIfExists(path)
            val database = getDatabaseBuilder(path.toFile()).build()
            val sourceSongs = listOf("abcdefghijk", "bcdefghijkl", "abcdefghijk")
            val sourceTitle = "Source playlist"
            val client =
                HttpClient(
                    MockEngine { request ->
                        val body = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
                        val ids = if (body["browseId"]?.jsonPrimitive?.content == "VLPLempty12345") emptyList() else sourceSongs
                        respond(playlist(ids, sourceTitle), headers = headersOf(HttpHeaders.ContentType, "application/json"))
                    },
                ) { install(ContentNegotiation) { json() } }
            val tube = InnerTube(client, retryDelay = {})
            val titles = PlaylistImportFallbackTitles("Playlist", "Imported playlist", "Album", "Track")
            Settings.replaceSharedForTest(Settings(MapSettings()))
            try {
                val manager = PlaylistImportManager(database, YouTubeRepository(tube))
                for (input in listOf(
                    "https://MUSIC.YOUTUBE.COM/playlist?list=PLsource12345",
                    "https://YOUTU.BE/example?list=PLsource12345",
                    "PLsource12345",
                )) {
                    val loaded = manager.prepareFromInput(input, titles).getOrThrow()
                    assertEquals("PLsource12345", loaded.sourceYouTubePlaylistId)
                    assertEquals(sourceSongs, loaded.tracks.map { it.videoId })
                    assertEquals(sourceTitle, loaded.title)
                }
                val invalid = manager.prepareFromInput("https://MUSIC.YOUTUBE.COM/playlist", titles).exceptionOrNull()
                assertEquals(ImportErrorKey.InvalidYouTubeUrl, assertIs<ImportException>(invalid).errorKey)
                val empty = manager.prepareFromInput("https://music.youtube.com/playlist?list=PLempty12345", titles).exceptionOrNull()
                assertEquals(ImportErrorKey.NoTracksToImport, assertIs<ImportException>(empty).errorKey)
                val text = manager.prepareFromInput("Artist - Song", titles).getOrThrow()
                assertEquals("Song", text.tracks.single().title)
                assertEquals("Artist", text.tracks.single().artist)
            } finally {
                Settings.replaceSharedForTest(null)
                tube.close()
                client.close()
                database.close()
                Files.deleteIfExists(path)
            }
        }

    @Test
    fun matchingDoesNotUndoLocalPlaylistEdits() =
        runBlocking {
            val path = Files.createTempFile("playlist-edits", ".db")
            Files.deleteIfExists(path)
            val database = getDatabaseBuilder(path.toFile()).build()
            val client = HttpClient(MockEngine { error("Local imports need no network") })
            val tube = InnerTube(client, retryDelay = {})
            Settings.replaceSharedForTest(Settings(MapSettings()))
            try {
                val manager = PlaylistImportManager(database, YouTubeRepository(tube))
                val original = PlaylistEntity(name = "Original", isLocal = true)
                val destination = PlaylistImportManager.Destination.EXISTING(original)
                val songs = listOf(SongItem("song-1", "Song", null, emptyList(), null))
                database.dao().insert(original.copy(name = "Renamed"))
                manager.importVerbose(original.name, songs, destination).getOrThrow()
                assertEquals("Renamed", database.dao().findPlaylistEntity(original.id)?.name)

                database.dao().deletePlaylistById(original.id)
                assertTrue(manager.importVerbose(original.name, songs, destination).isFailure)
                assertNull(database.dao().findPlaylistEntity(original.id))
            } finally {
                Settings.replaceSharedForTest(null)
                tube.close()
                client.close()
                database.close()
                Files.deleteIfExists(path)
            }
        }

    @Test
    fun failedFirstOccurrenceStaysAheadOfLaterCopiesOnRetry() =
        runBlocking {
            val path = Files.createTempFile("review-duplicates", ".db")
            Files.deleteIfExists(path)
            val journal = path.resolveSibling("${path.fileName}.json")
            val database = getDatabaseBuilder(path.toFile()).build()
            val a = SongItem("aaaaaaaaaaa", "A", null, emptyList(), null)
            val b = a.copy(id = "bbbbbbbbbbb", title = "B")
            val remote = mutableListOf<String>()
            val setIds = mutableListOf<String>()
            var failMove: String? = null
            var loseReceipt: String? = null
            val client =
                HttpClient(
                    MockEngine { request ->
                        val body = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
                        val action = body["actions"]?.jsonArray?.single()?.jsonObject
                        val added = action?.get("addedVideoId")?.jsonPrimitive?.content
                        val response =
                            when {
                                action == null -> {
                                    var index = 0
                                    playlist(remote).replace(Regex(""""playlistItemData":\{""")) {
                                        """"playlistItemData":{"playlistSetVideoId":"${setIds[index++]}","""
                                    }
                                }

                                added == null -> {
                                    check(action.getValue("action").jsonPrimitive.content == "ACTION_MOVE_VIDEO_BEFORE")
                                    val source = action.getValue("setVideoId").jsonPrimitive.content
                                    val successor = action.getValue("movedSetVideoIdSuccessor").jsonPrimitive.content
                                    if (source == failMove) {
                                        failMove = null
                                        return@MockEngine respond(
                                            """{"status":"STATUS_FAILED"}""",
                                            headers = headersOf(HttpHeaders.ContentType, "application/json"),
                                        )
                                    }
                                    val song = remote.removeAt(setIds.indexOf(source))
                                    setIds.remove(source)
                                    remote.add(setIds.indexOf(successor), song)
                                    setIds.add(setIds.indexOf(successor), source)
                                    """{"status":"STATUS_SUCCEEDED"}"""
                                }

                                added == a.id && remote.isEmpty() -> {
                                    """{"status":"STATUS_FAILED"}"""
                                }

                                else -> {
                                    val setId = "set-${setIds.size}"
                                    setIds.add(setId)
                                    remote.add(added)
                                    if (loseReceipt == added) {
                                        loseReceipt = null
                                        return@MockEngine respond(
                                            """{"status":"STATUS_FAILED"}""",
                                            headers = headersOf(HttpHeaders.ContentType, "application/json"),
                                        )
                                    }
                                    """{"status":"STATUS_SUCCEEDED","playlistEditResults":[{"playlistEditVideoAddedResultData":{"setVideoId":"$setId"}}]}"""
                                }
                            }
                        respond(response, headers = headersOf(HttpHeaders.ContentType, "application/json"))
                    },
                ) { install(ContentNegotiation) { json() } }
            val tube = InnerTube(client, retryDelay = {}).apply { cookie = "SAPISID=test" }
            Settings.replaceSharedForTest(Settings(MapSettings()))
            try {
                val destination = PlaylistEntity(id = "cache", name = "Destination", browseId = "PLdestination", isEditable = true)
                database.dao().insert(destination)
                val songs = listOf(a, b, a)
                val tracks = songs.mapIndexed { index, song -> CsvTrack("Source $index", "", song.id) }
                val group = ReviewPlaylist("Duplicates", tracks, Destination.EXISTING(destination), null)
                val writer = ReviewWriter(database, YouTubeRepository(tube), journal.toFile())
                val choices = songs.map { ReviewChoice(it) }
                val staged = writer.stageBatch(listOf(group), listOf(choices)).single()
                assertEquals(1, writer.save(staged, choices).pending)
                assertEquals(listOf(b.id, a.id), remote)
                val retry = writer.pending().single()
                assertEquals(listOf(tracks.first()), retry.tracks)
                val selected = listOf(ReviewChoice(a))
                val resumed = writer.stageBatch(listOf(retry), listOf(selected)).single()
                val result = writer.save(resumed, selected)
                assertEquals(0, result.pending)
                assertFalse(result.placementFailed)
                assertEquals(songs.map { it.id }, remote)
                assertEquals(listOf("set-2", "set-0", "set-1"), setIds)
                val local = database.dao().playlistSongMaps(destination.id, 0)
                assertEquals(remote, local.map { it.songId })
                assertEquals(setIds.toList(), local.map { it.setVideoId })
                assertTrue(writer.pending().isEmpty())

                // A response is lost after D was added, then its move fails after C was moved.
                val c = a.copy(id = "ccccccccccc", title = "C")
                val d = a.copy(id = "ddddddddddd", title = "D")

                suspend fun deferBetween(
                    first: SongItem,
                    last: SongItem,
                    middle: List<SongItem>,
                ): ReviewPlaylist {
                    val source = (listOf(first) + middle + last).map { CsvTrack(it.title, "", it.id) }
                    val initial = listOf(ReviewChoice(first)) + middle.map { ReviewChoice() } + ReviewChoice(last)
                    val batch = group.copy(tracks = source)
                    val prepared = writer.stageBatch(listOf(batch), listOf(initial)).single()
                    assertEquals(middle.size, writer.save(prepared, initial).pending)
                    return writer.pending().single()
                }
                val gap = deferBetween(a, b, listOf(c, d))
                val pair = listOf(ReviewChoice(c), ReviewChoice(d))
                loseReceipt = d.id
                failMove = "set-4"
                val stagedGap = writer.stageBatch(listOf(gap), listOf(pair)).single()
                assertTrue(writer.save(stagedGap, pair).placementFailed)
                assertEquals(listOf(a.id, c.id, b.id, a.id, d.id), remote)
                val failed = writer.pending().single()
                assertFailsWith<IllegalStateException> {
                    writer.stageBatch(listOf(failed), listOf(listOf(ReviewChoice(a), ReviewChoice(d))))
                }
                val again = writer.stageBatch(listOf(failed), listOf(pair)).single()
                assertFalse(writer.save(again, pair).placementFailed)
                assertEquals(listOf(a.id, c.id, d.id, b.id, a.id), remote)
                assertEquals(setIds.toList(), database.dao().playlistSongMaps(destination.id, 0).map { it.setVideoId })
                assertTrue(writer.pending().isEmpty())

                // A user edit occupies the old gap. Do not move that edit or keep asking to add E.
                val e = a.copy(id = "eeeeeeeeeee", title = "E")
                val unavailable = deferBetween(a, b, listOf(e))
                val accept = listOf(ReviewChoice(e))
                val fallback = writer.save(writer.stageBatch(listOf(unavailable), listOf(accept)).single(), accept)
                assertTrue(fallback.placementFailed)
                assertEquals(0, fallback.pending)
                assertEquals(listOf(a.id, c.id, d.id, b.id, a.id, e.id), remote)
                assertTrue(writer.pending().isEmpty())

                // YouTube acknowledged F, but the local insert rolled back. Reopening must preserve
                // the acknowledged occurrence and the gap even when no local row exists yet.
                val f = a.copy(id = "fffffffffff", title = "F")
                val deferred = deferBetween(c, d, listOf(f))
                val approve = listOf(ReviewChoice(f))
                val saveF = writer.stageBatch(listOf(deferred), listOf(approve)).single()
                database.rejectMappingInserts {
                    assertEquals(1, writer.save(saveF, approve).pending)
                }
                assertEquals(f.id, remote.last())
                assertTrue(database.dao().playlistSongMaps(destination.id, 0).none { it.songId == f.id })
                val reopened = ReviewWriter(database, YouTubeRepository(tube), journal.toFile())
                val retryF = reopened.pending().single()
                assertEquals(setOf(0), retryF.committedIndices)
                val ready = reopened.stageBatch(listOf(retryF), listOf(approve)).single()
                assertFalse(reopened.save(ready, approve).placementFailed)
                assertEquals(listOf(a.id, c.id, f.id, d.id, b.id, a.id, e.id), remote)
                assertEquals(setIds.toList(), database.dao().playlistSongMaps(destination.id, 0).map { it.setVideoId })
                assertTrue(reopened.pending().isEmpty())

                // The process stopped before receiving a response. Loading pending work is read-only
                // on the server, and confirmation uses the only new occurrence.
                val g = a.copy(id = "ggggggggggg", title = "G")
                val gapG = deferBetween(f, d, listOf(g))
                val approveG = listOf(ReviewChoice(g))
                writer.stageBatch(listOf(gapG), listOf(approveG))
                val baseline =
                    database
                        .dao()
                        .playlistSongMaps(destination.id, 0)
                        .map { it.id }
                        .toSet()
                PendingImportReviewStore(journal.toFile()).locked {
                    val entry = read().values.single().copy(writing = true, beforeMappings = baseline, beforeRemote = setIds.toSet())
                    write(mapOf(entry.id to entry))
                }
                remote.add(g.id)
                setIds.add("set-7")
                val retryG = reopened.pending().single()
                assertEquals(g.id, remote.last())
                assertEquals(setOf(0), retryG.committedIndices)
                val restoreG = reopened.stageBatch(listOf(retryG), listOf(approveG)).single()
                assertFalse(reopened.save(restoreG, approveG).placementFailed)
                assertEquals(listOf(a.id, c.id, f.id, g.id, d.id, b.id, a.id, e.id), remote)
                assertEquals(setIds.toList(), database.dao().playlistSongMaps(destination.id, 0).map { it.setVideoId })
                assertTrue(reopened.pending().isEmpty())

                // Accepting the first successful move must leave it usable as the next move's anchor.
                val h = a.copy(id = "hhhhhhhhhhh", title = "H")
                val i = a.copy(id = "iiiiiiiiiii", title = "I")
                val nextGap = deferBetween(g, d, listOf(h, i))
                val both = listOf(ReviewChoice(h), ReviewChoice(i))
                failMove = "set-${setIds.size + 1}"
                val stagedBoth = writer.stageBatch(listOf(nextGap), listOf(both)).single()
                assertTrue(writer.save(stagedBoth, both).placementFailed)
                val keepFirst = listOf(ReviewChoice(skipped = true), ReviewChoice(i))
                val moveSecond = writer.stageBatch(writer.pending(), listOf(keepFirst)).single()
                assertFalse(writer.save(moveSecond, keepFirst).placementFailed)
                assertEquals(listOf(g.id, h.id, i.id, d.id), remote.drop(3).take(4))
                assertEquals(setIds.toList(), database.dao().playlistSongMaps(destination.id, 0).map { it.setVideoId })

                suspend fun remoteOnly(
                    song: SongItem,
                    repeat: Boolean,
                ): ReviewPlaylist {
                    val middle = if (repeat) listOf(song, song) else listOf(song)
                    val deferredRows = deferBetween(h, i, middle)
                    val choices = middle.mapIndexed { index, value -> if (index == 0) ReviewChoice(value) else ReviewChoice() }
                    writer.stageBatch(listOf(deferredRows), listOf(choices))
                    val receipt = "set-${setIds.size}"
                    remote.add(song.id)
                    setIds.add(receipt)
                    PendingImportReviewStore(journal.toFile()).locked {
                        val entry = read().values.single().copy(remoteReceipts = mapOf(1 to receipt))
                        write(mapOf(entry.id to entry))
                    }
                    return reopened.pending().single()
                }

                // Another editor replaced the recording. The old receipt cannot identify the new copy.
                val replacement = a.copy(id = "jjjjjjjjjjj", title = "J")
                val stale = remoteOnly(replacement, repeat = false)
                setIds[setIds.lastIndex] = "replacement"
                val select = listOf(ReviewChoice(replacement))
                val resumedStale = writer.stageBatch(listOf(stale), listOf(select)).single()
                val outcome = writer.save(resumedStale, select)
                assertEquals(0, outcome.pending)
                assertTrue(outcome.placementFailed)
                assertEquals(replacement.id, remote.last())
                assertEquals(1, remote.count { it == replacement.id })
                assertNull(
                    database
                        .dao()
                        .playlistSongMaps(destination.id, 0)
                        .single { it.songId == replacement.id }
                        .setVideoId,
                )

                // Skipping a remotely saved copy must not consume the following occurrence.
                val repeated = a.copy(id = "kkkkkkkkkkk", title = "K")
                val duplicates = remoteOnly(repeated, repeat = true)
                val lastOnly = listOf(ReviewChoice(skipped = true), ReviewChoice(repeated))
                val addLast = writer.stageBatch(listOf(duplicates), listOf(lastOnly)).single()
                assertEquals(0, writer.save(addLast, lastOnly).pending)
                assertEquals(2, remote.count { it == repeated.id })
                val copies = database.dao().playlistSongMaps(destination.id, 0).filter { it.songId == repeated.id }
                assertEquals(setIds.takeLast(2), copies.map { it.setVideoId })
                assertTrue(writer.pending().isEmpty())

                // No selected rows means there won't be a save() call to repair the local copy.
                val only = a.copy(id = "lllllllllll", title = "L")
                val skip = listOf(listOf(ReviewChoice(skipped = true)))
                val accepted = remoteOnly(only, repeat = false)
                val token = setIds.removeAt(setIds.lastIndex)
                remote.removeAt(remote.lastIndex)
                setIds.add(0, token)
                remote.add(0, only.id)
                database.rejectMappingInserts {
                    assertFailsWith<Exception> { writer.stageBatch(listOf(accepted), skip) }
                }
                assertEquals(accepted.revision, reopened.pending().single().revision)
                writer.stageBatch(listOf(accepted), skip)
                assertEquals(
                    token,
                    database
                        .dao()
                        .playlistSongMaps(destination.id, 0)
                        .single { it.songId == only.id }
                        .setVideoId,
                )
                assertEquals(
                    token,
                    database
                        .dao()
                        .playlistSongMaps(destination.id, 0)
                        .first()
                        .setVideoId,
                )
                assertEquals(1, remote.count { it == only.id })
                assertTrue(writer.pending().isEmpty())

                suspend fun verifySyncedCopies() {
                    // A sync finished between review and confirmation.
                    val synced = a.copy(id = "mmmmmmmmmmm", title = "M")
                    val readyToSkip = remoteOnly(synced, repeat = false)
                    val manager = PlaylistImportManager(database, YouTubeRepository(tube))
                    manager.importVerbose(destination.name, listOf(synced), Destination.EXISTING(destination)).getOrThrow()
                    writer.stageBatch(listOf(readyToSkip), skip)
                    assertEquals(
                        setIds.last(),
                        database
                            .dao()
                            .playlistSongMaps(destination.id, 0)
                            .single { it.songId == synced.id }
                            .setVideoId,
                    )
                    assertEquals(1, remote.count { it == synced.id })
                    assertTrue(writer.pending().isEmpty())

                    // Two local copies lack their identities. Preserve a known copy between them.
                    val many = a.copy(id = "ooooooooooo", title = "O")
                    val skipMany = remoteOnly(many, repeat = false)
                    val receipt = setIds.last()
                    remote.addAll(remote.lastIndex, listOf(many.id, many.id))
                    setIds.addAll(setIds.lastIndex, listOf("earlier", "known"))
                    manager.importVerbose(destination.name, List(3) { many }, Destination.EXISTING(destination)).getOrThrow()
                    val dao = database.dao()
                    val before = dao.playlistSongMaps(destination.id, 0).filter { it.songId == many.id }
                    dao.recordImportedOccurrence(destination.id, before[1].id, many.id, "known")
                    writer.stageBatch(listOf(skipMany), skip)
                    val after = dao.playlistSongMaps(destination.id, 0).filter { it.songId == many.id }
                    assertEquals(before.map { it.id }, after.map { it.id })
                    assertEquals(listOf("earlier", "known", receipt), after.map { it.setVideoId })
                    assertEquals(3, remote.count { it == many.id })
                    assertTrue(writer.pending().isEmpty())
                }
                verifySyncedCopies()

                // Don't manufacture a copy if another client deleted it before confirmation.
                val removed = a.copy(id = "nnnnnnnnnnn", title = "N")
                val staleSkip = remoteOnly(removed, repeat = false)
                remote.removeAt(remote.lastIndex)
                setIds.removeAt(setIds.lastIndex)
                writer.stageBatch(listOf(staleSkip), skip)
                assertEquals(0, database.dao().checkInPlaylist(destination.id, removed.id))
                assertTrue(writer.pending().isEmpty())
            } finally {
                Settings.replaceSharedForTest(null)
                tube.close()
                client.close()
                database.close()
                Files.deleteIfExists(journal)
                Files.deleteIfExists(path)
            }
        }

    @Test
    fun completeSourceUsesOneServerCopy() =
        verifyCopy("STATUS_SUCCEEDED", copyApplied = true, reviewed = false, expectedCopies = 1, expectedAdds = 0)

    @Test
    fun rejectedCopyFallsBackToSongs() =
        verifyCopy("STATUS_FAILED", copyApplied = false, reviewed = false, expectedCopies = 1, expectedAdds = 2)

    @Test
    fun uncertainCopyReconcilesBeforeFallback() =
        verifyCopy("STATUS_FAILED", copyApplied = true, reviewed = false, expectedCopies = 1, expectedAdds = 0)

    @Test
    fun reviewedCopySendsOnlyApprovedRecordingsEvenIfTheSourceChanges() =
        verifyCopy("STATUS_SUCCEEDED", copyApplied = true, sourceSongs = listOf("other"), expectedCopies = 0, expectedAdds = 2)

    @Test
    fun reviewedBatchRefreshesPlaylistWhenFirstLocalInsertFails() =
        verifyCopy("STATUS_SUCCEEDED", copyApplied = true, rejectLocalInsert = true, expectedCopies = 0, expectedAdds = 2)

    @Test
    fun partialSourceSelectionUsesSongs() =
        verifyCopy("STATUS_SUCCEEDED", copyApplied = false, selectedCount = 1, expectedCopies = 0, expectedAdds = 1)

    @Test
    fun collectionsWithoutRemoteSourceUseSongs() =
        verifyCopy("STATUS_SUCCEEDED", copyApplied = false, sourceId = null, expectedCopies = 0, expectedAdds = 2)

    @Test
    fun duplicateSourceOccurrencesUseSongs() =
        verifyCopy(
            "STATUS_SUCCEEDED",
            copyApplied = false,
            sourceSongs = listOf("song-1", "song-2", "song-1"),
            expectedCopies = 0,
            expectedAdds = 2,
        )

    @Test
    fun existingDestinationOverlapUsesSongs() =
        verifyCopy(
            "STATUS_SUCCEEDED",
            copyApplied = false,
            existingSongs = listOf("song-1"),
            expectedCopies = 0,
            expectedAdds = 1,
        )

    private suspend fun MusicDatabase.rejectMappingInserts(block: suspend () -> Unit) {
        useWriterConnection { connection ->
            connection.usePrepared(
                "CREATE TRIGGER reject_mapping BEFORE INSERT ON playlist_song_map BEGIN SELECT RAISE(ABORT, 'test'); END",
            ) { it.step() }
        }
        try {
            block()
        } finally {
            useWriterConnection { connection ->
                connection.usePrepared("DROP TRIGGER reject_mapping") { it.step() }
            }
        }
    }

    private fun verifyCopy(
        copyStatus: String,
        copyApplied: Boolean,
        selectedCount: Int = 2,
        reviewed: Boolean = true,
        rejectLocalInsert: Boolean = false,
        sourceId: String? = "PLsource",
        sourceSongs: List<String> = listOf("song-1", "song-2"),
        existingSongs: List<String> = emptyList(),
        expectedCopies: Int,
        expectedAdds: Int,
    ) = runBlocking {
        val path = Files.createTempFile("playlist-copy", ".db")
        Files.deleteIfExists(path)
        val database = getDatabaseBuilder(path.toFile()).build()
        val journal = path.resolveSibling("${path.fileName}.json")
        val destinationSongs = existingSongs.toMutableList()
        var copies = 0
        var adds = 0
        var destinationReads = 0
        val client =
            HttpClient(
                MockEngine { request ->
                    val body = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
                    val actions = body["actions"]?.jsonArray
                    val response =
                        if (actions != null && actions.size > 1) {
                            for (action in actions) {
                                destinationSongs.add(
                                    action.jsonObject
                                        .getValue("addedVideoId")
                                        .jsonPrimitive.content,
                                )
                                adds++
                            }
                            """{"status":"STATUS_SUCCEEDED"}"""
                        } else if (actions != null) {
                            val action = actions.single().jsonObject
                            when (action["action"]?.jsonPrimitive?.content) {
                                "ACTION_ADD_PLAYLIST" -> {
                                    copies++
                                    if (copyApplied) destinationSongs.addAll(listOf("song-1", "song-2"))
                                    """{"status":"$copyStatus"}"""
                                }

                                "ACTION_ADD_VIDEO" -> {
                                    adds++
                                    destinationSongs.add(requireNotNull(action["addedVideoId"]).jsonPrimitive.content)
                                    """{"status":"STATUS_SUCCEEDED"}"""
                                }

                                else -> {
                                    error("Unexpected action: $action")
                                }
                            }
                        } else if (body["browseId"]?.jsonPrimitive?.content == "VLPLsource") {
                            playlist(sourceSongs)
                        } else {
                            destinationReads++
                            playlist(destinationSongs, "Destination")
                        }
                    respond(response, headers = headersOf(HttpHeaders.ContentType, "application/json"))
                },
            ) { install(ContentNegotiation) { json() } }
        val tube = InnerTube(client, retryDelay = {}).apply { cookie = "SAPISID=test" }
        Settings.replaceSharedForTest(Settings(MapSettings()))
        try {
            val repository = YouTubeRepository(tube)
            val writer = ReviewWriter(database, repository, journal.toFile())
            val destination = PlaylistEntity(id = "local-cache", name = "Destination", browseId = "PLdestination", isEditable = true)
            database.dao().insert(destination.copy(name = "Renamed during matching"))
            val songs = (1..selectedCount).map { SongItem("song-$it", "Song $it", null, emptyList(), null) }
            val source =
                ReviewPlaylist(
                    "Copy",
                    songs.map { CsvTrack(it.title, "", it.id) },
                    Destination.EXISTING(destination),
                    null,
                    sourceYouTubePlaylistId = sourceId,
                )
            val choices = songs.map { ReviewChoice(it) }
            val imported =
                if (reviewed) {
                    val staged = writer.stageBatch(listOf(source), listOf(choices)).single()
                    if (rejectLocalInsert) {
                        database.rejectMappingInserts {
                            withTimeout(10_000) {
                                val refresh =
                                    async(start = CoroutineStart.UNDISPATCHED) {
                                        PlaylistChanges.flow.first {
                                            it ==
                                                destination.browseId
                                        }
                                    }
                                val failed = writer.save(staged, choices)
                                assertEquals(0, failed.imported)
                                assertEquals(selectedCount, failed.pending)
                                assertEquals(expectedCopies, copies)
                                assertEquals(expectedAdds, adds)
                                assertEquals(songs.map { it.id }, destinationSongs)
                                assertTrue(database.dao().playlistSongMaps(destination.id, 0).isEmpty())
                                assertEquals(destination.browseId, refresh.await())
                            }
                        }
                        return@runBlocking
                    }
                    val result = writer.save(staged, choices)
                    assertNull(result.error)
                    assertEquals(0, result.pending)
                    result.imported
                } else {
                    PlaylistImportManager(database, repository)
                        .importVerbose(source.name, songs, source.destination, sourceYouTubePlaylistId = sourceId)
                        .getOrThrow()
                        .importedSongCount
                }
            assertEquals("Renamed during matching", database.dao().findPlaylistEntity(destination.id)?.name)
            assertEquals(selectedCount, imported)
            assertEquals(expectedCopies, copies)
            assertEquals(expectedAdds, adds)
            assertEquals(songs.map { it.id }, destinationSongs)
            assertEquals(if (copyStatus == "STATUS_FAILED" && copies > 0) 2 else 1, destinationReads)
            assertEquals(selectedCount, database.dao().playlistSongMaps(destination.id, 0).size)
            if (existingSongs.isNotEmpty()) {
                // Another client changed the synced playlist since the last local write.
                val manager = PlaylistImportManager(database, repository)
                assertEquals(destinationSongs.toSet(), manager.existingRecordingIds(source))
                destinationSongs.clear()
                destinationSongs.add("remote-only")
                assertEquals(setOf("remote-only"), manager.existingRecordingIds(source))
            }
        } finally {
            Files.deleteIfExists(journal)
            Settings.replaceSharedForTest(null)
            tube.close()
            client.close()
            database.close()
            Files.deleteIfExists(path)
        }
    }

    private fun playlist(
        ids: List<String>,
        title: String? = null,
    ): String {
        val rows =
            ids.joinToString(",") { id ->
                """{"musicResponsiveListItemRenderer":{
              "flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"$id"}]}}}],
              "playlistItemData":{"videoId":"$id"}
            }}"""
            }
        val header = title?.let { """"header":{"musicDetailHeaderRenderer":{"title":{"runs":[{"text":"$it"}]}}},""" }.orEmpty()
        return """{$header"contents":{"sectionListRenderer":{"contents":[{"musicPlaylistShelfRenderer":{"contents":[$rows]}}]}}}"""
    }
}
