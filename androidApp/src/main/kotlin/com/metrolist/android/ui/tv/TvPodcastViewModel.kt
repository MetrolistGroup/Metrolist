package com.metrolist.android.ui.tv

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.model.EpisodeItem
import com.metrolist.shared.model.PodcastPage
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.toSongItem
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.state.PodcastLibrary
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.viewmodels.PodcastPager
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * Holds the [PodcastPager] of one podcast across back stack changes, as the phone's PodcastScreen
 * does for the length of its composition.
 */
class TvPodcastViewModel(
    private val podcastId: String,
    private val database: MusicDatabase,
) : ViewModel() {
    val pager = PodcastPager(viewModelScope, GlobalYouTubeRepository.instance.podcastPageLoader(podcastId))
    private val _isSaving = MutableStateFlow(false)
    val isSaving: StateFlow<Boolean> = _isSaving.asStateFlow()

    init {
        pager.loadMore()
        viewModelScope.launch {
            try {
                database.dao().savedPodcastEpisodesByCreateDateAsc().collect { songs ->
                    pager.updateSavedEpisodes(
                        songs.map { EpisodeItem(id = it.id, title = it.title, thumbnail = it.thumbnailUrl, saved = true) },
                    )
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Logger.w("TvPodcastViewModel", "Saved episode membership loading failed", failure)
            }
        }
    }

    override fun onCleared() {
        pager.cancel()
    }

    /** Every episode of the podcast, newest first. Throws when a page fails to load. */
    suspend fun allEpisodes(): List<SongItem> {
        val songs = mutableListOf<SongItem>()
        GlobalYouTubeRepository.instance.getPodcastPages(podcastId, initialPage = pager.state.value.page).collect { delta ->
            songs += delta.episodes.map { it.toSongItem(delta.podcast.title) }
        }
        return songs
    }

    /** Saves or removes the podcast. [onResult] receives the failure, or null on success. */
    fun toggleSaved(onResult: (Throwable?) -> Unit) {
        val page: PodcastPage = pager.state.value.page ?: return
        if (_isSaving.value) return
        _isSaving.value = true
        viewModelScope.launch {
            val saved = !page.saved
            PodcastLibrary
                .setPodcastSaved(database, page.podcast, saved)
                .onSuccess {
                    pager.updatePage { it.copy(saved = saved) }
                    onResult(null)
                }.onFailure(onResult)
            _isSaving.value = false
        }
    }
}
