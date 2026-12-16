package com.metrolist.android.ui.tv

import android.view.KeyEvent
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import com.metrolist.android.R

/** One queue entry. [key] is the playback queue's entry key, which is stable across reorders. */
internal data class TvQueueRow(
    val key: Long,
    val title: String,
    val artist: String,
    val imageUrl: String?,
    val duration: String,
    val isCurrent: Boolean,
    val isGrabbed: Boolean,
)

internal class TvQueueCallbacks {
    /** Center. Grabs the row, or drops it while grabbed. */
    var onClick: ((TvQueueRow) -> Unit)? = null

    /** A long press on Center or Menu. */
    var onPlay: ((TvQueueRow) -> Unit)? = null

    /** Up (-1) or Down (1) on the grabbed row. */
    var onMove: ((direction: Int) -> Unit)? = null
    var onFocused: ((TvQueueRow) -> Unit)? = null
}

internal class TvQueueAdapter(
    private val callbacks: TvQueueCallbacks,
) : ListAdapter<TvQueueRow, TvQueueAdapter.RowHolder>(DiffCallback) {
    init {
        setHasStableIds(true)
    }

    override fun getItemId(position: Int): Long = getItem(position).key

    override fun onCreateViewHolder(
        parent: ViewGroup,
        viewType: Int,
    ) = RowHolder(LayoutInflater.from(parent.context).inflate(R.layout.tv_queue_item, parent, false) as TvCardView)

    override fun onBindViewHolder(
        holder: RowHolder,
        position: Int,
    ) = holder.bind(getItem(position))

    override fun onViewRecycled(holder: RowHolder) = holder.clear()

    inner class RowHolder(
        private val card: TvCardView,
    ) : RecyclerView.ViewHolder(card) {
        private val artwork: ImageView = card.findViewById(R.id.tv_queue_artwork)
        private val title: TextView = card.findViewById(R.id.tv_queue_item_title)
        private val artist: TextView = card.findViewById(R.id.tv_queue_item_artist)
        private val duration: TextView = card.findViewById(R.id.tv_queue_item_duration)
        private var bound: TvQueueRow? = null

        init {
            artwork.clipToOutline = true
            card.setOnClickListener { bound?.let { callbacks.onClick?.invoke(it) } }
            card.onMenuRequested = { bound?.takeIf { !it.isGrabbed }?.let { callbacks.onPlay?.invoke(it) } }
            card.setOnFocusChangeListener { _, hasFocus -> if (hasFocus) bound?.let { callbacks.onFocused?.invoke(it) } }
            card.setOnKeyListener(::onKey)
        }

        // A grabbed row keeps focus: Up and Down move it, and every other direction is swallowed.
        private fun onKey(
            view: View,
            keyCode: Int,
            event: KeyEvent,
        ): Boolean {
            if (bound?.isGrabbed != true) return false
            val direction =
                when (keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP -> -1
                    KeyEvent.KEYCODE_DPAD_DOWN -> 1
                    KeyEvent.KEYCODE_DPAD_LEFT, KeyEvent.KEYCODE_DPAD_RIGHT -> return true
                    else -> return false
                }
            if (event.action == KeyEvent.ACTION_DOWN) callbacks.onMove?.invoke(direction)
            return true
        }

        fun bind(row: TvQueueRow) {
            val artworkChanged = bound?.imageUrl != row.imageUrl
            bound = row
            title.text = row.title
            artist.text = row.artist
            duration.text = row.duration
            title.setTextColor(card.context.getColor(if (row.isCurrent) R.color.tv_selected_indicator else R.color.tv_on_background))
            card.setBackgroundResource(if (row.isGrabbed) R.drawable.tv_queue_grabbed_background else R.drawable.tv_card_background)
            if (artworkChanged) artwork.loadTvArtwork(row.imageUrl)
        }

        fun clear() {
            bound = null
            artwork.setImageDrawable(null)
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<TvQueueRow>() {
        override fun areItemsTheSame(
            oldItem: TvQueueRow,
            newItem: TvQueueRow,
        ) = oldItem.key == newItem.key

        override fun areContentsTheSame(
            oldItem: TvQueueRow,
            newItem: TvQueueRow,
        ) = oldItem == newItem
    }
}
