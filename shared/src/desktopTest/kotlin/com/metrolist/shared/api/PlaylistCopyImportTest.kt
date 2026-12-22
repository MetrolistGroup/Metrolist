package com.metrolist.shared.api

import com.metrolist.innertubex.InnerTube
import com.metrolist.shared.db.entities.PlaylistEntity
import com.metrolist.shared.db.getDatabaseBuilder
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playlistimport.ImportErrorKey
import com.metrolist.shared.playlistimport.ImportException
import com.metrolist.shared.playlistimport.PlaylistImportFallbackTitles
import com.metrolist.shared.playlistimport.PlaylistImportManager
import com.metrolist.shared.playlistimport.PlaylistImportManager.CsvTrack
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
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Test
import java.nio.file.Files
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertIs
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
            val client =
                HttpClient(
                    MockEngine { request ->
                        val body = (request.body as TextContent).text
                        if ("cdefghijklm" in body) return@MockEngine respond("", HttpStatusCode.BadGateway)
                        val payload = if ("abcdefghijk" in body && truncated.getAndSet(false)) "{" else queue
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
                val matches =
                    manager.resolveImportTracks(
                        listOf(direct, missing, local, file, direct),
                        PlaylistImportManager.Destination.NewLocal,
                        provider = null,
                    )
                assertEquals(listOf(direct, local, direct), matches.map { it.first })
                assertEquals(listOf("abcdefghijk", "file:///song.flac", "abcdefghijk"), matches.map { it.second.id })
                assertEquals("Local name", matches.first().second.title)
                assertEquals("Recording", matches.first().second.canonicalTitle)
                assertTrue(matches[1].second.isLocal)

                val unreachable = direct.copy(videoId = "cdefghijklm")
                val failure =
                    assertFailsWith<ImportException> {
                        manager.resolveImportTracks(
                            listOf(direct, unreachable),
                            PlaylistImportManager.Destination.NewLocal,
                            provider = null,
                        )
                    }
                assertEquals(ImportErrorKey.ResolutionFailed, failure.errorKey)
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
