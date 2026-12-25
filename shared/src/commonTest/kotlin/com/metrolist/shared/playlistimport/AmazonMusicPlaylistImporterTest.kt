package com.metrolist.shared.playlistimport

import com.metrolist.shared.settings.Settings
import com.russhwolf.settings.MapSettings
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockEngineConfig
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs

class AmazonMusicPlaylistImporterTest {
    @Test
    fun readsEveryEmbedTrackAndRejectsIncompleteLists() =
        runTest {
            val requests = mutableListOf<String>()
            var html = EMBED
            val client =
                HttpClient(
                    MockEngine(
                        MockEngineConfig().apply {
                            dispatcher = StandardTestDispatcher(testScheduler)
                            addHandler { request ->
                                requests += request.url.toString()
                                val curated = "B0DH4YKZRJ" in request.url.toString()
                                if (curated && request.url.parameters["musicTerritory"] != "DE") {
                                    respond("", HttpStatusCode.NotFound)
                                } else {
                                    respond(html)
                                }
                            }
                        },
                    ),
                )
            Settings.replaceSharedForTest(Settings(MapSettings()))
            AmazonMusicPlaylistImporter.resetClientForTests(client)
            try {
                val user = "https://music.amazon.com/user-playlists/c7620e5f5d2a45b69af35dff06e3ef4dc2a0"
                val playlist = AmazonMusicPlaylistImporter.loadPlaylist(user).getOrThrow()
                assertEquals("90s HITS | R&B", playlist.title)
                assertEquals("https://m.media-amazon.com/images/I/cover._SY176_.jpg", playlist.coverUrl)
                assertEquals(
                    listOf("No Scrubs" to "TLC", "Don't Let Go (Love)" to "En Vogue & Friends"),
                    playlist.tracks.map { it.title to it.artist },
                )
                assertEquals("https://music.amazon.com/embed/c7620e5f5d2a45b69af35dff06e3ef4dc2a0", requests.single())

                val curated = "https://music.amazon.de/playlists/B0DH4YKZRJ?musicTerritory=US"
                assertEquals(playlist.tracks, AmazonMusicPlaylistImporter.loadPlaylist(curated).getOrThrow().tracks)

                val album = AmazonMusicPlaylistImporter.loadPlaylist("https://music.amazon.com/albums/B0025ZS3YS").getOrThrow()
                assertEquals(setOf("90s HITS | R&B"), album.tracks.map { it.album }.toSet())

                html = EMBED.replace("aria-setsize=\"2\"", "aria-setsize=\"3\"")
                val incomplete = AmazonMusicPlaylistImporter.loadPlaylist(user).exceptionOrNull()
                assertEquals(ImportErrorKey.IncompleteSource, assertIs<ImportException>(incomplete).errorKey)
            } finally {
                AmazonMusicPlaylistImporter.resetClientForTests()
                Settings.replaceSharedForTest(null)
                client.close()
            }
        }

    private companion object {
        // Reduced from music.amazon.com/embed, December 2026.
        val EMBED =
            """
            <img id="_tracking_pix" src="https://example.invalid/noImg.png">
            <img src="https://m.media-amazon.com/images/I/cover._SY176_.jpg" class="" alt="Cover Art">
            <a id="contentTitle" href="https://music.amazon.com/x" class="refLink white">90s HITS | R&amp;B</a>
            <ul id="tracksContainer" role="list" aria-label="Songs">
            <li class="trackItem albumTrackItem trackList" data-asin="B0" id="trackId_0" aria-setsize="2">
              <div class="trackContent container truncate">
                <div class="trackListTitle truncate">
                  <a href="https://music.amazon.com/albums/B0?trackAsin&#x3D;B0&amp;ref&#x3D;x" target="_blank" class="refLink white" aria-label="song">
                    No Scrubs
                  </a>
                </div>
                <div class="trackListArtist truncate">
                  <a href="https://music.amazon.com/artists/B1" target="_blank" class="refLink grey" aria-label="artist">
                    TLC
                  </a>
                </div>
              </div>
            </li>
            <li class="trackItem albumTrackItem trackList" data-asin="B1" id="trackId_1" aria-setsize="2">
              <div class="trackContent container truncate">
                <div class="trackListTitle truncate">
                  <a href="https://music.amazon.com/albums/B0?trackAsin&#x3D;B1&amp;ref&#x3D;x" target="_blank" class="refLink white" aria-label="song">
                    Don&#x27;t Let Go (Love)
                  </a>
                </div>
                <div class="trackListArtist truncate">
                  <a href="https://music.amazon.com/artists/B1" target="_blank" class="refLink grey" aria-label="artist">
                    En Vogue &amp; Friends
                  </a>
                </div>
              </div>
            </li>
            </ul>
            """.trimIndent()
    }
}
