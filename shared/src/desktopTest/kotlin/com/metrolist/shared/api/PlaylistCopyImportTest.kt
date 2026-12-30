package com.metrolist.shared.api

import com.metrolist.innertubex.InnerTube
import com.metrolist.shared.db.OfflineSongAvailability
import com.metrolist.shared.db.entities.PlaylistEntity
import com.metrolist.shared.db.entities.PlaylistSongMap
import com.metrolist.shared.db.getDatabaseBuilder
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YouTubeRequestError
import com.metrolist.shared.model.toEntity
import com.metrolist.shared.playlistimport.ImportErrorKey
import com.metrolist.shared.playlistimport.ImportException
import com.metrolist.shared.playlistimport.ImportLookups
import com.metrolist.shared.playlistimport.ImportMatchCache
import com.metrolist.shared.playlistimport.ImportPlaylistSelection
import com.metrolist.shared.playlistimport.ImportSongSelection
import com.metrolist.shared.playlistimport.ImportSourceType
import com.metrolist.shared.playlistimport.ImportedPlaylistData
import com.metrolist.shared.playlistimport.PlaylistImportFallbackTitles
import com.metrolist.shared.playlistimport.PlaylistImportManager
import com.metrolist.shared.playlistimport.PlaylistImportManager.CsvTrack
import com.metrolist.shared.playlistimport.PlaylistImportManager.Destination
import com.metrolist.shared.playlistimport.PlaylistImportManager.Resolution
import com.metrolist.shared.playlistimport.PlaylistImportManager.TrackResolution
import com.metrolist.shared.playlistimport.SearchLimits
import com.metrolist.shared.playlistimport.UnifiedPlaylistImporter
import com.metrolist.shared.playlistimport.UnmatchedSongReview
import com.metrolist.shared.playlistimport.importPlaylistBatch
import com.metrolist.shared.playlistimport.withoutRepeats
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.spotifyimport.SpotifyImportManager.ImportTrack
import com.metrolist.shared.spotifyimport.SpotifyImportManager.LoadedPlaylist
import com.metrolist.shared.youtube.playback.ExtractionCooldownEngine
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
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds

class PlaylistCopyImportTest {
    @Test
    fun interruptedImportReusesMatchesAfterRestartAndFinishesOnlyPendingRows() =
        runBlocking {
            val path = Files.createTempFile("resume-import", ".db")
            Files.deleteIfExists(path)
            val database = getDatabaseBuilder(path.toFile()).build()
            val network = PlaybackNetworkStateStore.current
            val store = MapSettings()
            val requests = ConcurrentLinkedQueue<Int>()
            val limited = AtomicBoolean(false)

            fun recording(number: Int) = "v" + number.toString().padStart(10, '0')
            val client =
                HttpClient(
                    ExtractionCooldownEngine(
                        MockEngine { request ->
                            val body = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
                            val query = body.getValue("query").jsonPrimitive.content
                            val number = query.substringAfterLast(" ").toInt()
                            requests.add(number)
                            if (limited.get()) return@MockEngine respond("", HttpStatusCode.TooManyRequests)
                            respond(
                                playlist(listOf(recording(number)), songTitle = query),
                                headers = headersOf(HttpHeaders.ContentType, "application/json"),
                            )
                        },
                    ),
                ) { install(ContentNegotiation) { json() } }
            val tube = InnerTube(client, retryDelay = {})
            Settings.replaceSharedForTest(Settings(store))
            try {
                val repository = YouTubeRepository(tube)
                val destination = PlaylistImportManager.Destination.NewLocal
                val tracks = (1..103).map { CsvTrack("Track $it", "", null) }

                fun manager() =
                    PlaylistImportManager(
                        database,
                        repository,
                        ImportLookups(text = SearchLimits(pauses = listOf(250.milliseconds, 500.milliseconds))),
                    )

                val first = manager().resolveImportTracks(tracks.take(25), destination, null, reviewUnmatched = true)
                assertEquals(25, first.matches.size)
                // Recreate the settings and all in-memory lookups before the playlist has been saved.
                Settings.replaceSharedForTest(Settings(store))
                requests.clear()
                limited.set(true)
                withTimeout(20_000) {
                    val opened = CompletableDeferred<UnmatchedSongReview>()
                    val pending =
                        async {
                            UnifiedPlaylistImporter
                                .executeImport(manager(), "Resume", tracks, destination, reviewUnmatched = true) {
                                    if (it is UnmatchedSongReview) {
                                        PlaybackNetworkStateStore.publish(network.copy(connected = false))
                                        it.visible = false
                                        opened.complete(it)
                                    }
                                }.getOrThrow()
                        }
                    val review = opened.await()
                    assertTrue(requests.isNotEmpty() && requests.all { it > 25 })
                    val recovery = checkNotNull(review.retryJob)
                    review.choose(25, SongItem("replacement", "Selected", null, emptyList(), null))
                    review.checked = review.checked - 26
                    requests.clear()
                    limited.set(false)
                    PlaybackNetworkStateStore.publish(network)
                    recovery.join()
                    // A stale bulk toggle may arrive just after the last retry finished.
                    review.selectForRetry((25..102).toList(), false)
                    assertEquals((28..103).toList(), requests.toList())
                    assertNull(database.dao().findPlaylistByName("Resume"))
                    review.confirm()
                    val result = pending.await()
                    assertEquals(102, result.importedTracks)
                    assertTrue(!result.searchLimited && result.unresolvedTracks.isEmpty())
                    val saved = checkNotNull(database.dao().findPlaylistByName("Resume"))
                    assertEquals(
                        (1..25).map(::recording) + "replacement" + (28..103).map(::recording),
                        database.dao().playlistSongMaps(saved.id, 0).map { it.songId },
                    )
                }
            } finally {
                PlaybackNetworkStateStore.publish(network)
                Settings.replaceSharedForTest(null)
                tube.close()
                client.close()
                database.close()
                Files.deleteIfExists(path)
            }
        }

