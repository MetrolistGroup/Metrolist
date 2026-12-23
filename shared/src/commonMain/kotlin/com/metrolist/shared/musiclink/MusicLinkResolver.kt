package com.metrolist.shared.musiclink

import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.ArtistItem
import com.metrolist.shared.model.SearchFilter
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.network.bodyAsTextLimited
import com.metrolist.shared.network.createHttpClient
import com.metrolist.shared.playlistimport.IMPORT_USER_AGENT
import com.metrolist.shared.playlistimport.SpotifyUrlPlaylistImporter
import com.metrolist.shared.playlistimport.withImportRequestTimeout
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTube
import com.metrolist.shared.utils.systemCountryCode
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.statement.request
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess

/** Where a Spotify or Apple Music link leads inside Metrolist. */
sealed interface MusicLinkTarget {
    /** The matching YouTube Music song, album or artist. */
    data class Item(
        val item: YTItem,
    ) : MusicLinkTarget

    /** A playlist for the playlist importer, which matches its songs one by one. */
    data class Playlist(
        val url: String,
    ) : MusicLinkTarget

    /** No certain match, so the user picks from the results of this search. */
    data class Search(
        val query: String,
    ) : MusicLinkTarget
}

/** A playlist link needs no lookup. A shortened link returns null until it is expanded. */
fun ExternalMusicLink.playlistTarget(): MusicLinkTarget.Playlist? =
    when (this) {
        is ExternalMusicLink.Spotify -> {
            MusicLinkTarget.Playlist("https://open.spotify.com/playlist/$id").takeIf { type == MusicLinkType.PLAYLIST }
        }

        is ExternalMusicLink.AppleMusic -> {
            val country = storefront?.let { "$it/" }.orEmpty()
            MusicLinkTarget.Playlist("https://music.apple.com/${country}playlist/$id").takeIf { type == MusicLinkType.PLAYLIST }
        }

        is ExternalMusicLink.SpotifyShort -> {
            null
        }
    }

/** Reads a link's public metadata without an account and finds the same music on YouTube Music. */
internal class MusicLinkResolver(
    private val repository: YouTubeRepository,
) {
    private val httpClient: HttpClient by lazy { createHttpClient() }

    suspend fun resolve(link: ExternalMusicLink): MusicLinkTarget =
        link.playlistTarget() ?: when (link) {
            is ExternalMusicLink.SpotifyShort -> resolve(expand(link))
            is ExternalMusicLink.Spotify -> findOnYouTubeMusic(loadMetadata(link))
            is ExternalMusicLink.AppleMusic -> findOnYouTubeMusic(loadMetadata(link))
        }

    private suspend fun expand(link: ExternalMusicLink.SpotifyShort): ExternalMusicLink {
        val destination =
            withImportRequestTimeout {
                httpClient.get(link.url) { header(HttpHeaders.UserAgent, IMPORT_USER_AGENT) }.request.url
            }
        return checkNotNull(parseExternalMusicLink(destination.toString()).takeUnless { it is ExternalMusicLink.SpotifyShort }) {
            "The Spotify short link does not lead to a song, album, artist or playlist"
        }
    }

    private suspend fun loadMetadata(link: ExternalMusicLink.Spotify): MusicLinkMetadata {
        val embedType =
            when (link.type) {
                MusicLinkType.SONG -> "track"
                MusicLinkType.ALBUM -> "album"
                MusicLinkType.ARTIST -> "artist"
                MusicLinkType.PLAYLIST -> "playlist"
            }
        val entity = SpotifyUrlPlaylistImporter.embedEntity(SpotifyUrlPlaylistImporter.loadEmbedState(embedType, link.id))
        return checkNotNull(spotifyLinkMetadata(link.type, entity)) { "Spotify $embedType has no title" }
    }

    private suspend fun loadMetadata(link: ExternalMusicLink.AppleMusic): MusicLinkMetadata {
        val country =
            link.storefront ?: Settings.shared.contentCountry.takeUnless { it == GlobalYouTube.SYSTEM } ?: systemCountryCode()
        val body =
            withImportRequestTimeout {
                val response =
                    httpClient.get(APPLE_LOOKUP_URL) {
                        parameter("id", link.id)
                        if (country.isNotBlank()) parameter("country", country)
                        header(HttpHeaders.UserAgent, IMPORT_USER_AGENT)
                    }
                check(response.status.isSuccess()) { "Apple Music lookup failed (HTTP ${response.status.value})" }
                checkNotNull(response.bodyAsTextLimited(MAX_LOOKUP_BYTES)) { "Apple Music lookup response is too large" }
            }
        return checkNotNull(appleLinkMetadata(link.type, body)) { "Apple Music item not found" }
    }

    private suspend fun findOnYouTubeMusic(metadata: MusicLinkMetadata): MusicLinkTarget {
        val filter =
            when (metadata.type) {
                MusicLinkType.SONG -> SearchFilter.SONG
                MusicLinkType.ALBUM -> SearchFilter.ALBUM
                MusicLinkType.ARTIST -> SearchFilter.ARTIST
                MusicLinkType.PLAYLIST -> error("Playlists open in the importer")
            }
        for (query in metadata.searchQueries) {
            val results = repository.searchFiltered(query, filter, allowOfflineFallback = false, applyContentFilters = false).items
            val match =
                when (metadata.type) {
                    MusicLinkType.SONG -> metadata.matchSong(results.filterIsInstance<SongItem>())
                    MusicLinkType.ALBUM -> metadata.matchAlbum(results.filterIsInstance<AlbumItem>())
                    else -> metadata.matchArtist(results.filterIsInstance<ArtistItem>())
                }
            if (match != null) return MusicLinkTarget.Item(match)
        }
        return MusicLinkTarget.Search(metadata.searchQuery)
    }

    private companion object {
        const val APPLE_LOOKUP_URL = "https://itunes.apple.com/lookup"
        const val MAX_LOOKUP_BYTES = 1024 * 1024
    }
}
