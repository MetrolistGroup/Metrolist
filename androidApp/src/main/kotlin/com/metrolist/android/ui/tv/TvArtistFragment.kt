package com.metrolist.android.ui.tv

import android.widget.Toast
import androidx.compose.runtime.snapshotFlow
import androidx.core.os.bundleOf
import androidx.lifecycle.lifecycleScope
import com.metrolist.android.R
import com.metrolist.android.playback.PlayerConnection
import com.metrolist.android.viewmodels.ArtistViewModel
import com.metrolist.shared.model.ArtistItem
import com.metrolist.shared.model.ArtistPageResult
import com.metrolist.shared.model.EpisodeItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.model.toSongItem
import com.metrolist.shared.playback.fullArtistShelfQueue
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.ui.components.CollectionPreviews
import com.metrolist.shared.viewmodels.ArtistViewModel.ArtistUiState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel
import org.koin.core.parameter.parametersOf

/** Artist detail on TV. It uses the phone's [ArtistViewModel] and lists the artist's shelves under their titles. */
class TvArtistFragment : TvDetailFragment() {
    private val artistId: String get() = requireArguments().getString(ARG_ID).orEmpty()
    private val viewModel: ArtistViewModel by viewModel { parametersOf(artistId) }
    private val playerConnection: PlayerConnection by inject()

    private var state = ArtistUiState()
    private var listed: List<TvTrackListItem> = emptyList()

    /** The shelf an item came from, so a tapped song plays that shelf's queue. */
    private class ShelfItem(
        val section: String,
        val item: YTItem,
    )

    override fun states(): Flow<TvDetailState> =
        combine(
            viewModel.shared.uiState,
            snapshotFlow { viewModel.shared.subscription.isSubscribed },
        ) { ui, subscribed ->
            state = ui
            val info = ui.artistInfo
            val shown = info ?: CollectionPreviews.artist(artistId)
            val items =
                ui.sections
                    .filterKeys { it != HEADER_SECTION }
                    .flatMap { (title, shelf) ->
                        if (shelf.isEmpty()) {
                            emptyList()
                        } else {
                            listOf<TvTrackListItem>(TvTrackListItem.Header("section/$title", title)) +
                                shelf.toTrackItems("artist/$title") { ShelfItem(title, it) }
                        }
                    }
            listed = items
            TvDetailState(
                title = shown?.title.orEmpty(),
                subtitle = shown?.let { listOfNotNull(it.subscribers, it.monthlyListeners).joinToString(" • ") },
                imageUrl = shown?.thumbnail ?: shown?.banner,
                items = items,
                saveLabel =
                    if (info == null) {
                        null
                    } else if (subscribed) {
                        R.string.subscribed
                    } else {
                        R.string.subscribe
                    },
                canPlay = info != null,
                status =
                    when {
                        items.isNotEmpty() -> null
                        ui.isLoading -> getString(R.string.loading)
                        else -> ui.errorMessage?.takeIf(String::isNotBlank) ?: getString(R.string.error_occurred)
                    },
                retryable = items.isEmpty() && !ui.isLoading,
            )
        }

    override fun onPlay() = playArtistSongs(shuffle = false)

    override fun onShuffle() = playArtistSongs(shuffle = true)

    private fun playArtistSongs(shuffle: Boolean) {
        val artist: ArtistItem = state.artistInfo ?: return
        val loaded = ArtistPageResult(state.sections, state.sectionBrowseIds)
        val context = requireContext().applicationContext
        lifecycleScope.launch {
            val songs =
                GlobalYouTubeRepository.instance.getArtistSongs(artist.id, loaded) {
                    Toast.makeText(context, R.string.error_occurred, Toast.LENGTH_SHORT).show()
                }
            if (songs.isEmpty()) return@launch
            if (shuffle) {
                playerConnection.shuffleQueue(songs, artist.title, songsOnly = true)
            } else {
                playerConnection.playQueue(songs, 0, artist.title, shuffleModeEnabled = false, songsOnly = true)
            }
        }
    }

    override fun onSave() {
        val context = requireContext().applicationContext
        viewModel.shared.toggleSubscription {
            Toast.makeText(context, R.string.error_occurred, Toast.LENGTH_SHORT).show()
        }
    }

    override fun onItemClick(card: TvCard) {
        val shelfItem = card.payload as? ShelfItem ?: return
        val item = shelfItem.item
        when (item) {
            is SongItem -> {
                lifecycleScope.launch {
                    val tracks = fullArtistShelfQueue(item, shelfItem.section, state.sections, state.sectionBrowseIds)
                    playerConnection.playQueue(tracks, startIndex = tracks.indexOfFirst { it.id == item.id }, finite = true)
                }
            }

            else -> {
                if (!openTvItem(item) && item is EpisodeItem) {
                    playerConnection.playSong(item.toSongItem(), "")
                }
            }
        }
    }

    /** Loads the next page of the shelf that holds the focused row. */
    override fun onNearEnd(position: Int) {
        val section =
            listed
                .take(position + 1)
                .lastOrNull { it is TvTrackListItem.Header }
                ?.let { (it as TvTrackListItem.Header).title } ?: return
        if (section in state.loadableSections && section !in state.failedSections) viewModel.shared.loadSection(section)
    }

    override fun onRetry() = viewModel.shared.refresh {}

    companion object {
        private const val ARG_ID = "id"
        private const val HEADER_SECTION = "header"

        fun newInstance(artistId: String) = TvArtistFragment().apply { arguments = bundleOf(ARG_ID to artistId) }
    }
}
