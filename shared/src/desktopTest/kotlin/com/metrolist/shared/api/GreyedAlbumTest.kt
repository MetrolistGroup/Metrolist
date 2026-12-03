package com.metrolist.shared.api

import com.metrolist.innertubex.InnerTube
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.http.HttpHeaders
import io.ktor.http.content.TextContent
import io.ktor.http.headersOf
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class GreyedAlbumTest {
    @Test
    fun albumYearSurvivesVisitorPublicationButRejectsAnAccountSwitch() =
        runBlocking {
            val album = checkNotNull(javaClass.getResourceAsStream("/youtube/greyed-album.json")).bufferedReader().use { it.readText() }
            for (switchAccount in listOf(false, true)) {
                lateinit var tube: InnerTube
                val client =
                    HttpClient(
                        MockEngine {
                            tube.visitorData = "published-visitor"
                            if (switchAccount) tube.dataSyncId = "other-account"
                            respond(album, headers = headersOf(HttpHeaders.ContentType, "application/json"))
                        },
                    ) { install(ContentNegotiation) { json() } }
                tube = InnerTube(client, retryDelay = {}).apply { replaceSession("SAPISID=test", null, "personal", "0", true) }
                try {
                    val repository = YouTubeRepository(tube)
                    if (switchAccount) {
                        assertFailsWith<CancellationException> { repository.getAlbumYear(ALBUM_ID) }
                    } else {
                        assertEquals(2016, repository.getAlbumYear(ALBUM_ID))
                    }
                } finally {
                    tube.close()
                    client.close()
                }
            }
        }

    @Test
    fun albumFallsBackToItsBrowseShelfAndKeepsPremiumUpsellTracksPlayable() =
        runBlocking {
            val album = checkNotNull(javaClass.getResourceAsStream("/youtube/greyed-album.json")).bufferedReader().use { it.readText() }
            val client =
                HttpClient(
                    MockEngine { request ->
                        val browseId =
                            (request.body as? TextContent)
                                ?.text
                                ?.let {
                                    Json
                                        .parseToJsonElement(it)
                                        .jsonObject["browseId"]
                                        ?.jsonPrimitive
                                        ?.content
                                }
                        // The album's playlist is empty even though its browse shelf still has track IDs and durations.
                        respond(if (browseId == ALBUM_ID) album else "{}", headers = headersOf(HttpHeaders.ContentType, "application/json"))
                    },
                ) { install(ContentNegotiation) { json() } }
            try {
                val page = assertNotNull(YouTubeRepository(InnerTube(client)).getAlbum(ALBUM_ID))
                assertEquals(10, page.songs.size)
                assertTrue(page.songs.none { it.isUnavailable })
                assertEquals((1..10).toList(), page.songs.map { it.trackNumber })
                assert(page.songs.all { it.artists.isNotEmpty() && it.album?.id == ALBUM_ID })
            } finally {
                client.close()
            }
        }

    private companion object {
        const val ALBUM_ID = "MPREb_W5dnW0IWbjr"
    }
}
