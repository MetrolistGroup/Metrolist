/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.desktop.state.content

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.metrolist.desktop.state.app.AppState
import com.metrolist.desktop.state.app.DesktopNavigation
import com.metrolist.desktop.state.app.UiState
import com.metrolist.desktop.state.playback.PlayerState
import com.metrolist.innertubex.utils.YouTubeUrlParser
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.search_history_removal_failed
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.ArtistItem
import com.metrolist.shared.model.SearchFilter
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.musiclink.MusicLinkTarget
import com.metrolist.shared.musiclink.PendingPlaylistImport
import com.metrolist.shared.musiclink.parseExternalMusicLink
import com.metrolist.shared.musiclink.playlistTarget
import com.metrolist.shared.playlist.PlaylistCollaboration
import com.metrolist.shared.ui.navigation.Screen
import com.metrolist.shared.viewmodels.SearchViewModel
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString

object SearchState {
    private val controller by lazy {
        SearchViewModel(AppState.scope)
    }
    var uiState by mutableStateOf(controller.uiState.value)
        private set

    val selectedSearchFilter get() = uiState.selectedFilter
    val currentSearchQuery get() = uiState.query
    val searchHistory get() = uiState.searchHistory
    val searchSuggestions get() = uiState.searchSuggestions

    /** Replaces a pasted link in the top bar field once it opened or became a normal search. The field clears it after use. */
    var musicLinkReplacement by mutableStateOf<String?>(null)

    init {
        AppState.scope.launch {
            controller.uiState.collect { state ->
                val previous = uiState
                val failed = state.historyMutationFailures > previous.historyMutationFailures
                uiState = state
                state.musicLinkTarget?.let { target ->
                    // A link that finishes after the user left search must not pull them away from the page they opened.
                    val isSearchOpen = DesktopNavigation.navigator.state.currentRoute == Screen.Search
                    if (isSearchOpen) openMusicLinkTarget(target) else controller.resetSearch()
                }
                if (previous.isQuerySubmitted && state.isQuerySubmitted && state.query != previous.query &&
                    parseExternalMusicLink(previous.query) != null
                ) {
                    musicLinkReplacement = state.query
                }
                if (failed) {
                    AppState.scope.launch {
                        AppState.snackbarHostState.showSnackbar(getString(Res.string.search_history_removal_failed))
                    }
                }
            }
        }
    }

    fun onQueryChange(query: String) = controller.onQueryChange(query)

    fun removeSearchQuery(query: String) = controller.removeSearchHistoryItem(query)

    fun clearSearchHistory() = controller.clearSearchHistory()

    fun refreshSearchHistory() = controller.refreshSearchHistory()

    fun search(query: String): Boolean {
        val normalized = query.trim()
        if (normalized.isBlank()) return false
        val link = resolveDesktopSearchLink(normalized)
        if (link != null) {
            UiState.showSettings = false
            UiState.showSignIn = false
            UiState.showSwitchChannel = false
            PlaylistAlbumState.selectedLocalPlaylist = null
            controller.resetSearch()
            when (link) {
                is DesktopSearchLink.Podcast -> {
                    PodcastState.fetch(link.id)
                }

                is DesktopSearchLink.Media -> {
                    when (val destination = link.destination) {
                        is YouTubeUrlParser.ParsedUrl.Video -> {
                            PlayerState.playFromId(destination.id)
                        }

                        is YouTubeUrlParser.ParsedUrl.Playlist -> {
                            PlaylistCollaboration.offerInvite(normalized)
                            PlaylistAlbumState.fetchPlaylistData(destination.id)
                        }

                        is YouTubeUrlParser.ParsedUrl.Album -> {
                            PlaylistAlbumState.fetchAlbumData(destination.id)
                        }

                        is YouTubeUrlParser.ParsedUrl.Artist -> {
                            ArtistState.fetchArtistData(destination.id)
                        }
                    }
                }
            }
            return true
        }
        parseExternalMusicLink(normalized)?.playlistTarget()?.let { target ->
            UiState.showSignIn = false
            UiState.showSwitchChannel = false
            openMusicLinkTarget(target)
            return true
        }
        DesktopNavigation.navigate(Screen.Search)
        PodcastState.clear()
        ArtistState.selectedArtistId = null
        PlaylistAlbumState.selectedPlaylistId = null
        PlaylistAlbumState.selectedAlbumId = null
        UiState.showSettings = false
        UiState.showSignIn = false
        UiState.showSwitchChannel = false
        PlaylistAlbumState.selectedLocalPlaylist = null
        controller.searchQuery(normalized)
        return false
    }

    private fun openMusicLinkTarget(target: MusicLinkTarget) {
        controller.resetSearch()
        musicLinkReplacement = ""
        // The search page has nothing left to show, so the link opens from the page before it. Every page change closes
        // the settings, so the playlist importer opens over the current page instead.
        if (target !is MusicLinkTarget.Playlist && DesktopNavigation.navigator.state.currentRoute == Screen.Search) {
            DesktopNavigation.goBack()
        }
        when (target) {
            is MusicLinkTarget.Item -> {
                when (val item = target.item) {
                    is SongItem -> {
                        PlayerState.playTrack(item, listOf(item))
                    }

                    is AlbumItem -> {
                        PlaylistAlbumState.fetchAlbumData(item.id)
                    }

                    is ArtistItem -> {
                        ArtistState.fetchArtistData(item)
                    }

                    else -> {}
                }
            }

            is MusicLinkTarget.Playlist -> {
                PendingPlaylistImport.open(target.url)
                UiState.openPlaylistImportRequested = true
                UiState.showSettings = true
            }

            is MusicLinkTarget.Search -> {
                search(target.query)
            }
        }
    }

    fun updateSearchFilter(filter: SearchFilter?) {
        if (filter == null) controller.clearFilter() else controller.searchFiltered(filter)
    }

    fun loadMoreFilteredResults() = controller.loadMoreFilteredResults()

    fun retryLoadMoreFilteredResults() = controller.retryLoadMoreFilteredResults()

    fun reset() = controller.resetSearch()

    fun close() = controller.close()
}
