package com.metrolist.android.ui.tv

import android.view.View

/**
 * Requests default focus once when a screen's data first arrives. It never takes focus from another
 * screen element such as the top tab strip: it only acts when nothing in the window has focus, or the
 * focus sits inside [screen] (for example on a status message that is being replaced by content).
 */
class TvDefaultFocus(
    private val screen: View,
) {
    private var requested = false

    fun reset() {
        requested = false
    }

    /** Call whenever data changes. [target] runs after layout and may return null while nothing is focusable yet. */
    fun onDataArrived(
        hasData: Boolean,
        target: () -> View?,
    ) {
        if (requested || !hasData) return
        screen.post {
            if (requested) return@post
            val focused = screen.rootView.findFocus()
            if (focused != null && !screen.hasFocus()) {
                requested = true
                return@post
            }
            val view = target() ?: return@post
            requested = true
            view.requestFocus()
        }
    }
}
