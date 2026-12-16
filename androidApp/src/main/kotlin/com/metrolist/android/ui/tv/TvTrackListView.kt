package com.metrolist.android.ui.tv

import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SimpleItemAnimator
import com.metrolist.android.R

/** One entry of a [TvTrackListView]. [id] must be stable and unique within the list. */
sealed interface TvTrackListItem {
    val id: String

    /** A non-focusable section title. */
    data class Header(
        override val id: String,
        val title: String,
    ) : TvTrackListItem

    /** A focusable row built from [card]; [TvCard.imageUrl] is the row artwork. */
    data class Track(
        val card: TvCard,
    ) : TvTrackListItem {
        override val id: String get() = card.id
    }
}

/**
 * Vertical list of focusable rows for TV detail screens. Rows share [TvCard] with the shelf lists, so
 * callers map their models the same way. [onItemClick] runs for Center or Enter on an enabled row,
 * [onItemMenu] for a long press on Center or Menu, and [onNearEnd] when focus reaches the last rows.
 */
class TvTrackListView
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
    ) : RecyclerView(context, attrs) {
        private val adapter = TrackAdapter()

        var onItemClick: ((TvCard) -> Unit)? = null
        var onItemMenu: ((TvCard) -> Unit)? = null

        /** Called with the adapter position of the focused row when it is one of the last rows. */
        var onNearEnd: ((position: Int) -> Unit)? = null

        init {
            layoutManager = LinearLayoutManager(context)
            setAdapter(adapter)
            (itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
        }

        fun submit(items: List<TvTrackListItem>) {
            adapter.submitList(items)
        }

        /** The first focusable row, or null before rows are laid out. */
        fun defaultFocusTarget(): View? {
            val first = adapter.currentList.indexOfFirst { it is TvTrackListItem.Track }
            if (first < 0) return null
            return findViewHolderForAdapterPosition(first)?.itemView
        }

        private inner class TrackAdapter : ListAdapter<TvTrackListItem, RecyclerView.ViewHolder>(DiffCallback) {
            init {
                setHasStableIds(true)
            }

            override fun getItemId(position: Int): Long = getItem(position).id.hashCode().toLong()

            override fun getItemViewType(position: Int): Int = if (getItem(position) is TvTrackListItem.Header) TYPE_HEADER else TYPE_TRACK

            override fun onCreateViewHolder(
                parent: ViewGroup,
                viewType: Int,
            ): RecyclerView.ViewHolder {
                val inflater = LayoutInflater.from(parent.context)
                return if (viewType == TYPE_HEADER) {
                    HeaderHolder(inflater.inflate(R.layout.tv_track_header_item, parent, false) as TextView)
                } else {
                    TrackHolder(inflater.inflate(R.layout.tv_track_row_item, parent, false) as TvCardView)
                }
            }

            override fun onBindViewHolder(
                holder: RecyclerView.ViewHolder,
                position: Int,
            ) {
                when (val item = getItem(position)) {
                    is TvTrackListItem.Header -> (holder as HeaderHolder).view.text = item.title
                    is TvTrackListItem.Track -> (holder as TrackHolder).bind(item.card)
                }
            }

            override fun onViewRecycled(holder: RecyclerView.ViewHolder) {
                (holder as? TrackHolder)?.clear()
            }
        }

        private class HeaderHolder(
            val view: TextView,
        ) : RecyclerView.ViewHolder(view)

        private inner class TrackHolder(
            private val row: TvCardView,
        ) : RecyclerView.ViewHolder(row) {
            private val artwork: ImageView = row.findViewById(R.id.tv_track_artwork)
            private val title: TextView = row.findViewById(R.id.tv_track_title)
            private val subtitle: TextView = row.findViewById(R.id.tv_track_subtitle)
            private var bound: TvCard? = null

            init {
                row.focusScale = 1f
                artwork.clipToOutline = true
                row.setOnClickListener { bound?.takeIf { it.enabled }?.let { onItemClick?.invoke(it) } }
                row.onMenuRequested = { bound?.let { onItemMenu?.invoke(it) } }
                row.setOnFocusChangeListener { _, hasFocus ->
                    val position = bindingAdapterPosition
                    if (hasFocus && position != NO_POSITION && position >= adapter.itemCount - NEAR_END_ROWS) {
                        onNearEnd?.invoke(position)
                    }
                }
            }

            fun bind(card: TvCard) {
                val artworkChanged = bound?.imageUrl != card.imageUrl
                bound = card
                title.text = card.title
                subtitle.text = card.subtitle
                subtitle.visibility = if (card.subtitle.isNullOrBlank()) View.GONE else View.VISIBLE
                row.alpha = if (card.enabled) 1f else DISABLED_ALPHA
                if (artworkChanged) artwork.loadTvArtwork(card.imageUrl)
            }

            fun clear() {
                bound = null
                artwork.setImageDrawable(null)
            }
        }

        private object DiffCallback : DiffUtil.ItemCallback<TvTrackListItem>() {
            override fun areItemsTheSame(
                oldItem: TvTrackListItem,
                newItem: TvTrackListItem,
            ) = oldItem.id == newItem.id

            override fun areContentsTheSame(
                oldItem: TvTrackListItem,
                newItem: TvTrackListItem,
            ) = oldItem == newItem
        }

        private companion object {
            const val TYPE_HEADER = 0
            const val TYPE_TRACK = 1
            const val NEAR_END_ROWS = 5
            const val DISABLED_ALPHA = 0.4f
        }
    }