    @Test
    fun savedMatchesRespectSourceAccountAndExpiryAndIgnoreBrokenData() =
        runTest {
            val settings = Settings(MapSettings())
            Settings.replaceSharedForTest(settings)
            val client = HttpClient(MockEngine { error("No network expected") })
            val tube = InnerTube(client, retryDelay = {})
            try {
                val session = YouTubeRepository(tube).playbackTrackingSession()
                val track = CsvTrack("Friday", "Goldspot", null, durationSeconds = 288)
                val song = SongItem("abcdefghijk", "Friday", null, listOf(ArtistTiny(null, "Goldspot")), null, duration = 288)
                var now = 100L

                fun cache() = ImportMatchCache { now }
                val initial = cache()
                initial.put(track, null, session, "first-account", song)
                val remaster = track.copy(title = "Friday (2011 Remaster)", durationSeconds = 290)
                val tooLong = remaster.copy(durationSeconds = 291)
                val differentYear = track.copy(title = "Friday (2015 Remaster)")
                initial.put(remaster, null, session, "first-account", song)
                initial.put(tooLong, null, session, "first-account", song)
                initial.put(differentYear, null, session, "first-account", song.copy(title = remaster.title))
                initial.flush()
                val saved = cache()
                assertEquals(song.id, saved.get(track, null, session, "first-account")?.id)
                assertEquals(song.id, saved.get(remaster, null, session, "first-account")?.id)
                assertNull(saved.get(tooLong, null, session, "first-account"))
                assertNull(saved.get(differentYear, null, session, "first-account"))
                assertNull(saved.get(track, null, session, "second-account"))
                assertNull(saved.get(track.copy(durationSeconds = 289), null, session, "first-account"))
                assertNull(saved.get(track, "other-id", session, "first-account"))
                assertEquals(song.id, saved.get(track, song.id, session, "first-account")?.id)
                assertTrue("first-account" !in settings.importMatchCacheJson)
                now += 86_400_000
                assertNull(saved.get(track, null, session, "first-account"))
                now = 100L
                settings.importMatchCacheJson = "{invalid"
                assertNull(cache().get(track, null, session, "first-account"))
            } finally {
                Settings.replaceSharedForTest(null)
                tube.close()
                client.close()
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
            val recordings = listOf("eeeeeeeeeee", "fffffffffff")
            val searchAvailable = AtomicBoolean(true)
            val manualRefusal = AtomicBoolean(true)
            val client =
                HttpClient(
                    ExtractionCooldownEngine(
                        MockEngine { request ->
                            val body = (request.body as TextContent).text
                            if ("Forbidden" in body || "ggggggggggg" in body) {
                                return@MockEngine respond(
                                    """{"error":{"code":403}}""",
                                    HttpStatusCode.Forbidden,
                                    headersOf(HttpHeaders.ContentType, "application/json"),
                                )
                            }
                            val payload =
                                when {
                                    request.url.encodedPath.endsWith("/search") -> {
                                        if ("Manual" in body) {
                                            if (manualRefusal.getAndSet(false)) {
                                                return@MockEngine respond("", HttpStatusCode.TooManyRequests)
                                            }
                                            return@MockEngine respond(
                                                playlist(recordings, songTitle = "Manual"),
                                                headers = headersOf(HttpHeaders.ContentType, "application/json"),
                                            )
                                        }
                                        if ("Recording" in body ||
                                            "Local name" in body
                                        ) {
                                            return@MockEngine respond("", HttpStatusCode.TooManyRequests)
                                        }
                                        if (!searchAvailable.getAndSet(false)) return@MockEngine respond("", HttpStatusCode.BadGateway)
                                        playlist(recordings, songTitle = "Signal")
                                    }

                                    "defghijklmn" in body && refusals.getAndDecrement() > 0 -> {
                                        val page = "<html>automated queries</html>"
                                        return@MockEngine respond(
                                            page,
                                            HttpStatusCode.Forbidden,
                                            headersOf(HttpHeaders.ContentType, "text/html"),
                                        )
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
                    ),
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

                // A refused manual search returns control to the listener. Only their next submission retries.
                val refusal = manager.searchReplacements("Manual", resolution)
                assertEquals(YouTubeRequestError.Http(429), refusal.onlineError)
                assertTrue(refusal.songs.isEmpty())
                val retrySearch = manager.searchReplacements("Manual", resolution)
                assertNull(retrySearch.onlineError)
                assertEquals(recordings, retrySearch.songs.map { it.id })

                val unreachable = direct.copy(videoId = "cdefghijklm")
                val destination = PlaylistImportManager.Destination.NewLocal
                // One restricted recording must not mark the rest of the import as rate limited.
                val denied = listOf(CsvTrack("Forbidden", "Artist", null), direct.copy(videoId = "ggggggggggg"))
                val restricted = manager.resolveImportTracks(denied, destination, null, reviewUnmatched = true)
                assertEquals(denied, restricted.failed)
                assertTrue(!restricted.searchLimited)
                val tracks = listOf(direct, unreachable, missing, direct)
                val partial = manager.resolveImportTracks(tracks, destination, provider = null)
                assertEquals(tracks, partial.outcomes.map { it.track })
                assertEquals(listOf(direct, direct), partial.matches.map { it.first })
                assertEquals(listOf(unreachable, missing), partial.unresolved)
                assertEquals(listOf(unreachable), partial.failed)
                assertEquals(listOf(missing), partial.unmatched)
                val saved = manager.importResolvedTracks("Partial", partial, destination, null).getOrThrow()
                assertEquals(2, saved.importedSongCount)

                // A title-only source cannot decide between recordings. Both occurrences must remain
                // recoverable from the successful response even if the service goes down.
                val repeatedTitle = CsvTrack("Signal", "", null)
                val recoveredChoices =
                    UnifiedPlaylistImporter
                        .executeImport(
                            manager,
                            "Alternatives",
                            listOf(repeatedTitle, repeatedTitle),
                            destination,
                            reviewUnmatched = true,
                        ) { state ->
                            if (state is UnmatchedSongReview) {
                                assertEquals(recordings, state.suggestions(0).map { it.id })
                                state.choose(0, state.suggestions(0).last())
                                assertEquals(recordings, state.suggestions(1).map { it.id })
                                state.choose(1, state.suggestions(1).first())
                                state.confirm()
                            }
                        }.getOrThrow()
                assertEquals(2, recoveredChoices.importedTracks)
                val alternatives = checkNotNull(database.dao().findPlaylistByName("Alternatives"))
                assertEquals(recordings.reversed(), database.dao().playlistSongMaps(alternatives.id, 0).map { it.songId })

                val failed = UnifiedPlaylistImporter.executeImport(manager, "Outage", partial.failed, destination) {}
                assertEquals(ImportErrorKey.ResolutionFailed, assertIs<ImportException>(failed.exceptionOrNull()).errorKey)
                assertNull(database.dao().findPlaylistByName("Outage"))
                val unmatched = UnifiedPlaylistImporter.executeImport(manager, "Missing", partial.unmatched, destination) {}
                assertEquals(ImportErrorKey.NoLibraryMatches, assertIs<ImportException>(unmatched.exceptionOrNull()).errorKey)
                assertNull(database.dao().findPlaylistByName("Missing"))

                val pending = CompletableDeferred<UnmatchedSongReview>()
                val pendingImport =
                    async {
                        UnifiedPlaylistImporter
                            .executeImport(
                                manager,
                                "Reviewed",
                                listOf(direct, unreachable, unreachable, missing, direct),
                                destination,
                                coverUrl = "https://example.com/reviewed.jpg",
                                reviewUnmatched = true,
                            ) { if (it is UnmatchedSongReview) pending.complete(it) }
                            .getOrThrow()
                    }
                val review = pending.await()
                assertNull(database.dao().findPlaylistByName("Reviewed"))
                review.choose(3, SongItem("unchecked", "Other", null, emptyList(), null))
                review.checked = review.checked + 1 + 2 - 3
                outage.set(false)
                review.retry { done, _ ->
                    // The second occurrence has a manual choice by the time its retry succeeds.
                    if (done == 1) review.choose(2, SongItem("replacement", "Alternative", null, emptyList(), null))
                }
                review.confirm()
                val reviewed = pendingImport.await()
                assertEquals(listOf(missing), reviewed.unresolvedTracks)
                val playlist = checkNotNull(database.dao().findPlaylistByName("Reviewed"))
                assertEquals("https://example.com/reviewed.jpg", playlist.customThumbnailUrl)
                assertEquals(
                    listOf(direct.videoId, unreachable.videoId, "replacement", direct.videoId),
                    database.dao().playlistSongMaps(playlist.id, 0).map { it.songId },
                )

                val batch =
                    listOf(
                        ImportedPlaylistData(
                            "First",
                            listOf(missing, direct),
                            source = "playlist",
                            coverUrl = "https://example.com/first.jpg",
                        ),
                        ImportedPlaylistData(
                            "Second",
                            listOf(direct, missing),
                            source = "playlist",
                            coverUrl = "https://example.com/second.jpg",
                        ),
                        ImportedPlaylistData("Skipped", listOf(missing), source = "playlist"),
                    )
                val batchResult =
                    importPlaylistBatch(manager, batch, "Both", destination) { state ->
                        if (state is UnmatchedSongReview) {
                            state.choose(0, SongItem("first-choice", "First", null, emptyList(), null))
                            state.skip(1)
                            state.choose(3, SongItem("second-choice", "Second", null, emptyList(), null))
                            state.skip(3)
                            state.restore(3)
                            state.confirm()
                        }
                    }
                assertEquals(2, batchResult.completedCount)
                assertTrue(batchResult.failures.isEmpty())
                assertNull(database.dao().findPlaylistByName("Skipped"))
                assertEquals(listOf(missing), batchResult.summary.unresolvedTracks)
                val first = checkNotNull(database.dao().findPlaylistByName("First"))
                val second = checkNotNull(database.dao().findPlaylistByName("Second"))
                assertEquals(batch[0].coverUrl, first.customThumbnailUrl)
                assertEquals(batch[1].coverUrl, second.customThumbnailUrl)
                assertEquals(listOf("first-choice"), database.dao().playlistSongMaps(first.id, 0).map { it.songId })
                assertEquals(listOf(direct.videoId, "second-choice"), database.dao().playlistSongMaps(second.id, 0).map { it.songId })

                // Creation fails for the first playlist. Only its unsaved selection and the unresolved row are missing.
                val unsaved = direct.copy(title = "Unwritten")
                val failedBatch =
                    listOf(
                        ImportedPlaylistData("", listOf(unsaved, direct, missing), source = "playlist"),
                        ImportedPlaylistData("Next", listOf(direct), source = "playlist"),
                    )
                val failedResult =
                    importPlaylistBatch(manager, failedBatch, "Batch", destination) { state ->
                        if (state is UnmatchedSongReview) {
                            state.skip(1)
                            state.confirm()
                        }
                    }
                assertEquals(1, failedResult.failures.size)
                assertEquals(listOf(unsaved, missing), failedResult.exception("Failed").missingTracks)
                val next = checkNotNull(database.dao().findPlaylistByName("Next"))
                assertEquals(listOf(direct.videoId), database.dao().playlistSongMaps(next.id, 0).map { it.songId })

                val rescued =
                    UnifiedPlaylistImporter
                        .executeImport(manager, "Recovered", listOf(missing), destination, reviewUnmatched = true) {
                            if (it is UnmatchedSongReview) {
                                it.choose(0, SongItem("selected", "Selected recording", null, emptyList(), null))
                                it.confirm()
                            }
                        }.getOrThrow()
                assertEquals(1, rescued.importedTracks)
                assertTrue(rescued.unresolvedTracks.isEmpty())

                val waiting = CompletableDeferred<Unit>()
                val cancelled =
                    async {
                        UnifiedPlaylistImporter
                            .executeImport(manager, "Cancelled", listOf(missing), destination, reviewUnmatched = true) {
                                if (it is UnmatchedSongReview) waiting.complete(Unit)
                            }.getOrThrow()
                    }
                waiting.await()
                cancelled.cancelAndJoin()
                assertNull(database.dao().findPlaylistByName("Cancelled"))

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
                val offlineManager = PlaylistImportManager(database, offline)
                val recovered = offlineManager.resolveImportTracks(partial.failed, destination, null)
                val fallback =
                    offlineManager.searchReplacements(
                        recovered.matches
                            .single()
                            .second.title,
                        recovered,
                    )
                assertEquals(YouTubeRequestError.Http(429), fallback.onlineError)
                assertEquals(unreachable.videoId, fallback.songs.single().id)
                assertEquals(
                    unreachable.videoId,
                    recovered.matches
                        .single()
                        .second.id,
                )

                val metadata = CsvTrack("Recording", "Artist", null)
                val network = PlaybackNetworkStateStore.current
                try {
                    PlaybackNetworkStateStore.publish(network.copy(connected = false))
                    val disconnected = offlineManager.resolveImportTracks(listOf(unreachable, metadata), destination, null)
                    assertEquals(
                        unreachable.videoId,
                        disconnected.matches
                            .single()
                            .second.id,
                    )
                    assertEquals(listOf(metadata), disconnected.failed)
                } finally {
                    PlaybackNetworkStateStore.publish(network)
                }

                // A refused search must not discard the working song or block an explicit replacement.
                val limited = CompletableDeferred<UnmatchedSongReview>()
                val pendingLimited =
                    async {
                        UnifiedPlaylistImporter
                            .executeImport(manager, "Limited", listOf(local, metadata, metadata), destination, reviewUnmatched = true) {
                                if (it is UnmatchedSongReview) limited.complete(it)
                            }.getOrThrow()
                    }
                val choices = limited.await()
                choices.checked = choices.checked + 1 + 2
                choices.retry { _, _ -> }
                val manual = choices.search(1, "Manual").songs
                choices.choose(1, manual.first())
                choices.choose(2, manual.last())
                choices.checked = choices.checked - 2
                choices.confirm()
                val completed = pendingLimited.await()
                assertEquals(2, completed.importedTracks)
                assertTrue(!completed.searchLimited)
                val limitedPlaylist = checkNotNull(database.dao().findPlaylistByName("Limited"))
                assertEquals(
                    listOf(local.directReference, manual.first().id),
                    database.dao().playlistSongMaps(limitedPlaylist.id, 0).map { it.songId },
                )

                assertFailsWith<CancellationException> {
                    manager.resolveImportTracks(listOf(direct), destination, null) { _, _, _ -> throw CancellationException() }
                }
                tube.cookie = "SAPISID=other-account"
                assertFailsWith<CancellationException> { manager.searchReplacements("Manual", resolution) }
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
                val repository = YouTubeRepository(tube)
                val manager = PlaylistImportManager(database, repository)
                val matches =
                    sourceSongs.map { id ->
                        manager.matchedTrack(CsvTrack("Song", "Artist", id), SongItem(id, "Song", null, emptyList(), null))
                    }
                val initial = Resolution(matches, repository.playbackTrackingSession())
                val unique = initial.withoutRepeats(Destination.NewSynced)
                assertEquals(sourceSongs, initial.withoutRepeats(Destination.NewLocal).matches.map { it.second.id })
                val large =
                    Resolution(
                        (1..103).map { number ->
                            val id =
                                when (number) {
                                    64 -> "8"
                                    81 -> "15"
                                    else -> number.toString()
                                }
                            manager.matchedTrack(matches.first().track, matches.first().song.copy(id = id))
                        },
                        initial.session,
                    )
                val filtered = large.withoutRepeats(Destination.NewSynced)
                assertEquals(101, filtered.matches.size)
                assertEquals(
                    listOf(64, 81),
                    filtered.outcomes.mapIndexedNotNull { index, item ->
                        if (item is TrackResolution.Skipped) index + 1 else null
                    },
                )
                assertEquals(sourceSongs.distinct(), unique.matches.map { it.second.id })
                assertTrue(unique.unresolved.isEmpty())
                val local = manager.importResolvedTracks("Copies", initial, Destination.NewLocal, null).getOrThrow()
                assertEquals(sourceSongs, database.dao().playlistSongMaps(local.playlist.id, 0).map { it.songId })

                // Identical titles with distinct IDs, and one copy in each playlist, need no decision.
                val first = ImportedPlaylistData("First", matches.take(2).map { it.track }, source = "playlist")
                val second = ImportedPlaylistData("Second", listOf(matches.last().track), source = "playlist")
                assertEquals(initial, initial.withoutRepeats(Destination.NewSynced, mapOf(0 to first, 2 to second)))
                val missing = TrackResolution.Unmatched(CsvTrack("Missing", "Artist", null))
                val batch = Resolution(matches + matches.last() + matches.last() + missing, initial.session)
                val headings = mapOf(0 to first, 2 to second.copy(tracks = batch.outcomes.drop(2).map { it.track }))
                val review = UnmatchedSongReview("Batch", manager, batch, Destination.NewSynced, null, headings)
                val confirmed =
                    review.awaitChoices {
                        review.choose(4, matches[1].song)
                        // A manual replacement can also create a repeat. It is skipped automatically.
                        review.choose(5, matches[1].song)
                        review.confirm()
                    }
                assertEquals(listOf("abcdefghijk", "bcdefghijkl", "abcdefghijk", "bcdefghijkl"), confirmed.matches.map { it.second.id })
                assertTrue(confirmed.unresolved.isEmpty())

                for (input in listOf(
                    "https://MUSIC.YOUTUBE.COM/playlist?list=PLsource12345",
                    "https://YOUTU.BE/example?list=PLsource12345",
                    "PLsource12345",
                )) {
                    val loaded = manager.prepareFromInput(input, titles).getOrThrow()
                    assertEquals("PLsource12345", loaded.sourceYouTubePlaylistId)
                    assertEquals(sourceSongs, loaded.tracks.map { it.videoId })
                    assertEquals(sourceTitle, loaded.title)
                    // A filtered import must never take the server shortcut that copies the entire source.
                    val selection = ImportSongSelection(loaded.tracks)
                    selection.setChecked(0, false)
                    val filtered = selection.applyTo(loaded)
                    assertNull(filtered.sourceYouTubePlaylistId)
                    assertEquals(sourceSongs.drop(1), filtered.tracks.map { it.videoId })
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
                val songs = listOf(SongItem("song-1", "Song", null, listOf(ArtistTiny("artist", "Artist")), null))
                database.dao().insert(original.copy(name = "Renamed", customThumbnailUrl = "https://example.com/custom.jpg"))
                val result = manager.importVerbose(original.name, songs, destination, coverUrl = "https://example.com/source.jpg")
                assertEquals(1, result.getOrThrow().importedSongCount)
                assertEquals("https://example.com/custom.jpg", database.dao().findPlaylistEntity(original.id)?.customThumbnailUrl)
                assertEquals("Renamed", database.dao().findPlaylistEntity(original.id)?.name)

                val tracks =
                    listOf(
                        CsvTrack("Song (Official Audio)", "Artist", null),
                        CsvTrack("Song", "Other", null),
                        CsvTrack("Song (Live)", "Artist", null),
                        CsvTrack("Song", "Artist", "song-2"),
                        CsvTrack("Renamed", "", "song-1"),
                    )
                assertEquals(listOf(false, true, true, true, false), manager.missingSongs(original, tracks).toList())

                val remaster = songs.single().copy(id = "other", title = "Other (2011 Remaster)")
                val added = manager.importVerbose(original.name, listOf(remaster), destination).getOrThrow()
                assertEquals(1, added.importedSongCount)
                val editions =
                    listOf(
                        CsvTrack("Other - Remastered 2011", "Artist", null),
                        CsvTrack("Other - Remastered 2015", "Artist", null),
                    )
                assertEquals(listOf(false, true), manager.missingSongs(original, editions).toList())

                database.dao().deletePlaylistById(original.id)
                assertFailsWith<ImportException> { manager.missingSongs(original, tracks) }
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
    fun repeatedImportAddsOnlyTheSongsThatASearchLimitLeftOut() =
        runTest {
            val path = Files.createTempFile("playlist-resume", ".db")
            Files.deleteIfExists(path)
            val database = getDatabaseBuilder(path.toFile()).build()
            val remaining = AtomicInteger(300)
            val searches = AtomicInteger()
            val client =
                HttpClient(
                    MockEngine { request ->
                        val body = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
                        if (remaining.getAndDecrement() <= 0) return@MockEngine respond("", HttpStatusCode.TooManyRequests)
                        searches.incrementAndGet()
                        val number =
                            requireNotNull(body["query"])
                                .jsonPrimitive.content
                                .substringAfter("Song ")
                                .substringBefore(' ')
                        respond(songSearch(number), headers = headersOf(HttpHeaders.ContentType, "application/json"))
                    },
                ) { install(ContentNegotiation) { json() } }
            val tube = InnerTube(client, retryDelay = {})
            Settings.replaceSharedForTest(Settings(MapSettings()))
            try {
                fun manager() =
                    PlaylistImportManager(database, YouTubeRepository(tube), ImportLookups(text = SearchLimits(pauses = emptyList())))

                val local = CsvTrack("Demo tape", "Mira", null, searchAllowed = false)
                val tracks = List(800) { CsvTrack("Song $it", "Mira", null, durationSeconds = 180) } + local
                val provider = ImportSourceType.SPOTIFY
                val newPlaylist = PlaylistImportManager.Destination.NewLocal
                val first = UnifiedPlaylistImporter.executeImport(manager(), "Big", tracks, newPlaylist, provider) {}.getOrThrow()
                assertEquals(300, first.importedTracks)
                assertTrue(first.searchLimited)
                assertEquals(501, first.unresolvedTracks.size)

                // A fresh manager has no in-memory matches. Only previously saved database matches can avoid searches.
                remaining.set(Int.MAX_VALUE)
                searches.set(0)
                val continuation = UnifiedPlaylistImporter.checkForDuplicate(database, "Big", newPlaylist)?.continuation
                val synced = PlaylistImportManager.Destination.NewSynced
                assertNull(assertNotNull(UnifiedPlaylistImporter.checkForDuplicate(database, "Big", synced)).continuation)
                val second =
                    UnifiedPlaylistImporter
                        .executeImport(manager(), "Big", tracks, requireNotNull(continuation), provider) {}
                        .getOrThrow()
                assertEquals(500, searches.get())
                assertEquals(500, second.importedTracks)
                assertEquals(listOf(local), second.unresolvedTracks)
                val saved = database.dao().playlistSongMaps(continuation.playlist.id, 0).map { it.songId }
                assertEquals(800, saved.size)
                assertEquals(800, saved.distinct().size)

                // A single saved match for Song 0 must not collapse two distinct editions on the next import.
                val editions = listOf(tracks.first(), tracks.first().copy(durationSeconds = 182))
                val resolved = manager().resolveImportTracks(editions, continuation, provider)
                assertEquals(listOf("video-00000", "video-00000b"), resolved.matches.map { it.second.id })

                // The same recording can be included independently in two playlists. Excluded rows never reach matching.
                val songs = listOf(1, 2, 1, 3).map { ImportTrack("Song $it", "Mira", durationSeconds = 180) }
                val playlists = listOf("A", "B", "C").map { LoadedPlaylist(it, it, null, songs, false) }
                val choices = ImportPlaylistSelection(playlists)
                choices.selection(0).setVisible(listOf(0, 3), false)
                choices.selection(1).selectAll(false)
                choices.selection(2).selectAll(false)
                choices.selection(2).setChecked(0, true)

                suspend fun saveSelection() =
                    importPlaylistBatch(manager(), choices.selectedImports("playlist", provider), "Selection", newPlaylist) {
                        if (it is UnmatchedSongReview) error("Unexpected unmatched song")
                    }
                val result = saveSelection()
                assertTrue(result.failures.isEmpty())
                assertEquals(3, result.summary.importedTracks)
                val a = assertNotNull(database.dao().findPlaylistByName("A"))
                val c = assertNotNull(database.dao().findPlaylistByName("C"))
                assertNull(database.dao().findPlaylistByName("B"))
                assertEquals(listOf("video-00002", "video-00001"), database.dao().playlistSongMaps(a.id, 0).map { it.songId })
                assertEquals(listOf("video-00001"), database.dao().playlistSongMaps(c.id, 0).map { it.songId })

                // A name collision alone must never change an existing playlist.
                choices.selection(0).selectAll(false)
                val choice = choices.selection(2)
                assertNull(choices.suggestedDestination(2, listOf(c, c.copy(id = "other")), synced = false))
                val target = assertNotNull(choices.suggestedDestination(2, listOf(a, c), synced = false))
                val missing = manager().missingSongs(target, choice.tracks)
                choice.selectMissing(target, missing, updateExisting = true)
                choice.undoComparison()
                val restored = choices.selectedImports("playlist", provider).single()
                assertNull(restored.existingDestination)
                assertEquals(listOf("Song 1"), restored.tracks.map { it.title })
                choice.selectMissing(target, missing, updateExisting = true)
                choice.setVisible(listOf(0, 1, 2), false)
                assertEquals(1, saveSelection().summary.importedTracks)
                assertEquals(listOf("video-00001", "video-00003"), database.dao().playlistSongMaps(c.id, 0).map { it.songId })
            } finally {
                Settings.replaceSharedForTest(null)
                tube.close()
                client.close()
                database.close()
                Files.deleteIfExists(path)
            }
        }

    @Test
    fun spotifyQueueKeepsDuplicateOccurrencesAcrossRateLimitsAndLostEditResponses() =
        runTest {
            val path = Files.createTempFile("playlist-queue", ".db")
            Files.deleteIfExists(path)
            val database = getDatabaseBuilder(path.toFile()).build()
            val remote = mutableListOf<String>()
            var refused = false
            var lost = false
            var interrupted = false
            val client =
                HttpClient(
                    MockEngine { request ->
                        val body = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
                        val actions = body["actions"]?.jsonArray
                        val query = body["query"]?.jsonPrimitive?.content
                        val response =
                            when {
                                query != null -> {
                                    val number = query.substringAfter("Song ").substringBefore(' ')
                                    if (number == "10445" && !interrupted) {
                                        interrupted = true
                                        throw CancellationException("Import interrupted")
                                    }
                                    songSearch(number)
                                }

                                actions == null -> {
                                    playlist(remote, title = "Synced")
                                }

                                remote.size == 100 && !refused -> {
                                    refused = true
                                    return@MockEngine respond("", HttpStatusCode.TooManyRequests, headersOf(HttpHeaders.RetryAfter, "90"))
                                }

                                else -> {
                                    remote += addedIds(actions)
                                    if (remote.size == 400 && !lost) {
                                        lost = true
                                        return@MockEngine respond("", HttpStatusCode.ServiceUnavailable)
                                    }
                                    """{"status":"STATUS_SUCCEEDED"}"""
                                }
                            }
                        respond(response, headers = headersOf(HttpHeaders.ContentType, "application/json"))
                    },
                ) { install(ContentNegotiation) { json() } }
            val tube = InnerTube(client, retryDelay = {}).apply { cookie = "SAPISID=test" }
            Settings.replaceSharedForTest(Settings(MapSettings()))
            try {
                val manager = PlaylistImportManager(database, YouTubeRepository(tube))
                val entity = PlaylistEntity(name = "Synced", browseId = "PLdestination", isEditable = true)
                database.dao().insert(entity)
                val target = PlaylistImportManager.Destination.EXISTING(entity)
                val numbers = (10000..10499).toList() + listOf(10000, 10499)
                val tracks = numbers.map { CsvTrack("Song $it", "Mira", null, durationSeconds = 180) }

                suspend fun importSongs() =
                    UnifiedPlaylistImporter.executeImport(manager, entity.name, tracks, target, ImportSourceType.SPOTIFY) {}.getOrThrow()

                val cancelled = assertFailsWith<PlaylistImportManager.CancelledImportException> { importSongs() }
                assertEquals(400, cancelled.importedSongCount)
                assertEquals(numbers.take(400).map { "video-$it" }, database.dao().playlistSongMaps(entity.id, 0).map { it.songId })
                assertEquals(102, importSongs().importedTracks)
                assertEquals(numbers.map { "video-$it" }, remote)
                assertEquals(remote, database.dao().playlistSongMaps(entity.id, 0).map { it.songId })
                assertEquals(502, database.dao().findPlaylistEntity(entity.id)?.remoteSongCount)
            } finally {
                Settings.replaceSharedForTest(null)
                tube.close()
                client.close()
                database.close()
                Files.deleteIfExists(path)
            }
        }

    @Test
    fun syncedImportKeepsAcceptedSongsAndReportsTheRest() =
        runTest {
            val path = Files.createTempFile("playlist-refused", ".db")
            Files.deleteIfExists(path)
            val database = getDatabaseBuilder(path.toFile()).build()
            val remote = mutableListOf<String>()
            var adds = 0
            var limit = 300
            var cancelAt: String? = null
            val client =
                HttpClient(
                    MockEngine { request ->
                        val body = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
                        val actions = body["actions"]?.jsonArray
                        val response =
                            if (actions == null) {
                                playlist(remote, title = "Big")
                            } else {
                                adds++
                                val ids = addedIds(actions)
                                if (ids == listOf(cancelAt)) throw CancellationException("Stopped")
                                if (remote.size + ids.size > limit || "song-150" in ids) {
                                    """{"status":"STATUS_FAILED"}"""
                                } else {
                                    remote += ids
                                    """{"status":"STATUS_SUCCEEDED"}"""
                                }
                            }
                        respond(response, headers = headersOf(HttpHeaders.ContentType, "application/json"))
                    },
                ) { install(ContentNegotiation) { json() } }
            val tube = InnerTube(client, retryDelay = {}).apply { cookie = "SAPISID=test" }
            Settings.replaceSharedForTest(Settings(MapSettings()))
            try {
                val manager = PlaylistImportManager(database, YouTubeRepository(tube))
                val entity = PlaylistEntity(id = "local-cache", name = "Big", browseId = "PLdestination", isEditable = true)
                database.dao().insert(entity)
                val destination = PlaylistImportManager.Destination.EXISTING(entity)
                val songs = List(800) { SongItem("song-$it", "Song $it", null, emptyList(), null) }

                suspend fun saved() = database.dao().playlistSongMaps(entity.id, 0).map { it.songId }

                // The first half of the second batch lands before the rejected recording is isolated.
                cancelAt = "song-150"
                val cancelled =
                    assertFailsWith<PlaylistImportManager.CancelledImportException> { manager.importVerbose("Big", songs, destination) }
                assertEquals(150, cancelled.importedSongCount)
                assertEquals(songs.take(150).map { it.id }, saved())
                assertEquals(remote, saved())

                cancelAt = null
                adds = 0
                val error = manager.importVerbose("Big", songs, destination).exceptionOrNull()
                val incomplete = assertIs<PlaylistImportManager.IncompleteImportException>(error)
                assertEquals(150, incomplete.importedSongCount)
                assertEquals(songs.map { it.id } - remote.toSet(), incomplete.missingTracks.map { it.videoId })
                assertEquals(remote, saved())
                assertTrue(adds < 130, "$adds requests")

                limit = Int.MAX_VALUE
                adds = 0
                val rest =
                    assertIs<PlaylistImportManager.IncompleteImportException>(
                        manager.importVerbose("Big", songs, destination).exceptionOrNull(),
                    )
                assertEquals(listOf("song-150"), rest.missingTracks.map { it.videoId })
                assertEquals(799, saved().distinct().size)
                assertEquals(remote, saved())
            } finally {
                Settings.replaceSharedForTest(null)
                tube.close()
                client.close()
                database.close()
                Files.deleteIfExists(path)
            }
        }

    private fun songSearch(number: String): String {
        fun result(
            id: String,
            length: String,
        ) = """{"musicResponsiveListItemRenderer":{
              "flexColumns":[
                {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Song $number"}]}}},
                {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[
                  {"text":"Mira","navigationEndpoint":{"browseEndpoint":{"browseId":"UCmira"}}},{"text":" • "},{"text":"$length"}]}}}],
              "playlistItemData":{"videoId":"$id"}}}"""

        val items = mutableListOf(result("video-${number.padStart(5, '0')}", "3:00"))
        if (number == "0") items.add(result("video-00000b", "3:02"))
        return """{"contents":{"sectionListRenderer":{"contents":[{"musicShelfRenderer":{"contents":[${items.joinToString()}]}}]}}}"""
    }

    @Test
    fun completeSourceUsesOneServerCopy() = verifyCopy("STATUS_SUCCEEDED", copyApplied = true, expectedCopies = 1, expectedAdds = 0)

    @Test
    fun rejectedCopyFallsBackToSongs() = verifyCopy("STATUS_FAILED", copyApplied = false, expectedCopies = 1, expectedAdds = 1)

    @Test
    fun uncertainCopyReconcilesBeforeFallback() = verifyCopy("STATUS_FAILED", copyApplied = true, expectedCopies = 1, expectedAdds = 0)

    @Test
    fun partialSourceSelectionUsesSongs() =
        verifyCopy("STATUS_SUCCEEDED", copyApplied = false, selectedCount = 1, expectedCopies = 0, expectedAdds = 1)

    @Test
    fun collectionsWithoutRemoteSourceUseSongs() =
        verifyCopy("STATUS_SUCCEEDED", copyApplied = false, sourceId = null, expectedCopies = 0, expectedAdds = 1)

    @Test
    fun syncedImportSavesAll103AcrossTheEditBoundary() =
        verifyCopy("STATUS_SUCCEEDED", copyApplied = false, selectedCount = 103, sourceId = null, expectedCopies = 0, expectedAdds = 2)

    @Test
    fun lostBatchResponseOnlyRetriesMissingSongs() =
        verifyCopy(
            "STATUS_SUCCEEDED",
            copyApplied = false,
            selectedCount = 103,
            sourceId = null,
            failure = RemoteFailure.PARTIAL_BATCH,
            expectedCopies = 0,
            expectedAdds = 3,
        )

    @Test
    fun lostResponseRefreshAlsoConfirmsSongsInLaterBatches() =
        verifyCopy(
            "STATUS_SUCCEEDED",
            copyApplied = false,
            selectedCount = 103,
            sourceId = null,
            failure = RemoteFailure.REFRESHED_NEXT_BATCH,
            expectedCopies = 0,
            expectedAdds = 2,
        )

    @Test
    fun rejectedPlaylistStopsWithoutRetryingEveryRecording() {
        for (failure in listOf(RemoteFailure.BLOCKED, RemoteFailure.REJECT_ALL)) {
            verifyCopy(
                "STATUS_SUCCEEDED",
                copyApplied = false,
                selectedCount = 103,
                sourceId = null,
                failure = failure,
                expectedCopies = 0,
                expectedAdds = null,
            )
        }
    }

    @Test
    fun rejectedSongsDoNotPreventSavingTheRestOrDuplicateThemOnRetry() =
        verifyCopy(
            "STATUS_SUCCEEDED",
            copyApplied = false,
            selectedCount = 103,
            sourceId = null,
            failure = RemoteFailure.TWO_REJECTED,
            expectedCopies = 0,
            expectedAdds = null,
        )

    @Test
    fun duplicateSourceOccurrencesUseSongs() =
        verifyCopy(
            "STATUS_SUCCEEDED",
            copyApplied = false,
            sourceSongs = listOf("song-1", "song-2", "song-1"),
            expectedCopies = 0,
            expectedAdds = 1,
        )

    @Test
    fun repeatedRecordingStartsANewEditWithoutLosingItsPosition() =
        verifyCopy(
            "STATUS_SUCCEEDED",
            copyApplied = false,
            sourceId = null,
            selection = listOf("song-1", "song-2", "song-1", "song-3"),
            expectedCopies = 0,
            expectedAdds = 2,
        )

    @Test
    fun unconfirmedRepeatsAreSeparateFromMissingRecordings() =
        verifyCopy(
            "STATUS_SUCCEEDED",
            copyApplied = false,
            sourceId = null,
            selection =
                (1..103).map {
                    "song-" +
                        when (it) {
                            64 -> 8
                            81 -> 15
                            else -> it
                        }
                },
            failure = RemoteFailure.REJECT_REPEATS,
            expectedCopies = 0,
            expectedAdds = null,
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

    @Test
    fun finalAddWithLostAcknowledgementIsReconciled() =
        verifyCopy(
            "STATUS_SUCCEEDED",
            copyApplied = false,
            selectedCount = 1,
            sourceId = null,
            failure = RemoteFailure.LOST_FINAL_REPLY,
            expectedCopies = 0,
            expectedAdds = 3,
        )

    @Test
    fun uncertainAddStopsWhenTheDestinationCannotBeVerified() {
        for (failure in RemoteFailure.entries.filter { it.cannotVerify }) {
            verifyCopy(
                "STATUS_SUCCEEDED",
                copyApplied = false,
                selectedCount = 103,
                sourceId = null,
                failure = failure,
                expectedCopies = 0,
                expectedAdds = 2,
            )
        }
    }

    @Test
    fun cachedSourceCannotAuthorizeCopyingUnselectedSongs() =
        verifyCopy(
            "STATUS_SUCCEEDED",
            copyApplied = true,
            sourceSongs = listOf("song-1", "song-2", "unselected"),
            failure = RemoteFailure.OFFLINE_SOURCE,
            expectedCopies = 0,
            expectedAdds = 1,
        )

    private enum class RemoteFailure(
        val cannotVerify: Boolean = false,
    ) {
        LOST_FINAL_REPLY,
        PARTIAL_BATCH,
        REFRESHED_NEXT_BATCH,
        TWO_REJECTED,
        REJECT_REPEATS,
        BLOCKED,
        REJECT_ALL,
        UNREADABLE_DESTINATION(cannotVerify = true),
        OFFLINE_DESTINATION(cannotVerify = true),
        ALERT_ONLY(cannotVerify = true),
        OFFLINE_SOURCE,
    }

    private fun verifyCopy(
        copyStatus: String,
        copyApplied: Boolean,
        selectedCount: Int = 2,
        selection: List<String> = (1..selectedCount).map { "song-$it" },
        sourceId: String? = "PLsource",
        sourceSongs: List<String> = listOf("song-1", "song-2"),
        existingSongs: List<String> = emptyList(),
        failure: RemoteFailure? = null,
        expectedCopies: Int,
        expectedAdds: Int?,
    ) = runTest {
        val path = Files.createTempFile("playlist-copy", ".db")
        Files.deleteIfExists(path)
        val database = getDatabaseBuilder(path.toFile()).build()
        val destinationSongs = existingSongs.toMutableList()
        val rejected = mutableSetOf("song-8", "song-102")
        val cannotVerify = failure?.cannotVerify == true
        var copies = 0
        var adds = 0
        var destinationReads = 0
        val client =
            HttpClient(
                MockEngine { request ->
                    val body = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
                    val actions = body["actions"]?.jsonArray
                    val response =
                        if (actions != null) {
                            val action = actions.first().jsonObject
                            when (action["action"]?.jsonPrimitive?.content) {
                                "ACTION_ADD_PLAYLIST" -> {
                                    copies++
                                    if (copyApplied) destinationSongs.addAll(sourceSongs)
                                    """{"status":"$copyStatus"}"""
                                }

                                "ACTION_ADD_VIDEO" -> {
                                    adds++
                                    val ids = addedIds(actions)
                                    require(ids.size in 1..100 && ids.distinct() == ids)
                                    if (failure == RemoteFailure.BLOCKED && adds >= 2) {
                                        return@MockEngine respond("", HttpStatusCode.TooManyRequests)
                                    }
                                    if (failure == RemoteFailure.REJECT_ALL || (failure == RemoteFailure.LOST_FINAL_REPLY && adds < 3)) {
                                        """{"status":"STATUS_FAILED"}"""
                                    } else if (failure == RemoteFailure.TWO_REJECTED && ids.any { it in rejected }) {
                                        """{"status":"STATUS_FAILED"}"""
                                    } else if (failure == RemoteFailure.REJECT_REPEATS && ids.any { it in destinationSongs }) {
                                        """{"status":"STATUS_FAILED"}"""
                                    } else if (failure == RemoteFailure.REFRESHED_NEXT_BATCH && adds == 1) {
                                        destinationSongs.addAll(ids)
                                        destinationSongs.add("song-101")
                                        "{}"
                                    } else if (failure == RemoteFailure.PARTIAL_BATCH && adds == 2) {
                                        destinationSongs.add(ids.first())
                                        """{"status":"STATUS_SUCCEEDED","playlistEditResults":[
                                             {"playlistEditVideoAddedResultData":{"setVideoId":"one"}}
                                        ]}"""
                                    } else if (cannotVerify && "song-101" in ids) {
                                        destinationSongs.add(ids.first())
                                        "{}"
                                    } else {
                                        destinationSongs.addAll(ids)
                                        if (failure == RemoteFailure.LOST_FINAL_REPLY) {
                                            "{}"
                                        } else {
                                            """{"status":"STATUS_SUCCEEDED"}"""
                                        }
                                    }
                                }

                                else -> {
                                    error("Unexpected action: $action")
                                }
                            }
                        } else if (body["browseId"]?.jsonPrimitive?.content == "VLPLsource") {
                            if (failure == RemoteFailure.OFFLINE_SOURCE) return@MockEngine respond("", HttpStatusCode.BadGateway)
                            playlist(sourceSongs, title = "Source")
                        } else {
                            destinationReads++
                            // A transient error must not let a cached partial playlist stand in for the live count.
                            if (failure == RemoteFailure.PARTIAL_BATCH && destinationReads == 2) {
                                return@MockEngine respond("", HttpStatusCode.BadGateway)
                            }
                            if (cannotVerify && "song-101" in destinationSongs) {
                                if (failure != RemoteFailure.ALERT_ONLY) return@MockEngine respond("", HttpStatusCode.BadGateway)
                                """{"alerts":[{"alertRenderer":{"type":"ERROR","text":{"simpleText":"Unavailable"}}}]}"""
                            } else {
                                playlist(destinationSongs, title = "Destination")
                            }
                        }
                    respond(response, headers = headersOf(HttpHeaders.ContentType, "application/json"))
                },
            ) { install(ContentNegotiation) { json() } }
        val tube = InnerTube(client, retryDelay = {}).apply { cookie = "SAPISID=test" }
        Settings.replaceSharedForTest(Settings(MapSettings()))
        try {
            val repository =
                YouTubeRepository(
                    tube,
                    databaseProvider = { database },
                    offlineSongAvailabilityProvider = {
                        OfflineSongAvailability {
                            when (failure) {
                                RemoteFailure.OFFLINE_SOURCE -> setOf("song-1", "song-2")
                                RemoteFailure.OFFLINE_DESTINATION, RemoteFailure.PARTIAL_BATCH -> setOf("song-1")
                                else -> emptySet()
                            }
                        }
                    },
                )
            val manager = PlaylistImportManager(database, repository)
            val destination = PlaylistEntity(id = "local-cache", name = "Destination", browseId = "PLdestination", isEditable = true)
            database.dao().insert(destination.copy(name = "Renamed during matching"))
            val songs = selection.map { SongItem(it, "Song ${it.removePrefix("song-")}", null, emptyList(), null) }
            if (failure == RemoteFailure.OFFLINE_SOURCE) {
                val source = PlaylistEntity(id = "source-cache", name = "Source", browseId = sourceId)
                database.dao().insert(source)
                songs.forEachIndexed { index, song ->
                    database.dao().upsert(song.toEntity())
                    database.dao().insert(PlaylistSongMap(playlistId = source.id, songId = song.id, position = index))
                }
            }
            val result =
                manager
                    .importVerbose(
                        "Copy",
                        songs,
                        PlaylistImportManager.Destination.EXISTING(destination),
                        sourceYouTubePlaylistId = sourceId,
                    )
            assertEquals("Renamed during matching", database.dao().findPlaylistEntity(destination.id)?.name)
            assertEquals(expectedCopies, copies)
            if (expectedAdds != null) assertEquals(expectedAdds, adds)
            val localSongs = database.dao().playlistSongMaps(destination.id, 0).map { it.songId }
            if (failure == RemoteFailure.REJECT_ALL || failure == RemoteFailure.BLOCKED) {
                val incomplete = assertIs<PlaylistImportManager.IncompleteImportException>(result.exceptionOrNull())
                if (failure == RemoteFailure.BLOCKED) {
                    assertEquals(selection.take(100), localSongs)
                    assertEquals(3, incomplete.failedSongCount)
                    assertEquals(2, adds)
                } else {
                    assertEquals(103, incomplete.failedSongCount)
                    assertTrue(adds in 1 until selection.size, "A consistently rejected playlist must stop early")
                }
                assertEquals(localSongs, destinationSongs)
                return@runTest
            }
            if (failure == RemoteFailure.REJECT_REPEATS) {
                val incomplete = assertIs<PlaylistImportManager.IncompleteImportException>(result.exceptionOrNull())
                assertEquals(101, incomplete.confirmedSongCount)
                assertEquals(2, incomplete.failedSongCount)
                assertEquals(2, incomplete.unconfirmedRepeats)
                assertEquals(listOf("Song 8", "Song 15"), incomplete.failedTitles)
                assertEquals(selection.distinct(), destinationSongs)
                assertEquals(destinationSongs, localSongs)
                return@runTest
            }
            if (failure == RemoteFailure.TWO_REJECTED) {
                val incomplete = assertIs<PlaylistImportManager.IncompleteImportException>(result.exceptionOrNull())
                assertEquals(101, incomplete.importedSongCount)
                assertEquals(0, incomplete.unconfirmedRepeats)
                assertEquals(2, incomplete.failedSongCount)
                assertEquals(listOf("Song 8", "Song 102"), incomplete.failedTitles)
                assertEquals(songs.map { it.id }.filterNot { it in rejected }, destinationSongs)
                assertEquals(destinationSongs, localSongs)
                rejected.clear()
                val retry = manager.importVerbose("Copy", songs, PlaylistImportManager.Destination.EXISTING(destination)).getOrThrow()
                assertEquals(2, retry.importedSongCount)
                assertEquals(103, destinationSongs.size)
                assertEquals(songs.map { it.id }.toSet(), destinationSongs.toSet())
                assertEquals(destinationSongs, database.dao().playlistSongMaps(destination.id, 0).map { it.songId })
                return@runTest
            }
            if (cannotVerify) {
                val incomplete = assertIs<PlaylistImportManager.IncompleteImportException>(result.exceptionOrNull())
                assertEquals(100, incomplete.importedSongCount)
                assertEquals(selection.take(101), destinationSongs)
                assertEquals(selection.take(100), localSongs)
                return@runTest
            }
            assertEquals(selection.size, result.getOrThrow().importedSongCount)
            assertEquals(songs.map { it.id }, destinationSongs)
            if (failure == null) assertEquals(if (copyStatus == "STATUS_FAILED" && copies > 0) 2 else 1, destinationReads)
            assertEquals(destinationSongs, localSongs)
            if (existingSongs.isNotEmpty()) {
                destinationSongs.clear()
                destinationSongs.add("remote-only")
                val tracks = listOf(CsvTrack("New", "", "remote-only"), CsvTrack("Removed", "", "song-1"))
                assertEquals(listOf(false, true), manager.missingSongs(destination, tracks).toList())
            }
        } finally {
            Settings.replaceSharedForTest(null)
            tube.close()
            client.close()
            database.close()
            Files.deleteIfExists(path)
        }
    }

    private fun addedIds(actions: JsonArray): List<String> =
        actions.map { requireNotNull(it.jsonObject["addedVideoId"]).jsonPrimitive.content }

    private fun playlist(
        ids: List<String>,
        title: String? = null,
        songTitle: String? = null,
    ): String {
        val rows =
            ids.joinToString(",") { id ->
                """{"musicResponsiveListItemRenderer":{
              "flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"${songTitle ?: id}"}]}}}],
              "playlistItemData":{"videoId":"$id"}
            }}"""
            }
        val header = title?.let { """"header":{"musicDetailHeaderRenderer":{"title":{"runs":[{"text":"$it"}]}}},""" }.orEmpty()
        return """{$header"contents":{"sectionListRenderer":{"contents":[{"musicPlaylistShelfRenderer":{"contents":[$rows]}}]}}}"""
    }
}
