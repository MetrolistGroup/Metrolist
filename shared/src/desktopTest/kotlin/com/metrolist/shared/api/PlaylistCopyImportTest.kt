package com.metrolist.shared.api

import com.metrolist.innertubex.InnerTube
import com.metrolist.shared.db.OfflineSongAvailability
import com.metrolist.shared.db.entities.PlaylistEntity
import com.metrolist.shared.db.getDatabaseBuilder
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playlistimport.ImportErrorKey
import com.metrolist.shared.playlistimport.ImportException
import com.metrolist.shared.playlistimport.ImportSourceType
import com.metrolist.shared.playlistimport.PlaylistImportFallbackTitles
import com.metrolist.shared.playlistimport.PlaylistImportManager
import com.metrolist.shared.playlistimport.PlaylistImportManager.CsvTrack
import com.metrolist.shared.playlistimport.UnifiedPlaylistImporter
import com.metrolist.shared.settings.Settings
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
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlaylistCopyImportTest {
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
            val client =
                HttpClient(
                    MockEngine { request ->
                        val body = (request.body as TextContent).text
                        val payload =
                            when {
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
                        if (remaining.getAndDecrement() <= 0) {
                            val page = "<html>Sorry...</html>"
                            return@MockEngine respond(
                                page,
                                HttpStatusCode.Forbidden,
                                headersOf(HttpHeaders.ContentLength, page.length.toString()),
                            )
                        }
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
            val settings = Settings(MapSettings())
            Settings.replaceSharedForTest(settings)
            try {
                val manager = PlaylistImportManager(database, YouTubeRepository(tube))
                val local = CsvTrack("Demo tape", "Mira", null, searchAllowed = false)
                val tracks = List(800) { CsvTrack("Song $it", "Mira", null, durationSeconds = 180) } + local
                val provider = ImportSourceType.SPOTIFY
                val newPlaylist = PlaylistImportManager.Destination.NewLocal
                val first = UnifiedPlaylistImporter.executeImport(manager, "Big", tracks, newPlaylist, provider) {}.getOrThrow()
                assertEquals(300, first.importedTracks)
                assertTrue(first.searchLimited)
                assertEquals(501, first.unresolvedTracks.size)

                // The matches kept in memory do not apply to another region, as after a restart.
                settings.contentCountry = "PL"
                remaining.set(Int.MAX_VALUE)
                searches.set(0)
                val continuation = UnifiedPlaylistImporter.checkForDuplicate(database, "Big", newPlaylist)?.continuation
                val synced = PlaylistImportManager.Destination.NewSynced
                assertNull(assertNotNull(UnifiedPlaylistImporter.checkForDuplicate(database, "Big", synced)).continuation)
                val second =
                    UnifiedPlaylistImporter
                        .executeImport(manager, "Big", tracks, requireNotNull(continuation), provider) {}
                        .getOrThrow()
                assertEquals(500, searches.get())
                assertEquals(500, second.importedTracks)
                assertEquals(listOf(local), second.unresolvedTracks)
                val saved = database.dao().playlistSongMaps(continuation.playlist.id, 0).map { it.songId }
                assertEquals(800, saved.size)
                assertEquals(800, saved.distinct().size)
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
                                    playlist(remote)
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
                                playlist(remote)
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

                // Song 150 fails the second batch, so its songs are sent one at a time when the user stops.
                cancelAt = "song-120"
                val cancelled =
                    assertFailsWith<PlaylistImportManager.CancelledImportException> { manager.importVerbose("Big", songs, destination) }
                assertEquals(120, cancelled.importedSongCount)
                assertEquals(songs.take(120).map { it.id }, saved())

                cancelAt = null
                adds = 0
                val error = manager.importVerbose("Big", songs, destination).exceptionOrNull()
                val incomplete = assertIs<PlaylistImportManager.IncompleteImportException>(error)
                assertEquals(180, incomplete.importedSongCount)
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

    private fun songSearch(number: String): String =
        """{"contents":{"sectionListRenderer":{"contents":[{"musicShelfRenderer":{"contents":[{"musicResponsiveListItemRenderer":{
          "flexColumns":[
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Song $number"}]}}},
            {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[
              {"text":"Mira","navigationEndpoint":{"browseEndpoint":{"browseId":"UCmira"}}},{"text":" • "},{"text":"3:00"}]}}}],
          "playlistItemData":{"videoId":"video-${number.padStart(5, '0')}"}}}]}}]}}}"""

    @Test
    fun completeSourceUsesOneServerCopy() = verifyCopy("STATUS_SUCCEEDED", copyApplied = true, expectedCopies = 1, expectedAdds = 0)

    @Test
    fun rejectedCopyFallsBackToSongs() = verifyCopy("STATUS_FAILED", copyApplied = false, expectedCopies = 1, expectedAdds = 2)

    @Test
    fun uncertainCopyReconcilesBeforeFallback() = verifyCopy("STATUS_FAILED", copyApplied = true, expectedCopies = 1, expectedAdds = 0)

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

    private fun verifyCopy(
        copyStatus: String,
        copyApplied: Boolean,
        selectedCount: Int = 2,
        sourceId: String? = "PLsource",
        sourceSongs: List<String> = listOf("song-1", "song-2"),
        existingSongs: List<String> = emptyList(),
        expectedCopies: Int,
        expectedAdds: Int,
    ) = runBlocking {
        val path = Files.createTempFile("playlist-copy", ".db")
        Files.deleteIfExists(path)
        val database = getDatabaseBuilder(path.toFile()).build()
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
                        if (actions != null) {
                            val action = actions.first().jsonObject
                            when (action["action"]?.jsonPrimitive?.content) {
                                "ACTION_ADD_PLAYLIST" -> {
                                    copies++
                                    if (copyApplied) destinationSongs.addAll(listOf("song-1", "song-2"))
                                    """{"status":"$copyStatus"}"""
                                }

                                "ACTION_ADD_VIDEO" -> {
                                    adds += actions.size
                                    destinationSongs += addedIds(actions)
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
                            playlist(destinationSongs)
                        }
                    respond(response, headers = headersOf(HttpHeaders.ContentType, "application/json"))
                },
            ) { install(ContentNegotiation) { json() } }
        val tube = InnerTube(client, retryDelay = {}).apply { cookie = "SAPISID=test" }
        Settings.replaceSharedForTest(Settings(MapSettings()))
        try {
            val manager = PlaylistImportManager(database, YouTubeRepository(tube))
            val destination = PlaylistEntity(id = "local-cache", name = "Destination", browseId = "PLdestination", isEditable = true)
            database.dao().insert(destination.copy(name = "Renamed during matching"))
            val songs = (1..selectedCount).map { SongItem("song-$it", "Song $it", null, emptyList(), null) }
            val result =
                manager
                    .importVerbose(
                        "Copy",
                        songs,
                        PlaylistImportManager.Destination.EXISTING(destination),
                        sourceYouTubePlaylistId = sourceId,
                    ).getOrThrow()
            assertEquals("Renamed during matching", database.dao().findPlaylistEntity(destination.id)?.name)
            assertEquals(selectedCount, result.importedSongCount)
            assertEquals(expectedCopies, copies)
            assertEquals(expectedAdds, adds)
            assertEquals(songs.map { it.id }, destinationSongs)
            assertEquals(if (copyStatus == "STATUS_FAILED" && copies > 0) 2 else 1, destinationReads)
            assertEquals(selectedCount, database.dao().playlistSongMaps(destination.id, 0).size)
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
