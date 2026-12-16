package com.metrolist.android.ui.tv

import android.content.Context
import android.util.AttributeSet
import android.view.LayoutInflater
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import androidx.recyclerview.widget.SimpleItemAnimator
import com.metrolist.android.R

/**
 * Reusable TV list screen body: a header that shows the focused card's title and subtitle above
 * vertical rows of horizontal cards.
 *
 * Call [submitShelves] with every load. Rows and cards are matched by id, focus is kept on the same
 * card after a reload, and each row remembers its last focused column. [onCardClick] runs for Center
 * or Enter, and [onCardMenu] for a long press on Center or a press of Menu.
 */
class TvShelfView
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
    ) : LinearLayout(context, attrs) {
        private class FocusKey(
            val rowId: String,
            val cardId: String,
        )

        private val headerTitle: TextView
        private val headerSubtitle: TextView
        private val rows: TvShelfRecyclerView
        private val memory = TvFocusMemory()
        private val callbacks = TvCardCallbacks()
        private val adapter = TvShelfAdapter(callbacks, memory, RecyclerView.RecycledViewPool())
        private var pendingRestore: FocusKey? = null
        private var restoreAttempts = 0

        /** Called with the shelf id and card when a card is clicked. */
        var onCardClick: ((shelfId: String, card: TvCard) -> Unit)? = null

        /** Called with the shelf id and card for a long press on Center or a press of Menu. Without it, those keys do nothing. */
        var onCardMenu: ((shelfId: String, card: TvCard) -> Unit)? = null

        /** Called when focus moves into one of the last two rows, so the screen can load more. */
        var onNearEnd: (() -> Unit)? = null

        val shelves: List<TvShelf> get() = adapter.currentList

        init {
            orientation = VERTICAL
            clipChildren = false
            clipToPadding = false
            LayoutInflater.from(context).inflate(R.layout.tv_shelf_view, this, true)
            headerTitle = findViewById(R.id.tv_shelf_header_title)
            headerSubtitle = findViewById(R.id.tv_shelf_header_subtitle)
            rows = findViewById(R.id.tv_shelf_rows)
            rows.layoutManager = LinearLayoutManager(context)
            rows.adapter = adapter
            rows.memory = memory
            (rows.itemAnimator as? SimpleItemAnimator)?.supportsChangeAnimations = false
            adapter.onRowCommitted = ::tryRestoreFocus
            callbacks.onClick = { rowId, card -> onCardClick?.invoke(rowId, card) }
            callbacks.onMenu = { rowId, card -> onCardMenu?.invoke(rowId, card) }
            callbacks.onFocused = ::onCardFocused
            showHeader(null)
        }

        override fun onDetachedFromWindow() {
            pendingRestore = null
            super.onDetachedFromWindow()
        }

        fun submitShelves(shelves: List<TvShelf>) {
            val focus = currentFocus()
            memory.retainRows(shelves.mapTo(HashSet()) { it.id })
            adapter.submitList(shelves) {
                if (focus != null && !isFocused(focus)) {
                    pendingRestore = focus
                    restoreAttempts = 0
                    tryRestoreFocus()
                }
                if (shelves.isEmpty()) showHeader(null)
            }
        }

        /** The first card to focus when nothing is focused yet, or null before the first row is laid out. */
        fun defaultFocusTarget(): View? = (rows.findViewHolderForAdapterPosition(0) as? TvShelfAdapter.RowHolder)?.preferredCard()

        private fun currentFocus(): FocusKey? {
            val focused = rows.findFocus() ?: return null
            val row = rows.findContainingItemView(focused) ?: return null
            val position = rows.getChildAdapterPosition(row)
            val shelf = adapter.currentList.getOrNull(position) ?: return null
            val cardId = memory.cardId(shelf.id) ?: return null
            return FocusKey(shelf.id, cardId)
        }

        private fun isFocused(key: FocusKey): Boolean {
            val current = currentFocus() ?: return false
            return current.rowId == key.rowId && current.cardId == key.cardId
        }

        private fun onCardFocused(
            rowId: String,
            card: TvCard,
            index: Int,
        ) {
            memory.record(rowId, card.id, index)
            showHeader(card)
            val rowIndex = adapter.currentList.indexOfFirst { it.id == rowId }
            if (rowIndex >= adapter.itemCount - NEAR_END_ROWS) onNearEnd?.invoke()
        }

        private fun showHeader(card: TvCard?) {
            headerTitle.text = card?.title.orEmpty()
            headerSubtitle.text = card?.subtitle.orEmpty()
        }

        /**
         * Moves focus back to the card that was focused before a reload. Scrolling and binding finish
         * on later layout passes, so each step posts and the attempts are bounded.
         */
        private fun tryRestoreFocus() {
            val key = pendingRestore ?: return
            if (isFocused(key)) {
                pendingRestore = null
                return
            }
            val rowIndex = adapter.currentList.indexOfFirst { it.id == key.rowId }
            val cardIndex =
                adapter.currentList
                    .getOrNull(rowIndex)
                    ?.cards
                    ?.indexOfFirst { it.id == key.cardId } ?: -1
            if (rowIndex < 0 || cardIndex < 0 || restoreAttempts++ >= MAX_RESTORE_ATTEMPTS) {
                pendingRestore = null
                return
            }
            val holder = rows.findViewHolderForAdapterPosition(rowIndex) as? TvShelfAdapter.RowHolder
            if (holder == null) {
                rows.scrollToPosition(rowIndex)
                rows.post(::tryRestoreFocus)
                return
            }
            val card = holder.cardView(cardIndex)
            if (card == null) {
                holder.scrollToCard(cardIndex)
                rows.post(::tryRestoreFocus)
                return
            }
            pendingRestore = null
            card.requestFocus()
        }

        private companion object {
            const val NEAR_END_ROWS = 2
            const val MAX_RESTORE_ATTEMPTS = 4
        }
    }
