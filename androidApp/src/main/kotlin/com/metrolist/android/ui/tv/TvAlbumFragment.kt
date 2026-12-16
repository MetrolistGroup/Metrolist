package com.metrolist.android.ui.tv

import android.os.Bundle
import android.view.View
import android.widget.Toast
import androidx.compose.runtime.snapshotFlow
import androidx.core.os.bundleOf
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.metrolist.android.R
import com.metrolist.android.playback.PlayerConnection
import com.metrolist.android.viewmodels.AlbumViewModel
import com.metrolist.shared.api.playlistPageForPlayback
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.KIND_DOWNLOAD
import com.metrolist.shared.model.AlbumPage
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.withDownloadsPlayable
import com.metrolist.shared.ui.components.CollectionPreviews
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel
import org.koin.core.parameter.parametersOf

/** Album detail on TV. It uses the phone's [AlbumViewModel]. */
class TvAlbumFragment : TvDetailFragment() {
    private val albumId: String get() = requireArguments().getString(ARG_ID).orEmpty()
    private val viewModel: AlbumViewModel by viewModel { parametersOf(albumId) }
    private val playerConnection: PlayerConnection by inject()
    private val database: MusicDatabase by inject()

    private var page: AlbumPage? = null
    private var songs: List<SongItem> = emptyList()

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.favoriteFailed.filter { it }.collect {
                    Toast.makeText(requireContext(), R.string.error_occurred, Toast.LENGTH_SHORT).show()
                    viewModel.consumeFavoriteFailure()
                }
            }
        }
    }

    override fun states(): Flow<TvDetailState> {
        val shared = viewModel.shared
        val downloaded =
            database
                .dao()
                .cachedAudioIdsByKind(KIND_DOWNLOAD)
                .map { it.toSet() }
                .distinctUntilChanged()
        return combine(
            snapshotFlow { shared.albumPage.value },
            snapshotFlow { shared.isLoading.value },
            snapshotFlow { shared.errorMessage.value },
            viewModel.isFavorite,
            downloaded,
        ) { loaded, loading, error, favorite, downloadedIds ->
            page = loaded
            songs = loaded?.songs.orEmpty().withDownloadsPlayable(downloadedIds)
            val album = loaded?.album ?: CollectionPreviews.album(albumId)
            TvDetailState(
                title = album?.title.orEmpty(),
                subtitle = album?.tvSubtitle(),
                imageUrl = album?.thumbnail,
                items = songs.toTrackItems("album"),
                saveLabel =
                    if (loaded == null) {
                        null
                    } else if (favorite) {
                        R.string.saved
                    } else {
                        R.string.save
                    },
                canPlay = songs.isNotEmpty(),
                status =
                    when {
                        loaded == null && error != null -> error.takeIf(String::isNotBlank) ?: getString(R.string.album_load_error)
                        loaded == null && loading -> getString(R.string.loading)
                        loaded == null -> getString(R.string.album_no_songs)
                        else -> null
                    },
                retryable = loaded == null && !loading,
            )
        }
    }

    override fun onPlay() = play(0)

    override fun onShuffle() {
        playerConnection.shuffleQueue(songs, page?.album?.title, finite = true, playlistPage = page?.playlistPage)
    }

    private fun play(index: Int) {
        playerConnection.playQueue(
            songs,
            index,
            page?.album?.title,
            finite = true,
            playlistPage = page?.playlistPageForPlayback(selectedOnly = false),
        )
    }

    override fun onSave() {
        val album = page?.album ?: return
        viewModel.toggleFavorite(album, songs)
    }

    override fun onItemClick(card: TvCard) {
        val index =
            songs.indexOfFirst { it === card.payload }.takeIf { it >= 0 } ?: songs.indexOfFirst { it.id == (card.payload as? SongItem)?.id }
        if (index < 0) return
        play(index)
    }

    override fun onNearEnd(position: Int) = viewModel.shared.loadMore(position)

    override fun onRetry() = viewModel.shared.refresh()

    companion object {
        private const val ARG_ID = "id"

        fun newInstance(albumId: String) = TvAlbumFragment().apply { arguments = bundleOf(ARG_ID to albumId) }
    }
}
