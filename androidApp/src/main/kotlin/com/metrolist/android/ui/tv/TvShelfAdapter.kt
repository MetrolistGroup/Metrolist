package com.metrolist.android.ui.tv

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.DiffUtil
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.ListAdapter
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SimpleItemAnimator
import com.metrolist.android.R

/** Rows of a [TvShelfView]. Each row owns a horizontal [TvRowRecyclerView] of [TvCard]s. */
internal class TvShelfAdapter(
    private val callbacks: TvCardCallbacks,
    private val memory: TvFocusMemory,
    private val cardPool: RecyclerView.RecycledViewPool,
) : ListAdapter<TvShelf, TvShelfAdapter.RowHolder>(DiffCallback) {
    /** Called each time a row's cards have been applied, so pending focus restoration can retry. */
    var onRowCommitted: (() -> Unit)? = null

    init {
        setHasStableIds(true)
    }

    override fun getItemId(position: Int): Long = getItem(position).id.hashCode().toLong()

    override fun onCreateViewHolder(
        parent: ViewGroup,
        viewType: Int,
    ): RowHolder = RowHolder(LayoutInflater.from(parent.context).inflate(R.layout.tv_shelf_row, parent, false))

    override fun onBindViewHolder(
        holder: RowHolder,
        position: Int,
    ) {
        holder.bind(getItem(position))
    }

    inner class RowHolder(
        view: View,
    ) : RecyclerView.ViewHolder(view) {
        private val title: TextView = view.findViewById(R.id.tv_shelf_row_title)
        private val cards: TvRowRecyclerView = view.findViewById(R.id.tv_shelf_row_cards)
        private val cardAdapter = TvCardAdapter(callbacks)
        private var shelf: TvShelf? = null

        init {
            cards.layoutManager = LinearLayoutManager(view.context, LinearLayoutManager.HORIZONTAL, false)
            cards.setRecycledViewPool(cardPool)
            cards.adapter = cardAdapter
            (cards.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
            cards.preferredPosition = { shelf?.let { memory.preferredIndex(it.id, it.cards) } ?: 0 }
        }

        fun preferredCard(): View? = cards.preferredCard()

        fun bind(item: TvShelf) {
            val rowChanged = shelf?.id != item.id
            shelf = item
            cardAdapter.rowId = item.id
            title.text = item.title
            title.visibility = if (item.title.isNullOrBlank()) View.GONE else View.VISIBLE
            cardAdapter.submitList(item.cards) {
                if (rowChanged) {
                    val index = memory.preferredIndex(item.id, item.cards)
                    if (index > 0) (cards.layoutManager as LinearLayoutManager).scrollToPositionWithOffset(index, 0)
                }
                onRowCommitted?.invoke()
            }
        }

        fun scrollToCard(index: Int) {
            cards.scrollToPosition(index)
        }

        fun cardView(index: Int): View? = cards.findViewHolderForAdapterPosition(index)?.itemView
    }

    private object DiffCallback : DiffUtil.ItemCallback<TvShelf>() {
        override fun areItemsTheSame(
            oldItem: TvShelf,
            newItem: TvShelf,
        ) = oldItem.id == newItem.id

        override fun areContentsTheSame(
            oldItem: TvShelf,
            newItem: TvShelf,
        ) = oldItem == newItem
    }
}
