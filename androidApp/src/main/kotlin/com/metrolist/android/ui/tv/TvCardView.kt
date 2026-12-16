package com.metrolist.android.ui.tv

import android.content.Context
import android.graphics.Rect
import android.util.AttributeSet
import android.view.KeyEvent
import android.widget.LinearLayout

/**
 * Focusable card container. Center or Enter clicks, a long press on Center or a press of Menu calls
 * [onMenuRequested], and focus scales the card slightly. The outline comes from `tv_card_background`.
 */
class TvCardView
    @JvmOverloads
    constructor(
        context: Context,
        attrs: AttributeSet? = null,
    ) : LinearLayout(context, attrs) {
        var onMenuRequested: (() -> Unit)? = null

        /** Scale applied while focused. Wide list rows set 1 so the outline stays inside the list. */
        var focusScale: Float = FOCUS_SCALE

        override fun onFocusChanged(
            gainFocus: Boolean,
            direction: Int,
            previouslyFocusedRect: Rect?,
        ) {
            super.onFocusChanged(gainFocus, direction, previouslyFocusedRect)
            val scale = if (gainFocus) focusScale else 1f
            animate()
                .scaleX(scale)
                .scaleY(scale)
                .setDuration(FOCUS_ANIMATION_MS)
                .start()
        }

        override fun onKeyDown(
            keyCode: Int,
            event: KeyEvent,
        ): Boolean =
            when {
                keyCode.isSelectKey() -> {
                    if (event.repeatCount == 0) event.startTracking()
                    true
                }

                keyCode == KeyEvent.KEYCODE_MENU -> {
                    if (event.repeatCount == 0) onMenuRequested?.invoke()
                    onMenuRequested != null
                }

                else -> {
                    super.onKeyDown(keyCode, event)
                }
            }

        override fun onKeyLongPress(
            keyCode: Int,
            event: KeyEvent,
        ): Boolean {
            if (keyCode.isSelectKey() && onMenuRequested != null) {
                onMenuRequested?.invoke()
                return true
            }
            return super.onKeyLongPress(keyCode, event)
        }

        override fun onKeyUp(
            keyCode: Int,
            event: KeyEvent,
        ): Boolean {
            if (!keyCode.isSelectKey()) return super.onKeyUp(keyCode, event)
            if (!event.isCanceled) performClick()
            return true
        }

        private fun Int.isSelectKey() =
            this == KeyEvent.KEYCODE_DPAD_CENTER || this == KeyEvent.KEYCODE_ENTER || this == KeyEvent.KEYCODE_NUMPAD_ENTER

        private companion object {
            const val FOCUS_SCALE = 1.05f
            const val FOCUS_ANIMATION_MS = 120L
        }
    }
