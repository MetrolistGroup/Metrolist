/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.sound

import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

enum class MetroSkipDirection {
    FORWARD,
    BACKWARD,
}

object MetroEasterEggState {
    private var lastSkipDirection: MetroSkipDirection = MetroSkipDirection.FORWARD
    private var lastBackwardMark: TimeSource.Monotonic.ValueTimeMark? = null

    fun markBackwardSkip() {
        lastSkipDirection = MetroSkipDirection.BACKWARD
        lastBackwardMark = TimeSource.Monotonic.markNow()
    }

    fun markForwardSkip() {
        lastSkipDirection = MetroSkipDirection.FORWARD
        lastBackwardMark = null
    }

    fun consumeSkipDirection(): MetroSkipDirection {
        val dir = lastSkipDirection
        val mark = lastBackwardMark
        lastSkipDirection = MetroSkipDirection.FORWARD
        lastBackwardMark = null
        return if (dir == MetroSkipDirection.BACKWARD && mark != null && mark.elapsedNow() <= 2.seconds) {
            MetroSkipDirection.BACKWARD
        } else {
            MetroSkipDirection.FORWARD
        }
    }
}
