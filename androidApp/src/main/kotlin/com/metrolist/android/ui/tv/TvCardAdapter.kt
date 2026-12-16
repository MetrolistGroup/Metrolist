package com.metrolist.android.ui.tv

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.request.target
import com.metrolist.android.R

/** Callbacks shared by every card in a [TvShelfView]. */
internal class TvCardCallbacks {
    var onClick: ((rowId: String, card: TvCard) -> Unit)? = null
    var onMenu: ((rowId: String, card: TvCard) -> Unit)? = null
    var onFocused: ((rowId: String, card: TvCard, index: Int) -> Unit)? = null
}

/** Cards of one row. Cards keep their ids across reloads, so DiffUtil updates them in place. */
internal class TvCardAdapter(
    private val callbacks: TvCardCallbacks,
) : ListAdapter<TvCard, TvCardAdapter.CardHolder>(DiffCallback) {
    var rowId: String = ""

    init {
        setHasStableIds(true)
    }

    override fun getItemId(position: Int): Long = getItem(position).id.hashCode().toLong()

    override fun onCreateViewHolder(
        parent: ViewGroup,
        viewType: Int,
    ): CardHolder = CardHolder(LayoutInflater.from(parent.context).inflate(R.layout.tv_card_item, parent, false) as TvCardView)

    override fun onBindViewHolder(
        holder: CardHolder,
        position: Int,
    ) {
        holder.bind(getItem(position))
    }

    override fun onViewRecycled(holder: CardHolder) {
        holder.clearArtwork()
    }

    inner class CardHolder(
        private val card: TvCardView,
    ) : RecyclerView.ViewHolder(card) {
        private val artwork: ImageView = card.findViewById(R.id.tv_card_artwork)
        private val title: TextView = card.findViewById(R.id.tv_card_title)
        private val subtitle: TextView = card.findViewById(R.id.tv_card_subtitle)
        private var bound: TvCard? = null

        init {
            artwork.clipToOutline = true
            card.setOnClickListener { bound?.takeIf { it.enabled }?.let { callbacks.onClick?.invoke(rowId, it) } }
            card.onMenuRequested = { bound?.let { callbacks.onMenu?.invoke(rowId, it) } }
            card.setOnFocusChangeListener { _, hasFocus ->
                val current = bound
                if (hasFocus && current != null && bindingAdapterPosition != RecyclerView.NO_POSITION) {
                    callbacks.onFocused?.invoke(rowId, current, bindingAdapterPosition)
                }
            }
        }

        fun bind(item: TvCard) {
            val artworkChanged = bound?.imageUrl != item.imageUrl
            bound = item
            title.text = item.title
            subtitle.text = item.subtitle
            subtitle.visibility = if (item.subtitle.isNullOrBlank()) View.INVISIBLE else View.VISIBLE
            card.alpha = if (item.enabled) 1f else DISABLED_ALPHA
            if (artworkChanged) loadArtwork(item.imageUrl)
        }

        fun clearArtwork() {
            bound = null
            artwork.setImageDrawable(null)
        }

        private fun loadArtwork(url: String?) {
            if (url == null) {
                artwork.setImageDrawable(null)
                return
            }
            val context = artwork.context
            context.imageLoader.enqueue(
                ImageRequest
                    .Builder(context)
                    .data(url)
                    .crossfade(true)
                    .target(artwork)
                    .build(),
            )
        }
    }

    private object DiffCallback : DiffUtil.ItemCallback<TvCard>() {
        override fun areItemsTheSame(
            oldItem: TvCard,
            newItem: TvCard,
        ) = oldItem.id == newItem.id

        override fun areContentsTheSame(
            oldItem: TvCard,
            newItem: TvCard,
        ) = oldItem == newItem
    }

    private companion object {
        const val DISABLED_ALPHA = 0.4f
    }
}
