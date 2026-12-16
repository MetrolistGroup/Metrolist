package com.metrolist.android.ui.tv

import android.content.Context
import android.graphics.Rect
import android.util.AttributeSet
import android.view.View
import androidx.recyclerview.widget.RecyclerView

/**
 * Vertical settings list with non-focusable rows between the focusable ones. Up and Down jump straight to
 * the neighbouring focusable row, scrolling it into place first when it is not laid out, instead of
 * stopping on a heading. Focus entering from outside lands on [preferredPosition].
 */
class TvSettingsRecyclerView
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
    ) : RecyclerView(context, attrs) {
        internal var isFocusableAt: (Int) -> Boolean = { true }
        internal var preferredPosition: () -> Int = { NO_POSITION }

        private fun preferredView(): View? = findViewHolderForAdapterPosition(preferredPosition())?.itemView

        override fun onRequestFocusInDescendants(
            direction: Int,
            previouslyFocusedRect: Rect?,
        ): Boolean = preferredView()?.requestFocus() == true || super.onRequestFocusInDescendants(direction, previouslyFocusedRect)

        override fun addFocusables(
            views: ArrayList<View>,
            direction: Int,
            focusableMode: Int,
        ) {
            if (!hasFocus() && (direction == FOCUS_DOWN || direction == FOCUS_UP)) {
                preferredView()?.let {
                    views.add(it)
                    return
                }
            }
            super.addFocusables(views, direction, focusableMode)
        }

        override fun focusSearch(
            focused: View,
            direction: Int,
        ): View? {
            if (direction != FOCUS_DOWN && direction != FOCUS_UP) return super.focusSearch(focused, direction)
            val item = findContainingItemView(focused) ?: return super.focusSearch(focused, direction)
            val current = getChildAdapterPosition(item)
            val count = adapter?.itemCount ?: 0
            if (current == NO_POSITION) return super.focusSearch(focused, direction)
            val step = if (direction == FOCUS_DOWN) 1 else -1
            var target = current + step
            while (target in 0 until count && !isFocusableAt(target)) target += step
            if (target !in 0 until count) {
                // Past the last row, stay put. Above the first row, let focus leave for the tab strip.
                if (direction == FOCUS_DOWN) return focused
                scrollToPosition(0)
                return super.focusSearch(focused, direction)
            }
            findViewHolderForAdapterPosition(target)?.itemView?.let { return it }
            scrollToPosition(target)
            post { findViewHolderForAdapterPosition(target)?.itemView?.requestFocus() }
            return focused
        }
    }
