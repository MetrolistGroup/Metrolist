package com.metrolist.android.ui.tv

import android.widget.Toast
import com.metrolist.android.R
import com.metrolist.android.deviceconnect.AndroidDeviceConnect
import com.metrolist.android.playback.PlayerConnection
import com.metrolist.android.viewmodels.HistoryError
import com.metrolist.android.viewmodels.HistoryViewModel
import com.metrolist.shared.model.HistoryEntryUi
import com.metrolist.shared.model.toSongItem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel

/** Listening history on TV. It uses the phone's [HistoryViewModel] and plays entries as the phone does. */
class TvHistoryFragment : TvDetailFragment() {
    private val viewModel: HistoryViewModel by viewModel()
    private val playerConnection: PlayerConnection by inject()

    override fun states(): Flow<TvDetailState> =
        viewModel.uiState.map { state ->
            val entries = state.uiDisplayedEntries
            TvDetailState(
                title = getString(R.string.history),
                items =
                    entries.map { entry ->
                        TvTrackListItem.Track(
                            TvCard(
                                id = "history_${entry.id}",
                                title = entry.title,
                                subtitle = entry.artists.takeIf(String::isNotBlank),
                                imageUrl = entry.thumbnailUrl,
                                payload = entry,
                            ),
                        )
                    },
                canPlay = entries.isNotEmpty(),
                status =
                    when {
                        entries.isNotEmpty() -> null
                        state.isLoading -> getString(R.string.loading)
                        state.error == HistoryError.DELETE -> getString(R.string.delete_failed)
                        state.error == HistoryError.LOAD -> getString(R.string.error_unknown)
                        else -> getString(R.string.history_empty)
                    },
                retryable = entries.isEmpty() && !state.isLoading && state.error != null,
            )
        }

    override fun onPlay() = play(null)

    override fun onShuffle() {
        val entries = viewModel.uiState.value.uiDisplayedEntries
        playerConnection.shuffleQueue(entries.map(HistoryEntryUi::toSongItem), getString(R.string.history), finite = true)
    }

    override fun onItemClick(card: TvCard) = play(card.payload as? HistoryEntryUi)

    /** Plays the displayed entries from [entry], or from the first one. Local entries cannot play on a remote device. */
    private fun play(entry: HistoryEntryUi?) {
        val displayed = viewModel.uiState.value.uiDisplayedEntries
        val first = entry ?: displayed.firstOrNull() ?: return
        val remote = AndroidDeviceConnect.manager.remote
        val isLocal = first.songId.startsWith("local_")
        if (isLocal && remote.isActive) {
            Toast.makeText(requireContext(), R.string.device_connect_unshareable_queue, Toast.LENGTH_SHORT).show()
            return
        }
        val queue =
            if (!isLocal && remote.willStartRemotePlayback) displayed.filterNot { it.songId.startsWith("local_") } else displayed
        val index = queue.indexOfFirst { it.id == first.id }
        if (index >= 0) {
            playerConnection.playQueue(
                songs = queue.map(HistoryEntryUi::toSongItem),
                startIndex = index,
                queueTitle = getString(R.string.history),
                finite = true,
                shuffleModeEnabled = false,
            )
        }
    }

    override fun onNearEnd(position: Int) = viewModel.loadMore()

    override fun onRetry() = viewModel.retry()
}
