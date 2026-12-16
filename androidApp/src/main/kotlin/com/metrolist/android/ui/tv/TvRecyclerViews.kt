package com.metrolist.android.ui.tv

import android.content.Context
import android.graphics.Rect
import android.util.AttributeSet
import android.view.View
import androidx.recyclerview.widget.RecyclerView

/**
 * Horizontal card row. Focus entering the row from above or below lands on the card that was focused
 * last, which [preferredPosition] reports.
 */
class TvRowRecyclerView
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
    ) : RecyclerView(context, attrs) {
        internal var preferredPosition: () -> Int = { 0 }

        internal fun preferredCard(): View? = findViewHolderForAdapterPosition(preferredPosition())?.itemView

        override fun onRequestFocusInDescendants(
            direction: Int,
            previouslyFocusedRect: Rect?,
        ): Boolean = preferredCard()?.requestFocus() == true || super.onRequestFocusInDescendants(direction, previouslyFocusedRect)
    }

/**
 * Vertical list of card rows. Up and Down move to the remembered card of the neighbouring row, Left
 * and Right stop at the row edges, and focus coming from outside the list enters at the last
 * focused card.
 */
class TvShelfRecyclerView
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
    ) : RecyclerView(context, attrs) {
        internal var memory: TvFocusMemory? = null

        override fun focusSearch(
            focused: View,
            direction: Int,
        ): View? {
            when (direction) {
                FOCUS_LEFT, FOCUS_RIGHT -> {
                    return focused
                }

                FOCUS_UP, FOCUS_DOWN -> {
                    val row = findContainingItemView(focused)
                    val position = if (row == null) NO_POSITION else getChildAdapterPosition(row)
                    if (position != NO_POSITION) {
                        val target = position + if (direction == FOCUS_DOWN) 1 else -1
                        rowCard(target)?.let { return it }
                    }
                }
            }
            return super.focusSearch(focused, direction)
        }

        override fun addFocusables(
            views: ArrayList<View>,
            direction: Int,
            focusableMode: Int,
        ) {
            if (!hasFocus() && (direction == FOCUS_DOWN || direction == FOCUS_UP)) {
                entryCard()?.let {
                    views.add(it)
                    return
                }
            }
            super.addFocusables(views, direction, focusableMode)
        }

        private fun rowCard(position: Int): View? =
            (findViewHolderForAdapterPosition(position) as? TvShelfAdapter.RowHolder)?.preferredCard()

        private fun entryCard(): View? {
            val adapter = adapter as? TvShelfAdapter ?: return null
            val remembered = memory?.lastRowId?.let { id -> adapter.currentList.indexOfFirst { it.id == id } } ?: -1
            if (remembered >= 0) rowCard(remembered)?.let { return it }
            return (0 until childCount).firstNotNullOfOrNull { index ->
                (getChildViewHolder(getChildAt(index)) as? TvShelfAdapter.RowHolder)?.preferredCard()
            }
        }
    }
