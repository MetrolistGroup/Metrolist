/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.desktop.ui.layouts

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import com.metrolist.desktop.state.app.AppState
import com.metrolist.desktop.state.app.UiState
import com.metrolist.desktop.state.content.ArtistState
import com.metrolist.desktop.state.content.BrowseState
import com.metrolist.desktop.state.content.HomeState
import com.metrolist.desktop.state.content.LibraryContentState
import com.metrolist.desktop.state.content.PlaylistAlbumState
import com.metrolist.desktop.state.content.PodcastState
import com.metrolist.desktop.state.content.SearchState
import com.metrolist.desktop.state.playback.PlayerState
import com.metrolist.shared.generated.resources.history
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.ui.navigation.Screen
import kotlinx.coroutines.launch

object LayoutUtils {
    /** Pages that load inside the composition key their load on this, so a refresh keeps their filters and scroll position. */
    var contentRefreshKey by mutableIntStateOf(0)
        private set

    /** Returns the action that reloads [route], or null when the page has nothing to fetch. */
    fun refreshAction(route: Screen): (() -> Unit)? =
        when (route) {
            Screen.Home -> {
                HomeState::refresh
            }

            Screen.Library -> {
                { LibraryContentState.fetchLibraryData(force = true) }
            }

            Screen.History,
            Screen.Statistics,
            -> {
                { contentRefreshKey++ }
            }

            Screen.Search -> {
                if (SearchState.uiState.isQuerySubmitted) ::refreshSearch else null
            }

            is Screen.Artist -> {
                { ArtistState.fetchArtistData(route.id, addToHistory = false) }
            }

            is Screen.AboutArtist -> {
                {
                    ArtistState.fetchArtistData(route.id, addToHistory = false)
                    contentRefreshKey++
                }
            }

            is Screen.Playlist -> {
                if (PlaylistAlbumState.isPlaylistReordering) {
                    null
                } else {
                    { PlaylistAlbumState.fetchPlaylistData(route.id, route.thumbnailHint, addToHistory = false, forceRefresh = true) }
                }
            }

            is Screen.Album -> {
                { PlaylistAlbumState.fetchAlbumData(route.id, addToHistory = false) }
            }

            is Screen.Browse -> {
                {
                    BrowseState.fetchBrowseData(
                        route.browseId,
                        route.params,
                        route.title,
                        addToHistory = false,
                        artistId = route.artistId,
                    )
                }
            }

            is Screen.HomeSection -> {
                // Only an endpoint returns a fresh first page. A continuation extends the items already taken from Home.
                val section = route.section
                if (section?.browseId != null && section.continuation == null) ({ contentRefreshKey++ }) else null
            }

            is Screen.Podcast -> {
                { PodcastState.fetch(route.id, addToHistory = false) }
            }

            is Screen.AutoPlaylist -> {
                refreshAutoPlaylistAction(route.type)
            }

            else -> {
                null
            }
        }

    private fun refreshAutoPlaylistAction(type: String): (() -> Unit)? =
        when (type) {
            LayoutConstants.PlaylistTypes.LIKED -> {
                {
                    AppState.scope.launch { SongLikeState.refreshLikesFromRemote() }
                }
            }

            LayoutConstants.PlaylistTypes.UPLOADED -> {
                { contentRefreshKey++ }
            }

            LayoutConstants.PlaylistTypes.TOP100 -> {
                {
                    PlayerState.refreshHistory()
                }
            }

            // Downloaded and cached songs already follow the files on disk.
            else -> {
                null
            }
        }

    private fun refreshSearch() {
        val filter = SearchState.selectedSearchFilter
        if (filter != null) SearchState.updateSearchFilter(filter) else SearchState.search(SearchState.currentSearchQuery)
    }

    /** Whether [route] is loading. Pages that load inside the composition show their own progress. */
    @Composable
    fun isPageLoading(route: Screen): Boolean =
        when (route) {
            Screen.Home -> {
                HomeState.isHomeLoading
            }

            Screen.Library -> {
                LibraryContentState.isLibraryLoading
            }

            Screen.Search -> {
                SearchState.uiState.isSearching
            }

            is Screen.Artist, is Screen.AboutArtist -> {
                ArtistState.isArtistLoading
            }

            is Screen.Playlist -> {
                PlaylistAlbumState.isPlaylistLoading
            }

            is Screen.Album -> {
                PlaylistAlbumState.isAlbumLoading
            }

            is Screen.Browse -> {
                BrowseState.isBrowseLoading
            }

            is Screen.Podcast -> {
                PodcastState.isLoading && PodcastState.page == null
            }

            is Screen.AutoPlaylist -> {
                route.type == LayoutConstants.PlaylistTypes.LIKED && SongLikeState.isRefreshing.collectAsState().value
            }

            else -> {
                false
            }
        }

    fun syncContentState(route: Screen) {
        PlayerState.exitExpanded()
        UiState.showSignIn = false
        UiState.showSwitchChannel = false
        UiState.showSettings = false

        when (route) {
            is Screen.Artist -> {
                if (ArtistState.loadedArtistId == route.id) {
                    ArtistState.selectedArtistId = route.id
                } else if (ArtistState.selectedArtistId != route.id) {
                    ArtistState.fetchArtistData(route.id, addToHistory = false)
                }
            }

            is Screen.AboutArtist -> {
                if (ArtistState.loadedArtistId == route.id) {
                    ArtistState.selectedArtistId = route.id
                } else if (ArtistState.selectedArtistId != route.id) {
                    ArtistState.fetchArtistData(route.id, addToHistory = false)
                }
            }

            is Screen.Playlist -> {
                if (PlaylistAlbumState.selectedPlaylistId != route.id) {
                    PlaylistAlbumState.fetchPlaylistData(route.id, route.thumbnailHint, addToHistory = false)
                }
            }

            is Screen.Album -> {
                if (!PlaylistAlbumState.restoreAlbum(route.id) && PlaylistAlbumState.selectedAlbumId != route.id) {
                    PlaylistAlbumState.fetchAlbumData(route.id, addToHistory = false)
                }
            }

            is Screen.Browse -> {
                if (
                    BrowseState.selectedBrowseId != route.browseId ||
                    BrowseState.selectedBrowseParams != route.params ||
                    BrowseState.selectedArtistId != route.artistId
                ) {
                    BrowseState.fetchBrowseData(route.browseId, route.params, route.title, addToHistory = false, artistId = route.artistId)
                }
            }

            is Screen.Podcast -> {
                if (PodcastState.selectedPodcastId != route.id) PodcastState.fetch(route.id, addToHistory = false)
            }

            is Screen.AutoPlaylist -> {
                clearContentSelection(clearSearch = false)
                PlaylistAlbumState.selectedLocalPlaylist = route.type
            }

            Screen.Search -> {
                clearContentSelection(clearSearch = false)
            }

            Screen.Home,
            Screen.Library,
            Screen.History,
            Screen.Statistics,
            Screen.ListenTogether,
            -> {
                clearContentSelection(clearSearch = true)
            }

            else -> {
                return
            }
        }
    }

    private fun clearContentSelection(clearSearch: Boolean) {
        PlaylistAlbumState.selectedLocalPlaylist = null
        ArtistState.selectedArtistId = null
        PlaylistAlbumState.selectedPlaylistId = null
        PlaylistAlbumState.selectedPlaylistIdSetter = null
        PlaylistAlbumState.selectedAlbumId = null
        PlaylistAlbumState.selectedAlbumIdSetter = null
        BrowseState.clear()
        PodcastState.clear()
        if (clearSearch) SearchState.reset()
    }
}
