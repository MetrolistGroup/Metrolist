package com.metrolist.android.ui.tv

import android.os.Bundle
import android.view.View
import android.widget.TextView
import androidx.compose.ui.unit.dp
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.metrolist.android.R
import com.metrolist.android.playback.PlayerConnection
import com.metrolist.android.ui.utils.playSong
import com.metrolist.android.viewmodels.HomeViewModel
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.model.EpisodeItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.model.toSongItem
import com.metrolist.shared.ui.screens.HomeContentText
import com.metrolist.shared.viewmodels.HomeViewModel.HomeUiState
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.activityViewModel

/**
 * TV Home. It shows the shelves of the phone Home screen from the same [HomeViewModel], Speed dial
 * first. Songs and episodes play as they do on the phone; albums, artists, playlists and podcasts
 * open their detail screens, and browse items do nothing until the TV interface has a screen for them.
 */
class TvHomeFragment : Fragment(R.layout.tv_home_fragment) {
    private val viewModel: HomeViewModel by activityViewModel()
    private val playerConnection: PlayerConnection by inject()
    private val database: MusicDatabase by inject()

    private lateinit var shelfView: TvShelfView
    private lateinit var status: TextView
    private lateinit var defaultFocus: TvDefaultFocus

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        shelfView = view.findViewById(R.id.tv_home_shelves)
        status = view.findViewById(R.id.tv_home_status)
        defaultFocus = TvDefaultFocus(view)
        shelfView.onCardClick = ::onCardClick
        shelfView.onNearEnd = viewModel.shared::loadMoreSections
        status.setOnClickListener { viewModel.shared.refresh {} }

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(viewModel.shared.uiState, cachedSongIdsWhileOffline()) { state, cached -> state to cached }
                    .collect { (state, cached) -> render(state, cached) }
            }
        }
    }

    private fun render(
        state: HomeUiState,
        cachedSongIds: Set<String>?,
    ) {
        val shelves =
            viewModel.shared.shelfCache
                .build(state, homeContentText(), resources.configuration.screenWidthDp.dp)
                .toTvShelves(cachedSongIds)
        shelfView.submitShelves(shelves)
        val hasContent = shelves.any { it.cards.isNotEmpty() }
        val message =
            when {
                hasContent -> null
                state.showLoadingPlaceholder -> R.string.loading
                cachedSongIds != null -> R.string.home_offline_empty
                state.error != null -> R.string.home_load_failed
                else -> null
            }
        val retryable = !hasContent && message != null && message != R.string.loading
        status.visibility = if (message == null) View.GONE else View.VISIBLE
        status.isFocusable = retryable
        status.isClickable = retryable
        if (message != null) {
            status.setText(message)
            if (retryable) defaultFocus.onDataArrived(hasData = true) { status }
        }
        defaultFocus.onDataArrived(hasContent, shelfView::defaultFocusTarget)
    }

    private fun onCardClick(
        shelfId: String,
        card: TvCard,
    ) {
        when (val item = card.payload) {
            is SongItem -> {
                if (shelfId == SPEED_DIAL_SHELF) {
                    playerConnection.startRadio(item)
                } else {
                    playSong(item, playerConnection, viewLifecycleOwner.lifecycleScope)
                }
            }

            is EpisodeItem -> {
                playSong(item.toSongItem(), playerConnection, viewLifecycleOwner.lifecycleScope)
            }

            // Browse items have no TV screen yet.
            else -> {
                if (item is YTItem) openTvItem(item)
            }
        }
    }

    /** Cached audio ids while offline, null while online. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun cachedSongIdsWhileOffline(): Flow<Set<String>?> =
        PlaybackNetworkStateStore.state
            .map { !it.connected }
            .distinctUntilChanged()
            .flatMapLatest { offline ->
                if (offline) database.dao().cachedAudioIds().map { it.toSet() } else flowOf(null)
            }

    private fun homeContentText() =
        HomeContentText(
            moodsAndGenres = getString(R.string.mood_and_genres),
            speedDial = getString(R.string.speed_dial),
            newReleases = getString(R.string.new_releases),
            similarTo = getString(R.string.similar_to),
            podcastsForYou = getString(R.string.podcasts_for_you),
            charts = getString(R.string.most_viewed_videos),
            albumCharts = getString(R.string.albums),
            editorialPlaylists = getString(R.string.filter_featured_playlists),
            recapPlaylists = getString(R.string.recap),
            shuffle = getString(R.string.shuffle),
            playAll = getString(R.string.play),
            keepListening = getString(R.string.keep_listening),
            quickPicks = getString(R.string.quick_picks),
            forgottenFavorites = getString(R.string.forgotten_favorites),
            loading = getString(R.string.loading),
            tryAgain = getString(R.string.retry),
            homeUnavailable = getString(R.string.home_unavailable),
        )

    private companion object {
        const val SPEED_DIAL_SHELF = "speed_dial"
    }
}
