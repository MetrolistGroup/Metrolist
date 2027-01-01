package com.metrolist.shared.db

import com.metrolist.innertubex.InnerTube
import com.metrolist.shared.api.MissingBrowseContinuationException
import com.metrolist.shared.api.PlaylistNotFoundException
import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.auth.YouTubeSyncState
import com.metrolist.shared.db.entities.PlaylistEntity
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playlist.LibraryDeletionTracker
import com.metrolist.shared.playlist.appendPlaylistSongs
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.loadLikedSongPages
import com.metrolist.shared.storage.DownloadedPlaylists
import com.metrolist.shared.youtube.playback.PlaybackNetworkState
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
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
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.datetime.LocalDateTime
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlaylistMembershipRepairTest {
    private lateinit var path: Path
    private lateinit var database: MusicDatabase
    private lateinit var client: HttpClient
    private lateinit var repository: YouTubeRepository
    private lateinit var previousNetwork: PlaybackNetworkState
    private val requests = mutableListOf<String>()
    private var missingPages = 0
    private var secondSongId = "song"
    private var relatedCursor = ""
    private var inlineCursors = false
    private var failContinuation = false
    private var missingHeaders = emptySet<String>()
    private var notFound = emptySet<String>()
    private var beforeResponse: suspend (String) -> Unit = {}

    @BeforeTest
    fun setUp() {
        Settings.replaceSharedForTest(Settings(MapSettings()))
        YouTubeSyncState.clear()
        LibraryDeletionTracker.clear()
        previousNetwork = PlaybackNetworkStateStore.current
        PlaybackNetworkStateStore.publish(previousNetwork.copy(connected = true))
        path = Files.createTempFile("playlist-membership-repair", ".db")
        Files.delete(path)
        database = getDesktopDatabaseBuilder(path.toFile()).build()
        client =
            HttpClient(
                MockEngine { request ->
                    val payload = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
                    val continuation = payload["continuation"]?.jsonPrimitive?.content
                    val key = continuation ?: payload["browseId"]!!.jsonPrimitive.content
                    requests += key
                    beforeResponse(key)
                    val visitor = request.headers["X-Goog-Visitor-Id"]
                    val body =
                        if (continuation == "related") {
                            if (inlineCursors) assertEquals("first-visitor", visitor)
                            """{"responseContext":{},"trackingParams":"fixture"}"""
                        } else if (continuation != null && missingPages > 0) {
                            missingPages--
                            """{"responseContext":{},"trackingParams":"fixture","microformat":{}}"""
                        } else if (key in missingHeaders) {
                            """{"microformat":{"microformatDataRenderer":{"title":"Playlist"}}}"""
                        } else if (inlineCursors && key == "VLLM") {
                            """{"responseContext":{"visitorData":"first-visitor"},"contents":{"sectionListRenderer":{"contents":[
                                {"musicPlaylistShelfRenderer":{"contents":[${row("first")},${cursor("next")}]}},
                                ${cursor("related")}
                            ]}}}"""
                        } else if (inlineCursors && continuation == "next") {
                            """{"responseContext":{"visitorData":"next-visitor"},"continuationContents":{"musicPlaylistShelfContinuation":{"contents":[
                                ${row("second", "other")},${cursor("last")}
                            ]}}}"""
                        } else if ((continuation == "last" || continuation == "end") && visitor != "next-visitor") {
                            """{"responseContext":{},"trackingParams":"fixture"}"""
                        } else if (continuation == "last") {
                            """{"continuationContents":{"musicPlaylistShelfContinuation":{"contents":[
                                ${row("third", "last")},${cursor("end")}
                            ]}}}"""
                        } else if (continuation == "end") {
                            """{"continuationContents":{"musicPlaylistShelfContinuation":{"contents":[]}}}"""
                        } else if (continuation == null) {
                            """{"header":{"musicDetailHeaderRenderer":{"title":{"simpleText":"Playlist"}}},"contents":{"sectionListRenderer":{"contents":[{"musicPlaylistShelfRenderer":{"contents":[${row(
                                "first",
                            )}],"continuations":[{"nextContinuationData":{"continuation":"next"}}]}}]$relatedCursor}}}"""
                        } else {
                            """{"continuationContents":{"musicPlaylistShelfContinuation":{"contents":[${row("second", secondSongId)}]}}}"""
                        }
                    respond(
                        body,
                        when {
                            key in notFound -> HttpStatusCode.NotFound
                            continuation != null && failContinuation -> HttpStatusCode.BadRequest
                            else -> HttpStatusCode.OK
                        },
                        headersOf(HttpHeaders.ContentType, "application/json"),
                    )
                },
            ) { install(ContentNegotiation) { json(Json { ignoreUnknownKeys = true }) } }
        repository = YouTubeRepository(InnerTube(client, retryDelay = {}), databaseProvider = { database })
    }

    @AfterTest
    fun tearDown() {
        client.close()
        database.close()
        Files.deleteIfExists(path)
        LibraryDeletionTracker.clear()
        PlaybackNetworkStateStore.publish(previousNetwork)
        YouTubeSyncState.clear()
        Settings.replaceSharedForTest(null)
    }

    @Test
    fun repairsMissingAndPartialMembershipOnceWithoutOpeningPlaylists() =
        runBlocking {
            val missing = PlaylistItem("VLPLmissing", "Missing", null, songCount = "2")
            val partial = PlaylistItem("PLpartial", "Partial", null, songCount = "2")
            val unknown = PlaylistItem("PLunknown", "Unknown count", null)
            val playlists = listOf(missing, partial, unknown)
            database.cacheRemotePlaylist(partial.id, partial, listOf(song()))
            database.syncRemotePlaylists(playlists)
            assertEquals(emptyList(), database.dao().downloadedCollectionKeys(listOf("song")).first())

            database.repairRemotePlaylistMembership(repository, playlists + missing.copy(id = "PLmissing")) { true }

            assertEquals(listOf("VLPLmissing", "next", "VLPLpartial", "next", "VLPLunknown", "next"), requests)
            for (playlist in playlists) {
                val entity = database.dao().findPlaylistEntity(playlist.id)!!
                assertEquals(2, entity.remoteSongCount)
                assertEquals(
                    listOf("first", "second"),
                    database
                        .dao()
                        .playlistSongs(entity.id)
                        .first()
                        .map { it.map.setVideoId },
                )
            }
            assertEquals(
                setOf("playlist:PLmissing", "playlist:PLpartial", "playlist:PLunknown"),
                database
                    .dao()
                    .downloadedCollectionKeys(listOf("song"))
                    .first()
                    .toSet(),
            )
            database.repairRemotePlaylistMembership(repository, playlists) { true }
            assertEquals(6, requests.size)
        }

    @Test
    fun skipsLocalDeletedAndCompletelyCachedPlaylists() =
        runBlocking {
            val items = listOf("PLlocal", "PLdeleted", "PLcomplete", "PLempty").map { PlaylistItem(it, it, null) }
            database.dao().insert(PlaylistEntity(id = "PLlocal", name = "Local", browseId = "PLlocal", isLocal = true))
            database.syncRemotePlaylists(items.drop(1))
            LibraryDeletionTracker.trackDeletedPlaylist("PLdeleted")
            database.cacheRemotePlaylist("PLcomplete", items[2], listOf(song(), song().copy(playlistSetVideoId = "second")))
            database.syncRemotePlaylists(listOf(items[2].copy(songCount = "1")))
            database.cacheRemotePlaylist("PLempty", items[3], emptyList())

            database.repairRemotePlaylistMembership(repository, items) { true }

            assertTrue(requests.isEmpty())
            assertEquals(0, database.dao().localPlaylistSongCount("PLlocal"))
        }

    @Test
    fun revalidatesStaleCachedMembershipWhenLibraryCountIsMissing() =
        runBlocking {
            val item = PlaylistItem("PLstale", "Stale", null)
            val sameCount = PlaylistItem("PLsamecount", "Same count", null)
            val empty = PlaylistItem("PLempty", "Empty", null)
            val playlists = listOf(item, sameCount, empty)
            database.cacheRemotePlaylist(item.id, item, listOf(song()))
            database.cacheRemotePlaylist(
                sameCount.id,
                sameCount,
                listOf(song(), song().copy(id = "removed", playlistSetVideoId = "removed")),
            )
            database.cacheRemotePlaylist(empty.id, empty, emptyList())
            for (playlist in playlists) {
                val entity = database.dao().findPlaylistEntity(playlist.id)!!
                database.dao().update(entity.copy(lastUpdateTime = LocalDateTime(2000, 1, 1, 0, 0)))
            }
            database.syncRemotePlaylists(playlists)
            assertEquals(1, database.dao().findPlaylistEntity(item.id)!!.remoteSongCount)
            assertEquals(2, database.dao().findPlaylistEntity(sameCount.id)!!.remoteSongCount)
            assertEquals(0, database.dao().findPlaylistEntity(empty.id)!!.remoteSongCount)

            database.repairRemotePlaylistMembership(repository, playlists, playlists.map { it.id }.toSet()) { true }

            for (playlist in playlists) {
                val mappings =
                    database
                        .dao()
                        .playlistSongs(playlist.id)
                        .first()
                        .map { it.map }
                assertEquals(listOf("first", "second"), mappings.map { it.setVideoId })
                assertEquals(listOf("song", "song"), mappings.map { it.songId })
                assertEquals(2, database.dao().findPlaylistEntity(playlist.id)!!.remoteSongCount)
            }
        }

    @Test
    fun revalidatesEqualCountsAndMissingOccurrenceIdentifiersWithoutOpeningPlaylist() =
        runBlocking {
            val item = PlaylistItem("PLequal", "Equal", null, isEditable = true)
            database.cacheRemotePlaylist(
                item.id,
                item,
                listOf(song().copy(playlistSetVideoId = null), song().copy(id = "removed", playlistSetVideoId = "removed")),
            )
            database.syncRemotePlaylists(listOf(item.copy(songCount = "2")))

            database.repairRemotePlaylistMembership(repository, listOf(item), setOf(item.id)) { true }

            val mappings =
                database
                    .dao()
                    .playlistSongs(item.id)
                    .first()
                    .map { it.map }
            assertEquals(listOf("first", "second"), mappings.map { it.setVideoId })
            assertEquals(listOf("song", "song"), mappings.map { it.songId })
        }

    @Test
    fun cachedRevalidationPreservesPendingAddsAndPriorAccountMembership() =
        runBlocking {
            val pending = PlaylistItem("PLpending", "Pending", null, isEditable = true)
            val other = PlaylistItem("PLother", "Other account", null)
            for (item in listOf(pending, other)) {
                database.cacheRemotePlaylist(item.id, item, listOf(song()))
            }
            appendPlaylistSongs(database, pending.id, listOf(song()), "account")
            for (item in listOf(pending, other)) {
                val entity = database.dao().findPlaylistEntity(item.id)!!
                database.dao().update(entity.copy(lastUpdateTime = LocalDateTime(2000, 1, 1, 0, 0)))
            }
            val pendingBefore =
                database
                    .dao()
                    .playlistSongs(pending.id)
                    .first()
                    .map { it.map }
            val otherBefore =
                database
                    .dao()
                    .playlistSongs(other.id)
                    .first()
                    .map { it.map }

            database.repairRemotePlaylistMembership(repository, listOf(pending, other), setOf(pending.id)) { true }

            assertEquals(
                pendingBefore,
                database
                    .dao()
                    .playlistSongs(pending.id)
                    .first()
                    .map { it.map },
            )
            assertEquals(
                otherBefore,
                database
                    .dao()
                    .playlistSongs(other.id)
                    .first()
                    .map { it.map },
            )
        }

    @Test
    fun likedSongsResumeAtTheMissingPageAndRejectAnIncompleteList() =
        runBlocking<Unit> {
            secondSongId = "other"
            missingPages = 3
            // The first page becomes unavailable once YouTube issues the continuation.
            beforeResponse = { if (it == "next") missingHeaders = setOf("VLLM") }
            val songs = loadLikedSongPages(repository) {}
            assertEquals(listOf("song", "other"), songs?.map(SongItem::id))

            beforeResponse = {}
            missingHeaders = emptySet()
            missingPages = 10
            assertFailsWith<MissingBrowseContinuationException> { loadLikedSongPages(repository) {} }
        }

    @Test
    fun metadataOnlyPagesCannotReplaceCompleteMembership() =
        runBlocking {
            val item = PlaylistItem("PLpaged", "Paged", null, songCount = "2")
            database.syncRemotePlaylists(listOf(item))
            val id = database.dao().findPlaylistEntity(item.id)!!.id
            missingPages = 2
            database.repairRemotePlaylistMembership(repository, listOf(item)) { true }
            assertEquals(2, database.dao().localPlaylistSongCount(id))

            missingHeaders = setOf("VLPLpaged")
            assertFailsWith<IllegalStateException> { database.refreshStoredPlaylist(repository, id) }
            assertEquals(2, database.dao().localPlaylistSongCount(id))

            missingHeaders = emptySet()
            missingPages = 10
            val changed = item.copy(songCount = "3")
            database.syncRemotePlaylists(listOf(changed))
            database.repairRemotePlaylistMembership(repository, listOf(changed)) { true }
            assertEquals(2, database.dao().localPlaylistSongCount(id))
            assertTrue("playlist-membership" in YouTubeSyncState.failures.value)
        }

    @Test
    fun emptyRelatedContentDoesNotFailPlaylistReads() =
        runBlocking<Unit> {
            relatedCursor = ""","continuations":[{"nextContinuationData":{"continuation":"related"}}]"""
            assertEquals(setOf("song"), repository.playlistSongIds("PLrelated", allowOfflineFallback = false))
            assertFalse(repository.playlistContainsSong("PLrelated", "absent", allowOfflineFallback = false))

            missingPages = 10
            assertFailsWith<IllegalStateException> {
                repository.playlistSongIds("PLrelated", allowOfflineFallback = false, refresh = true)
            }
        }

    @Test
    fun likedSongsKeepSeparateVisitorsForTracksAndAnEmptyRelatedSection() =
        runBlocking<Unit> {
            inlineCursors = true
            assertEquals(listOf("song", "other", "last"), loadLikedSongPages(repository) {}?.map(SongItem::id))

            beforeResponse = { if (it == "last") missingPages = 1 }
            assertFailsWith<MissingBrowseContinuationException> { loadLikedSongPages(repository) {} }
        }

    @Test
    fun failedContinuationPreservesMembershipAndDoesNotStopOtherRepairs() =
        runBlocking {
            val failed = PlaylistItem("PLfailed", "Failed", null, songCount = "2")
            val next = PlaylistItem("PLnext", "Next", null, songCount = "2")
            database.cacheRemotePlaylist(failed.id, failed, listOf(song()))
            database.syncRemotePlaylists(listOf(failed, next))
            val original = database.dao().findPlaylistEntity(failed.id)
            beforeResponse = { key -> if (key != "next") failContinuation = key == "VLPLfailed" }

            database.repairRemotePlaylistMembership(repository, listOf(failed, next)) { true }

            assertEquals(original, database.dao().findPlaylistEntity(failed.id))
            assertEquals(1, database.dao().localPlaylistSongCount(failed.id))
            assertEquals(listOf("playlist:PLnext"), database.dao().downloadedCollectionKeys(listOf("song")).first())
            beforeResponse = {}
            failContinuation = false
            database.syncRemotePlaylists(listOf(failed.copy(songCount = "1")))
            database.repairRemotePlaylistMembership(repository, listOf(next), setOf(next.id)) { true }
            database.repairRemotePlaylistMembership(repository, listOf(failed, next), setOf(failed.id, next.id)) { true }
            assertEquals(2, database.dao().localPlaylistSongCount(failed.id))
            assertEquals(listOf("VLPLfailed", "next", "VLPLnext", "next", "VLPLfailed", "next"), requests)
        }

    @Test
    fun unrecoverableCachedPlaylistsDoNotStarveOtherMemberships() =
        runBlocking {
            val playlists = (1..4).map { PlaylistItem("PLstale$it", "Stale $it", null) }
            for ((day, playlist) in playlists.withIndex()) {
                database.cacheRemotePlaylist(playlist.id, playlist, listOf(song()))
                val entity = database.dao().findPlaylistEntity(playlist.id)!!
                database.dao().update(entity.copy(lastUpdateTime = LocalDateTime(2000, 1, day + 1, 0, 0)))
            }
            val failures = playlists.dropLast(1)
            val healthy = playlists.last()
            missingHeaders = failures.mapTo(mutableSetOf()) { "VL${it.id}" }
            val before = failures.associate { it.id to database.dao().findPlaylistEntity(it.id) }
            val remoteIds = playlists.mapTo(mutableSetOf()) { it.id }

            repeat(2) {
                database.repairRemotePlaylistMembership(repository, playlists, remoteIds) { true }
            }

            val membership =
                database
                    .dao()
                    .playlistSongs(healthy.id)
                    .first()
                    .map { it.map.setVideoId }
            assertEquals(listOf("first", "second"), membership)
            for (playlist in failures) {
                assertEquals(before[playlist.id], database.dao().findPlaylistEntity(playlist.id))
                assertEquals(1, database.dao().localPlaylistSongCount(playlist.id))
            }
        }

    @Test
    fun deletionDuringFetchDoesNotRestoreThePlaylist() =
        runBlocking {
            val item = PlaylistItem("PLremoved", "Removed", null, songCount = "2")
            database.syncRemotePlaylists(listOf(item))
            beforeResponse = { key ->
                if (key == "next") database.dao().deletePlaylistById(item.id)
            }

            database.repairRemotePlaylistMembership(repository, listOf(item)) { true }

            assertEquals(listOf("VLPLremoved", "next"), requests)
            assertNull(database.dao().findPlaylistEntity(item.id))
        }

    @Test
    fun offlineAccountChangeAndCancellationNeverReplaceMembership() =
        runBlocking {
            val item = PlaylistItem("PLsaved", "Saved", null, songCount = "2")
            database.cacheRemotePlaylist(item.id, item, listOf(song()))
            database.syncRemotePlaylists(listOf(item))
            database.dao().updateDownloadedInfo("song", true, null)
            val original = database.dao().findPlaylistEntity(item.id)
            PlaybackNetworkStateStore.publish(previousNetwork.copy(connected = false))
            database.repairRemotePlaylistMembership(repository, listOf(item)) { true }
            assertTrue(requests.isEmpty())
            assertEquals(original, database.dao().findPlaylistEntity(item.id))

            PlaybackNetworkStateStore.publish(previousNetwork.copy(connected = true))
            var current = true
            beforeResponse = { current = false }
            database.repairRemotePlaylistMembership(repository, listOf(item)) { current }
            assertFalse(current)
            assertEquals(original, database.dao().findPlaylistEntity(item.id))

            beforeResponse = { throw CancellationException("Cancelled repair") }
            assertFailsWith<CancellationException> {
                database.repairRemotePlaylistMembership(repository, listOf(item)) { true }
            }
            assertEquals(original, database.dao().findPlaylistEntity(item.id))
            assertEquals(1, database.dao().localPlaylistSongCount(item.id))
        }

    @Test
    fun mixFromPreviousAccountCannotReplaceStoredMembership() =
        runBlocking {
            val id = "RDTMAKtest"
            val item = PlaylistItem(id, "Mix", null)
            val storedSong = song().copy(id = "stored")
            database.cacheRemotePlaylist(id, item, listOf(storedSong))
            val original = database.dao().findPlaylistEntity(id)
            val tube = InnerTube(client, retryDelay = {})
            val mixRepository = YouTubeRepository(tube, databaseProvider = { database })

            assertFailsWith<CancellationException> {
                database.loadAndCachePlaylistPage(mixRepository, id) {
                    tube.cookie = "SAPISID=other-account"
                }
            }

            assertEquals(original, database.dao().findPlaylistEntity(id))
            assertEquals(
                listOf(storedSong.id),
                database
                    .dao()
                    .playlistSongs(id)
                    .first()
                    .map { it.song.id },
            )
        }

    @Test
    fun cachedNotFoundDuringFetchDoesNotDiscardAcceptedPendingAdd() =
        runBlocking {
            val item = stalePlaylist("PLpendingDuringFetch")
            val local = song().copy(id = "local-pending")
            repository.setCookie("SAPISID=test")
            notFound = setOf("VL${item.id}")
            var appended = false
            beforeResponse = { key ->
                if (key in notFound && !appended) {
                    appended = true
                    appendPlaylistSongs(database, item.id, listOf(local), "account")
                }
            }

            database.repairRemotePlaylistMembership(repository, listOf(item), setOf(item.id)) { true }

            assertTrue(appended)
            assertFalse(LibraryDeletionTracker.isDeleted(item))
            val mappings =
                database
                    .dao()
                    .playlistSongs(item.id)
                    .first()
                    .map { it.map }
            assertEquals(listOf("song", local.id), mappings.map { it.songId })
            assertEquals("account", mappings.last().pendingAccountKey)
        }

    @Test
    fun explicitPlaylistReadStillRetiresNotFoundPlaylist() =
        runBlocking {
            val item = stalePlaylist("PLexplicitNotFound")
            repository.setCookie("SAPISID=test")
            notFound = setOf("VL${item.id}")

            assertFailsWith<PlaylistNotFoundException> {
                repository.getPlaylistPageData(item.id, applyContentFilters = false)
            }

            assertTrue(LibraryDeletionTracker.isDeleted(item))
            assertNull(database.dao().findPlaylistEntity(item.id))
        }

    @Test
    fun rotatingSuccessfulBatchDoesNotAcknowledgeUnresolvedFailures() =
        runBlocking {
            val playlists = (1..6).map { stalePlaylist("PLrotate$it", it) }
            val failIds = playlists.take(3).mapTo(mutableSetOf()) { "VL${it.id}" }
            val remoteIds = playlists.mapTo(mutableSetOf()) { it.id }
            beforeResponse = { key -> if (key != "next") failContinuation = key in failIds }

            database.repairRemotePlaylistMembership(repository, playlists, remoteIds) { true }
            assertTrue("playlist-membership" in YouTubeSyncState.failures.value)
            YouTubeSyncState.succeeded("playlist-membership") // Simulates consuming the retry notification.
            database.repairRemotePlaylistMembership(repository, playlists, remoteIds) { true }
            assertTrue("playlist-membership" in YouTubeSyncState.failures.value)

            beforeResponse = {}
            failContinuation = false
            database.repairRemotePlaylistMembership(repository, playlists, remoteIds) { true }
            assertFalse("playlist-membership" in YouTubeSyncState.failures.value)
            for (item in playlists) assertEquals(2, database.dao().localPlaylistSongCount(item.id))
        }

    @Test
    fun offlineRepairDoesNotAcknowledgeUnresolvedFailure() =
        runBlocking {
            val item = stalePlaylist("PLoffline")
            database.dao().updateDownloadedInfo("song", true, null)
            failContinuation = true
            database.repairRemotePlaylistMembership(repository, listOf(item), setOf(item.id)) { true }
            assertTrue("playlist-membership" in YouTubeSyncState.failures.value)
            YouTubeSyncState.succeeded("playlist-membership")
            PlaybackNetworkStateStore.publish(previousNetwork.copy(connected = false))

            database.repairRemotePlaylistMembership(repository, listOf(item), setOf(item.id)) { true }

            assertTrue("playlist-membership" in YouTubeSyncState.failures.value)
        }

    @Test
    fun missingCountProbeDoesNotRetirePendingMembership() =
        runBlocking {
            val item = stalePlaylist("PLcountProbe")
            repository.setCookie("SAPISID=test")
            appendPlaylistSongs(database, item.id, listOf(song().copy(id = "pending-count")), "account")
            notFound = setOf("VL${item.id}")
            repository.resolveMissingPlaylistCounts(listOf(item))
            assertFalse(LibraryDeletionTracker.isDeleted(item))
            assertTrue(database.dao().hasPendingPlaylistAdds(item.id))
        }

    @Test
    fun automaticDownloadReadDoesNotRetirePendingMembership() =
        runBlocking {
            val item = stalePlaylist("PLdownloadObserver")
            repository.setCookie("SAPISID=test")
            Settings.shared.autoDownloadPlaylistAdditions = true
            DownloadedPlaylists.track(item.id)
            try {
                val subscription = DownloadedPlaylists.subscription(item.id)!!
                notFound = setOf("VL${item.id}")
                beforeResponse = { appendPlaylistSongs(database, item.id, listOf(song().copy(id = "pending-download")), "account") }
                assertFailsWith<PlaylistNotFoundException> {
                    DownloadedPlaylists.songs(item.id, database, repository, subscription)
                }
                assertFalse(LibraryDeletionTracker.isDeleted(item))
                assertTrue(database.dao().hasPendingPlaylistAdds(item.id))
            } finally {
                DownloadedPlaylists.stop(item.id)
            }
        }

    @Test
    fun membershipRetryUsesCurrentSessionAfterRefreshGenerationChanges() =
        runBlocking {
            val item = stalePlaylist("PLretryGeneration")
            repository.setCookie("SAPISID=test")
            failContinuation = true
            var generationCurrent = true
            database.repairRemotePlaylistMembership(
                repository,
                listOf(item),
                setOf(item.id),
                retryCurrentSession = {
                    database.repairRemotePlaylistMembership(repository, listOf(item), setOf(item.id)) { true }
                },
            ) { generationCurrent }
            val failure = YouTubeSyncState.failures.value.getValue("playlist-membership")
            generationCurrent = false
            failContinuation = false
            failure.retry()
            assertEquals(2, database.dao().localPlaylistSongCount(item.id))
            assertFalse("playlist-membership" in YouTubeSyncState.failures.value)
            val repaired = database.dao().findPlaylistEntity(item.id)!!
            database.dao().update(repaired.copy(lastUpdateTime = LocalDateTime(2000, 1, 1, 0, 0)))
            repository.setCookie("SAPISID=other-account")
            notFound = setOf("VL${item.id}")
            failure.retry()
            assertEquals(2, database.dao().localPlaylistSongCount(item.id))
            assertFalse("playlist-membership" in YouTubeSyncState.failures.value)
        }

    @Test
    fun confirmedRemovalCanClearUnresolvedMembership() =
        runBlocking {
            val item = stalePlaylist("PLconfirmedRemoval")
            failContinuation = true
            database.repairRemotePlaylistMembership(repository, listOf(item), setOf(item.id)) { true }
            assertTrue("playlist-membership" in YouTubeSyncState.failures.value)
            database.repairRemotePlaylistMembership(
                repository,
                listOf(item),
                emptySet(),
                remotePlaylistIdsComplete = true,
            ) { true }
            assertFalse("playlist-membership" in YouTubeSyncState.failures.value)
        }

    private suspend fun stalePlaylist(
        id: String,
        day: Int = 1,
    ): PlaylistItem {
        val item = PlaylistItem(id, id, null, isEditable = true)
        database.cacheRemotePlaylist(id, item, listOf(song()))
        val entity = database.dao().findPlaylistEntity(id)!!
        database.dao().update(entity.copy(lastUpdateTime = LocalDateTime(2000, 1, day, 0, 0)))
        return item
    }

    private fun song() = SongItem("song", "Song", null, emptyList(), null, playlistSetVideoId = "first")

    private fun cursor(token: String) =
        """{"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"$token"}}}}"""

    private fun row(
        occurrence: String,
        videoId: String = "song",
    ) =
        """{"musicResponsiveListItemRenderer":{"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Song"}]}}}],"playlistItemData":{"videoId":"$videoId","playlistSetVideoId":"$occurrence"}}}"""
}
