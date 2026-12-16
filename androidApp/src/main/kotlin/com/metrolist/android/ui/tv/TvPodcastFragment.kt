package com.metrolist.android.ui.tv

import android.widget.Toast
import androidx.core.os.bundleOf
import androidx.lifecycle.lifecycleScope
import com.metrolist.android.R
import com.metrolist.android.playback.PlayerConnection
import com.metrolist.shared.model.EpisodeItem
import com.metrolist.shared.model.toSongItem
import com.metrolist.shared.utils.Logger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import org.koin.androidx.viewmodel.ext.android.viewModel
import org.koin.core.parameter.parametersOf

/** Podcast detail on TV. Episodes load page by page through the phone's [com.metrolist.shared.viewmodels.PodcastPager]. */
class TvPodcastFragment : TvDetailFragment() {
    private val podcastId: String get() = requireArguments().getString(ARG_ID).orEmpty()
    private val viewModel: TvPodcastViewModel by viewModel { parametersOf(podcastId) }
    private val playerConnection: PlayerConnection by inject()

    override fun states(): Flow<TvDetailState> =
        viewModel.pager.state.map { paging ->
            val page = paging.page
            val episodes = page?.episodes.orEmpty()
            TvDetailState(
                title = page?.podcast?.title.orEmpty(),
                subtitle = page?.podcast?.tvSubtitle(),
                imageUrl = page?.podcast?.thumbnail,
                items = episodes.toTrackItems("podcast"),
                saveLabel =
                    if (page == null) {
                        null
                    } else if (page.saved) {
                        R.string.saved
                    } else {
                        R.string.save
                    },
                canPlay = episodes.isNotEmpty(),
                status =
                    when {
                        episodes.isNotEmpty() -> null
                        paging.error != null -> getString(R.string.unable_to_load_podcast)
                        else -> getString(R.string.loading)
                    },
                retryable = episodes.isEmpty() && paging.error != null,
            )
        }

    override fun onPlay() = playAll(shuffle = false)

    override fun onShuffle() = playAll(shuffle = true)

    private fun playAll(shuffle: Boolean) {
        val title =
            viewModel.pager.state.value.page
                ?.podcast
                ?.title
        lifecycleScope.launch {
            try {
                val episodes = viewModel.allEpisodes()
                if (shuffle) {
                    playerConnection.shuffleQueue(episodes, title, finite = true)
                } else {
                    playerConnection.playQueue(episodes, queueTitle = title, finite = true)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (failure: Exception) {
                Logger.w("TvPodcastFragment", "Podcast loading failed", failure)
                Toast.makeText(requireContext(), R.string.unable_to_load_podcast, Toast.LENGTH_SHORT).show()
            }
        }
    }

    override fun onSave() {
        val context = requireContext().applicationContext
        viewModel.toggleSaved { failure ->
            if (failure != null) {
                Toast
                    .makeText(context, failure.message ?: context.getString(R.string.unable_to_update_podcast), Toast.LENGTH_SHORT)
                    .show()
            }
        }
    }

    override fun onItemClick(card: TvCard) {
        val episode = card.payload as? EpisodeItem ?: return
        playerConnection.playSong(
            episode.toSongItem(
                viewModel.pager.state.value.page
                    ?.podcast
                    ?.title,
            ),
            "",
        )
    }

    override fun onNearEnd(position: Int) = viewModel.pager.loadMore()

    override fun onRetry() = viewModel.pager.retry()

    companion object {
        private const val ARG_ID = "id"

        fun newInstance(podcastId: String) = TvPodcastFragment().apply { arguments = bundleOf(ARG_ID to podcastId) }
    }
}
