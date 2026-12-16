package com.metrolist.android.ui.tv

import android.content.Context
import android.util.AttributeSet
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import com.metrolist.android.R

/**
 * Horizontal tab row for TV. Tabs are focusable text views, so left and right move between tabs and
 * Center selects one. The first and last tab keep focus inside the strip at the edges.
 */
class TvTopTabStrip
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
    ) : LinearLayout(context, attrs) {
        private val tabs = LinkedHashMap<TvDestination, TextView>()

        var onDestinationSelected: ((TvDestination) -> Unit)? = null

        var selectedDestination: TvDestination? = null
            set(value) {
                field = value
                tabs.forEach { (destination, tab) -> tab.isSelected = destination == value }
            }

        init {
            orientation = HORIZONTAL
            isFocusable = false
            descendantFocusability = FOCUS_AFTER_DESCENDANTS
        }

        fun setDestinations(destinations: List<TvDestination>) {
            removeAllViews()
            tabs.clear()
            val spacing = resources.getDimensionPixelSize(R.dimen.tv_tab_spacing)
            destinations.forEachIndexed { index, destination ->
                val tab =
                    TextView(context, null, 0, R.style.TvTab).apply {
                        id = View.generateViewId()
                        setText(destination.titleRes)
                        isSelected = destination == selectedDestination
                        setOnClickListener { onDestinationSelected?.invoke(destination) }
                    }
                addView(
                    tab,
                    LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT).apply {
                        if (index > 0) marginStart = spacing
                    },
                )
                tabs[destination] = tab
            }
            tabs.values.firstOrNull()?.nextFocusLeftId = tabs.values.first().id
            tabs.values.lastOrNull()?.nextFocusRightId = tabs.values.last().id
        }

        /** Moves focus to the selected tab, or the first tab when none is selected. */
        fun focusSelectedTab(): Boolean = (tabs[selectedDestination] ?: tabs.values.firstOrNull())?.requestFocus() == true
    }
