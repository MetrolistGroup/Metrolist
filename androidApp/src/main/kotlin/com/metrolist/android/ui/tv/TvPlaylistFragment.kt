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
import com.metrolist.android.playback.SongDownloadManager
import com.metrolist.android.viewmodels.PlaylistViewModel
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.PlaylistPresentationOptions
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.fromPlaylist
import com.metrolist.shared.ui.components.CollectionPreviews
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel
import org.koin.core.parameter.parametersOf

/** Playlist detail on TV. It uses the phone's [PlaylistViewModel] and plays the playlist in its own order. */
class TvPlaylistFragment : TvDetailFragment() {
    private val playlistId: String get() = requireArguments().getString(ARG_ID).orEmpty()
    private val thumbnailHint: String? get() = requireArguments().getString(ARG_THUMBNAIL)
    private val viewModel: PlaylistViewModel by viewModel {
        parametersOf(playlistId, thumbnailHint ?: CollectionPreviews.playlist(playlistId)?.thumbnail)
    }
    private val playerConnection: PlayerConnection by inject()
    private val downloadManager: SongDownloadManager by inject()

    private var info: PlaylistItem? = null
    private var songs: List<SongItem> = emptyList()

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        super.onViewCreated(view, savedInstanceState)
        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                snapshotFlow { viewModel.operationState.value.message }.filterNotNull().collect {
                    Toast.makeText(requireContext(), it, Toast.LENGTH_SHORT).show()
                    viewModel.consumeOperationMessage()
                }
            }
        }
    }

    override fun states(): Flow<TvDetailState> =
        combine(
            snapshotFlow { viewModel.playlistInfo.value },
            snapshotFlow { viewModel.songs.value },
            snapshotFlow { viewModel.isLoading.value },
            snapshotFlow { viewModel.errorMessage.value },
            snapshotFlow { viewModel.isFavorite.value },
        ) { loadedInfo, loadedSongs, loading, error, favorite ->
            info = loadedInfo
            songs = loadedSongs
            val shown = loadedInfo ?: CollectionPreviews.playlist(playlistId)
            val empty = loadedSongs.isEmpty()
            TvDetailState(
                title = shown?.title.orEmpty(),
                subtitle = shown?.tvSubtitle(),
                imageUrl = shown?.thumbnail ?: thumbnailHint,
                items = loadedSongs.toTrackItems("playlist"),
                saveLabel =
                    if (loadedInfo == null || loadedInfo.isLocal) {
                        null
                    } else if (favorite) {
                        R.string.saved
                    } else {
                        R.string.save
                    },
                canPlay = !empty,
                status =
                    when {
                        !empty -> null
                        loading -> getString(R.string.loading)
                        error != null -> error.takeIf(String::isNotBlank) ?: getString(R.string.playlist_unavailable)
                        loadedInfo == null -> getString(R.string.playlist_unavailable)
                        else -> getString(R.string.top_playlist_empty)
                    },
                retryable = empty && !loading && (error != null || loadedInfo == null),
            )
        }

    override fun onPlay() = play(null)

    private fun play(song: SongItem?) {
        val title = info?.title
        viewModel.withPlaybackSongs(PlaylistPresentationOptions()) { all, page ->
            val start =
                song?.let { picked -> all.indexOfFirst { it === picked }.takeIf { it >= 0 } ?: all.indexOfFirst { it.id == picked.id } }
                    ?: 0
            if (start in all.indices) {
                playerConnection.playQueue(all.fromPlaylist(playlistId), start, title, finite = true, playlistPage = page)
            }
        }
    }

    override fun onShuffle() {
        val title = info?.title
        viewModel.withAllSongs { all -> playerConnection.shuffleQueue(all.fromPlaylist(playlistId), title, finite = true) }
    }

    override fun onSave() {
        viewModel.toggleFavorite { downloadManager.downloadAll(it) }
    }

    override fun onItemClick(card: TvCard) {
        (card.payload as? SongItem)?.let(::play)
    }

    override fun onNearEnd(position: Int) {
        viewModel.loadMore(position)
    }

    override fun onRetry() = viewModel.loadPlaylist(forceRefresh = true)

    companion object {
        private const val ARG_ID = "id"
        private const val ARG_THUMBNAIL = "thumbnail"

        fun newInstance(
            playlistId: String,
            thumbnail: String?,
        ) = TvPlaylistFragment().apply { arguments = bundleOf(ARG_ID to playlistId, ARG_THUMBNAIL to thumbnail) }
    }
}
