package com.metrolist.shared.api

import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.models.response.BrowseResponse
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.PlaylistSharing
import com.metrolist.shared.settings.Settings
import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlaylistHeaderTest {
    @Test
    fun featuredPlaylistContinuationsKeepTheResponseVisitorDuringARegionOverride() =
        runBlocking {
            val captured = fixture("visitor")
            val client =
                HttpClient(
                    MockEngine { request ->
                        val body = Json.parseToJsonElement((request.body as TextContent).text).jsonObject
                        val response =
                            if (body["continuation"]?.jsonPrimitive?.contentOrNull == null) {
                                captured.getValue("first")
                            } else {
                                val context = body.getValue("context").jsonObject
                                val visitor =
                                    context
                                        .getValue("client")
                                        .jsonObject["visitorData"]
                                        ?.jsonPrimitive
                                        ?.content
                                captured.getValue(if (visitor == "page-visitor") "continuation" else "withoutVisitor")
                            }
                        respond(response.toString(), headers = headersOf(HttpHeaders.ContentType, "application/json"))
                    },
                ) { install(ContentNegotiation) { json() } }
            val tube =
                InnerTube(client, retryDelay = {}).apply {
                    visitorData = "unrelated-visitor"
                    regionOverrideActive = true
                }
            Settings.replaceSharedForTest(Settings(MapSettings()))
            try {
                val session = tube.sessionSnapshot()
                val repository = YouTubeRepository(tube)
                val first = repository.getPlaylistPageData("RDCLAK5uy_kJWGcrtTC_zrbD6rKkBvOcht_vzijhX1A", applyContentFilters = false)
                val complete = repository.completePlaylistPage(first, applyContentFilters = false)
                assertEquals(listOf("first-song", "last-song"), complete.songs.map { it.id })
                assertFalse(complete.hasMore)
                assertEquals(session, tube.sessionSnapshot())
            } finally {
                Settings.replaceSharedForTest(null)
                tube.close()
                client.close()
            }
        }

    @Test
    fun publicUserPlaylistKeepsFacepileAndAllStatistics() {
        val playlist = parse(fixture("user"))
        assertEquals("WOOF", playlist.title)
        assertEquals("Hann", playlist.author)
        assertEquals("UCOdhZ1tDraXdiU3Y6HskbhQ", playlist.authorId)
        assertTrue(assertNotNull(playlist.authorThumbnail).startsWith("https://yt3.ggpht.com/"))
        assertEquals("140 views", playlist.viewCount)
        assertEquals("16 tracks", playlist.songCount)
        assertEquals("57 minutes", playlist.durationText)
        assertNotNull(playlist.thumbnail)
        assertFalse(playlist.isEditable)
    }

    @Test
    fun curatedPlaylistHasAnUnlinkedCreatorAndNoViews() {
        val playlist = parse(fixture("curated"))
        assertEquals("YouTube Music", playlist.author)
        assertNull(playlist.authorId)
        assertNull(playlist.authorThumbnail)
        assertNull(playlist.viewCount)
        assertEquals("265 songs", playlist.songCount)
        assertEquals("7+ hours", playlist.durationText)
        assertEquals("Throw it back to the essentials throughout the decades.", playlist.description)
    }

    @Test
    fun largePlaylistRetainsTheServerTotalBeforeTracksLoad() {
        val playlist = parse(fixture("large"))
        assertEquals("Redlist - Music Charts", playlist.author)
        assertEquals("UCo7i93EtJhQub3SDKrtIAPA", playlist.authorId)
        assertEquals("396K views", playlist.viewCount)
        assertEquals("500 tracks", playlist.songCount)
        assertEquals("34+ hours", playlist.durationText)
        assertNotNull(playlist.description)
    }

    @Test
    fun straplineAndEditableHeadersKeepCreatorEndpointsAndArtwork() {
        val album = fixture("album")
        val header =
            album["contents"]!!
                .jsonObject["twoColumnBrowseResultsRenderer"]!!
                .jsonObject["tabs"]!!
                .jsonArray
                .first()
                .jsonObject["tabRenderer"]!!
                .jsonObject["content"]!!
                .jsonObject["sectionListRenderer"]!!
                .jsonObject["contents"]!!
                .jsonArray
                .first()
                .jsonObject["musicResponsiveHeaderRenderer"]!!
                .jsonObject
        for (wrapper in listOf(
            """{"header":{"musicResponsiveHeaderRenderer":$header}}""",
            """{"header":{"musicEditablePlaylistDetailHeaderRenderer":{"header":{"musicResponsiveHeaderRenderer":$header}}}}""",
        )) {
            val playlist = parse(decodeYouTubeJson(wrapper))
            assertEquals("Fat Dog", playlist.author)
            assertEquals("UCZD6H27aZwvim4h72mbGVMg", playlist.authorId)
            assertNotNull(playlist.authorThumbnail)
            assertNotNull(playlist.thumbnail)
            assertEquals("9 songs", playlist.songCount)
            assertEquals("33 minutes", playlist.durationText)
        }
    }

    @Test
    fun legacyHeadersKeepLocalizedStatisticsAndLinkedCreators() {
        val playlist =
            parse(
                decodeYouTubeJson(
                    """
                    {"header":{"musicDetailHeaderRenderer":{
                      "title":{"simpleText":"Public playlist"},
                      "thumbnail":{"croppedSquareThumbnailRenderer":{"thumbnail":{"thumbnails":[{"url":"https://example.com/cover"}]}}},
                      "subtitle":{"runs":[{"text":"Playlist"},{"text":" • "},{"text":"Creator 123","navigationEndpoint":{"browseEndpoint":{"browseId":"UCcreator"}}},{"text":" • "},{"text":"2026"}]},
                      "secondSubtitle":{"simpleText":"38 tys. wyświetleń • 35 utworów • 1 godzina, 41 minut"},
                      "description":{"runs":[{"text":"Description"}]}
                    }}}
                    """.trimIndent(),
                ),
            )
        assertEquals("Creator 123", playlist.author)
        assertEquals("UCcreator", playlist.authorId)
        assertEquals("38 tys. wyświetleń", playlist.viewCount)
        assertEquals("35 utworów", playlist.songCount)
        assertEquals("1 godzina, 41 minut", playlist.durationText)
        assertEquals("https://example.com/cover", playlist.thumbnail)
        assertEquals("Description", playlist.description)
    }

    @Test
    fun creatorRepeatedInStatisticsOnlyAppearsAsTheAuthor() {
        for (author in listOf("Creator", "Creator 123")) {
            val playlist =
                parse(
                    decodeYouTubeJson(
                        """{"header":{"musicDetailHeaderRenderer":{
                      "title":{"simpleText":"Public playlist"},
                      "subtitle":{"simpleText":"Playlist • $author • 2026"},
                      "secondSubtitle":{"simpleText":"$author • 35 songs • 41 minutes"}
                    }}}""",
                    ),
                )
            assertEquals(author, playlist.author)
            assertNull(playlist.viewCount)
            assertEquals("35 songs", playlist.songCount)
            assertEquals("41 minutes", playlist.durationText)
        }
    }

    @Test
    fun subtitleCanSupplyStatisticsWithoutInventingAnAuthorOrDuration() {
        val playlist =
            parse(
                decodeYouTubeJson(
                    """{"header":{"musicResponsiveHeaderRenderer":{"title":{"simpleText":"Playlist"},"subtitle":{"simpleText":"Playlist • 2026 • 25 Aufrufe • 2 Titel • 5 Minuten"}}}}""",
                ),
            )
        assertNull(playlist.author)
        assertEquals("25 Aufrufe", playlist.viewCount)
        assertEquals("2 Titel", playlist.songCount)
        assertEquals("5 Minuten", playlist.durationText)
        val missing = parse(decodeYouTubeJson("""{"header":{"musicResponsiveHeaderRenderer":{"title":{"simpleText":"Playlist"}}}}"""))
        assertNull(missing.songCount)
        assertNull(missing.durationText)
    }

    @Test
    fun customCoverRefreshKeepsTheSignedThumbnailUrl() {
        val id = "PL0lWidlklHD3QbacsbO-eN3vYHLrqjGJ3"
        val path = "https://i.ytimg.com/pl_c/$id/studio_square_thumbnail.jpg"
        val fresh = "$path?sqp=CPD8lNkG-oaymwEKCMAWENQMIABIWqLzl_8DBgjHlLPDBg&rs=AMzJL3l-miP5JzYyIYWOyBX2Lbfgr6CK-w"
        val response =
            repositoryJson.decodeFromString<BrowseResponse>(
                """{"microformat":{"microformatDataRenderer":{"thumbnail":{"thumbnails":[{"url":"$fresh","width":2880,"height":1620}]}}}}""",
            )
        assertEquals(id, YouTubePlaylistParser.customCoverPlaylistId("$path?sqp=old&rs=old"))
        assertNull(YouTubePlaylistParser.customCoverPlaylistId(path.replace("i.ytimg.com", "example.com")))
        assertEquals(fresh, YouTubePlaylistParser.microformatThumbnail(response))
    }

    @Test
    fun ownLegacyPlaylistAndMicroformatFallbackKeepExistingMetadata() {
        val own =
            parse(
                decodeYouTubeJson(
                    """{"header":{"musicEditablePlaylistDetailHeaderRenderer":{"header":{"musicDetailHeaderRenderer":{"title":{"simpleText":"Own playlist"},"subtitle":{"simpleText":"You"},"secondSubtitle":{"simpleText":"2 songs"}}}}}}""",
                ),
            )
        assertTrue(own.isEditable)
        assertEquals("You", own.author)
        assertEquals("2 songs", own.songCount)
        assertNull(own.durationText)
        val fallback =
            parse(
                decodeYouTubeJson(
                    """{"microformat":{"microformatDataRenderer":{"title":"Fallback title","description":"Description","thumbnail":{"thumbnails":[{"url":"https://example.com/cover"}]}}}}""",
                ),
            )
        assertEquals("Fallback title", fallback.title)
        assertEquals("Description", fallback.description)
        assertEquals("https://example.com/cover", fallback.thumbnail)
    }

    @Test
    fun collaborativePlaylistNamesItsCollaborators() {
        val header =
            """{"musicResponsiveHeaderRenderer":{"title":{"runs":[{"text":"collaborative"}]},"facepile":{"avatarStackViewModel":{"avatars":[{"avatarViewModel":{"image":{"sources":[{"url":"https://yt3.ggpht.com/a=s48"}]}}}],"decoratedText":{"content":" "},"rendererContext":{"accessibilityContext":{"label":"YTMUser"},"commandContext":{"onTap":{"innertubeCommand":{"showEngagementPanelEndpoint":{"identifier":{"tag":"PAplaylist_collaborate"}}}}}}}},"secondSubtitle":{"runs":[{"text":"2 tracks"},{"text":" • "},{"text":"7 minutes, 8 seconds"}]}}}"""
        val visited = decodeYouTubeJson("""{"contents":{"twoColumnBrowseResultsRenderer":{"tabs":[$header]}}}""")
        assertEquals("YTMUser", parse(visited).author)
        assertEquals("2 tracks", parse(visited).songCount)
        assertEquals(PlaylistSharing(isOwner = false, isPrivate = false, collaborators = "YTMUser"), YouTubePlaylistParser.sharing(visited))

        fun owned(privacy: String) =
            decodeYouTubeJson(
                """{"contents":{"twoColumnBrowseResultsRenderer":{"tabs":[{"musicEditablePlaylistDetailHeaderRenderer":{"header":{"musicResponsiveHeaderRenderer":{"title":{"runs":[{"text":"Mine"}]}}},"editHeader":{"musicPlaylistEditHeaderRenderer":{"privacy":"$privacy"}}}}]}}}""",
            )
        assertEquals(
            PlaylistSharing(isOwner = true, isPrivate = true, collaborators = null),
            YouTubePlaylistParser.sharing(owned("PRIVATE")),
        )
        assertEquals(
            PlaylistSharing(isOwner = true, isPrivate = false, collaborators = null),
            YouTubePlaylistParser.sharing(owned("UNLISTED")),
        )
    }

    private fun fixture(name: String): JsonObject {
        val text = checkNotNull(javaClass.getResourceAsStream("/youtube/playlist-header-$name.json")).bufferedReader().use { it.readText() }
        return decodeYouTubeJson(text)
    }

    private fun parse(raw: JsonObject): PlaylistItem {
        val response = repositoryJson.decodeFromJsonElement<BrowseResponse>(raw)
        return YouTubePlaylistParser
            .parsePlaylistSections(response, YouTubeResponseParser.parseBrowseResponse(response), "PLtest")
            .getValue("header")
            .single() as PlaylistItem
    }
}
