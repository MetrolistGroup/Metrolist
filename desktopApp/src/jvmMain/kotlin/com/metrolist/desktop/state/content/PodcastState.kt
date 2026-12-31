package com.metrolist.desktop.state.content

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.metrolist.desktop.state.app.AppState
import com.metrolist.desktop.state.app.DesktopNavigation
import com.metrolist.desktop.state.playback.PlayerState
import com.metrolist.innertubex.InnerTube
import com.metrolist.shared.api.PodcastUnavailableException
import com.metrolist.shared.api.podcastLoadErrorMessage
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.error_occurred
import com.metrolist.shared.generated.resources.unable_to_update_podcast
import com.metrolist.shared.model.EpisodeItem
import com.metrolist.shared.model.PodcastPage
import com.metrolist.shared.model.toSongItem
import com.metrolist.shared.model.withPlayedUpdate
import com.metrolist.shared.model.withSavedUpdate
import com.metrolist.shared.state.GlobalYouTube
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.state.PodcastLibrary
import com.metrolist.shared.ui.navigation.Screen
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.viewmodels.PodcastPager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString
import org.koin.core.context.GlobalContext

object PodcastState {
    private var loadJob: Job? = null
    private var pager: PodcastPager? = null
    private var pagerSession: InnerTube.SessionSnapshot? = null
    var selectedPodcastId by mutableStateOf<String?>(null)
    var page by mutableStateOf<PodcastPage?>(null)
    var isLoading by mutableStateOf(false)
    var error by mutableStateOf<String?>(null)

    fun fetch(
        podcastId: String,
        addToHistory: Boolean = true,
    ) {
        if (addToHistory) DesktopNavigation.navigate(Screen.Podcast(podcastId))
        PlayerState.exitExpanded()
        selectedPodcastId = podcastId
        ArtistState.selectedArtistId = null
        PlaylistAlbumState.selectedPlaylistId = null
        PlaylistAlbumState.selectedAlbumId = null
        BrowseState.clear()
        loadJob?.cancel()
        pager?.cancel()
        pagerSession = GlobalYouTube.innerTube.sessionSnapshot()
        val loader = PodcastPager(AppState.scope, GlobalYouTubeRepository.instance.podcastPageLoader(podcastId)).also { pager = it }
        page = null
        isLoading = true
        error = null
        loadJob =
            AppState.scope.launch {
                launch {
                    try {
                        val database = GlobalContext.get().get<MusicDatabase>()
                        database.dao().savedPodcastEpisodesByCreateDateAsc().collect { songs ->
                            loader.updateSavedEpisodes(
                                songs.map {
                                    EpisodeItem(id = it.id, title = it.title, thumbnail = it.thumbnailUrl, saved = true)
                                },
                            )
                        }
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        Logger.w("PodcastState", "Saved episode membership loading failed", failure)
                    }
                }
                launch {
                    try {
                        val database = GlobalContext.get().get<MusicDatabase>()
                        PodcastLibrary.signedOutPodcastSaved(database, podcastId).collect(loader::updateSavedPodcast)
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (failure: Exception) {
                        Logger.w("PodcastState", "Saved podcast state loading failed", failure)
                    }
                }
                loader.state.collect { state ->
                    page = state.page
                    isLoading = state.isLoading
                    error = state.error?.let { getString(it.podcastLoadErrorMessage) }
                }
            }
        loader.loadMore()
    }

    fun loadMore() {
        pager?.loadMore()
    }

    fun retry() {
        val podcastId = selectedPodcastId
        // The pager belongs to the account it started with, so signing in needs a new one.
        if (page == null && podcastId != null && pagerSession != GlobalYouTube.innerTube.sessionSnapshot()) {
            fetch(podcastId, addToHistory = false)
        } else {
            pager?.retry()
        }
    }

    fun playAll() {
        val current = page ?: return
        val loadedSession = pagerSession
        val generation = PlayerState.reserveExplicitPlaybackGeneration()
        AppState.scope.launch {
            val complete =
                try {
                    loadPodcastForPlayback(current) { loaded ->
                        withContext(Dispatchers.IO) {
                            val initial = loaded.takeIf { loadedSession == GlobalYouTube.innerTube.sessionSnapshot() }
                            GlobalYouTubeRepository.instance.getPodcast(loaded.podcast.id, initial)
                        }
                    }
                } catch (failure: PodcastUnavailableException) {
                    AppState.snackbarHostState.showSnackbar(getString(failure.podcastLoadErrorMessage))
                    return@launch
                }
            if (PlayerState.explicitPlaybackGeneration != generation) return@launch
            val songs = complete?.episodes?.map { it.toSongItem(current.podcast.title) }.orEmpty()
            val replacementGeneration = PlayerState.playbackReplacementGeneration
            songs.firstOrNull()?.let {
                PlayerState.playTrack(
                    it,
                    songs,
                    advanceGeneration = false,
                    expectedReplacementGeneration = replacementGeneration,
                    title = current.podcast.title,
                )
            }
        }
    }

    fun togglePodcastSaved() {
        val current = page ?: return
        AppState.scope.launch {
            val saved = !current.saved
            val database = GlobalContext.get().get<MusicDatabase>()
            PodcastLibrary
                .setPodcastSaved(database, current.podcast, saved)
                .onSuccess {
                    val latest = page?.takeIf { it.podcast.id == current.podcast.id } ?: return@onSuccess
                    pager?.updatePage { latest.copy(saved = saved) }
                }.onFailure {
                    AppState.snackbarHostState.showSnackbar(getString(Res.string.unable_to_update_podcast))
                }
        }
    }

    fun toggleEpisodeSaved(episode: EpisodeItem) {
        val current = page ?: return
        AppState.scope.launch {
            val database = GlobalContext.get().get<MusicDatabase>()
            PodcastLibrary.setEpisodeSaved(database, episode, !episode.saved).onSuccess { updated ->
                val latest = page?.takeIf { it.podcast.id == current.podcast.id } ?: return@onSuccess
                pager?.updatePage {
                    latest.copy(
                        episodes =
                            latest.episodes.map { currentEpisode ->
                                if (currentEpisode.id == updated.id) currentEpisode.withSavedUpdate(updated) else currentEpisode
                            },
                    )
                }
            }
        }
    }

    fun setEpisodePlayed(
        episode: EpisodeItem,
        played: Boolean,
    ) {
        val current = page ?: return
        AppState.scope.launch {
            val database = GlobalContext.get().get<MusicDatabase>()
            PodcastLibrary
                .setEpisodePlayed(database, episode, played)
                .onSuccess { updated ->
                    val latest = page?.takeIf { it.podcast.id == current.podcast.id } ?: return@onSuccess
                    pager?.updatePage {
                        latest.copy(
                            episodes =
                                latest.episodes.map { currentEpisode ->
                                    if (currentEpisode.id == updated.id) currentEpisode.withPlayedUpdate(updated) else currentEpisode
                                },
                        )
                    }
                }.onFailure {
                    AppState.snackbarHostState.showSnackbar(getString(Res.string.error_occurred))
                }
        }
    }

    fun clear() {
        loadJob?.cancel()
        loadJob = null
        pager?.cancel()
        pager = null
        pagerSession = null
        isLoading = false
        selectedPodcastId = null
        page = null
        error = null
    }
}

internal suspend fun loadPodcastForPlayback(
    page: PodcastPage,
    loadRemaining: suspend (PodcastPage) -> PodcastPage?,
): PodcastPage? = if (page.continuation == null) page else loadRemaining(page)
