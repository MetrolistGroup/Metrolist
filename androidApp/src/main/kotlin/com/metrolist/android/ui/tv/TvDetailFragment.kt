package com.metrolist.android.ui.tv

import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.TextView
import androidx.annotation.StringRes
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.metrolist.android.R
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * What a detail screen shows. [saveLabel] is the label of the Save or Subscribe button, or null to hide
 * it. [status] replaces the list with a message, and [retryable] makes that message a Retry button.
 */
data class TvDetailState(
    val title: String = "",
    val subtitle: String? = null,
    val imageUrl: String? = null,
    val items: List<TvTrackListItem> = emptyList(),
    @StringRes val saveLabel: Int? = null,
    val canPlay: Boolean = false,
    val status: String? = null,
    val retryable: Boolean = false,
)

/**
 * Shared body of the TV detail screens: a left panel with artwork, title, subtitle and labeled Play,
 * Shuffle and Save or Subscribe buttons, and a track list on the right. A subclass maps its view
 * model to [states] and handles the actions. Focus starts on Play.
 */
abstract class TvDetailFragment : Fragment(R.layout.tv_detail_fragment) {
    private lateinit var artwork: ImageView
    private lateinit var title: TextView
    private lateinit var subtitle: TextView
    private lateinit var play: TextView
    private lateinit var shuffle: TextView
    private lateinit var save: TextView
    private lateinit var status: TextView
    private lateinit var list: TvTrackListView
    private var canPlay = false
    private var shownImageUrl: String? = null

    /** The screen content. Collected while the view is started. */
    protected abstract fun states(): Flow<TvDetailState>

    protected abstract fun onPlay()

    protected abstract fun onShuffle()

    protected open fun onSave() = Unit

    protected abstract fun onItemClick(card: TvCard)

    protected open fun onNearEnd(position: Int) = Unit

    protected abstract fun onRetry()

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        artwork = view.findViewById(R.id.tv_detail_artwork)
        title = view.findViewById(R.id.tv_detail_title)
        subtitle = view.findViewById(R.id.tv_detail_subtitle)
        play = view.findViewById(R.id.tv_detail_play)
        shuffle = view.findViewById(R.id.tv_detail_shuffle)
        save = view.findViewById(R.id.tv_detail_save)
        status = view.findViewById(R.id.tv_detail_status)
        list = view.findViewById(R.id.tv_detail_list)
        artwork.clipToOutline = true

        play.setOnClickListener { if (canPlay) onPlay() }
        shuffle.setOnClickListener { if (canPlay) onShuffle() }
        save.setOnClickListener { onSave() }
        status.setOnClickListener { onRetry() }
        list.onItemClick = ::onItemClick
        list.onNearEnd = ::onNearEnd

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                states().collect(::render)
            }
        }
        // The screen opens from a click, so it takes focus from the screen underneath.
        if (savedInstanceState == null) view.post { play.requestFocus() }
    }

    private fun render(state: TvDetailState) {
        title.text = state.title
        subtitle.text = state.subtitle
        subtitle.visibility = if (state.subtitle.isNullOrBlank()) View.GONE else View.VISIBLE
        if (state.imageUrl != shownImageUrl) {
            shownImageUrl = state.imageUrl
            artwork.loadTvArtwork(state.imageUrl)
        }
        canPlay = state.canPlay
        val buttonAlpha = if (state.canPlay) 1f else DISABLED_ALPHA
        play.alpha = buttonAlpha
        shuffle.alpha = buttonAlpha
        if (state.saveLabel == null) {
            save.visibility = View.GONE
        } else {
            save.setText(state.saveLabel)
            save.visibility = View.VISIBLE
        }
        list.submit(state.items)
        status.visibility = if (state.status == null) View.GONE else View.VISIBLE
        status.text = state.status
        status.isFocusable = state.retryable
        status.isClickable = state.retryable
    }

    private companion object {
        const val DISABLED_ALPHA = 0.4f
    }
}
