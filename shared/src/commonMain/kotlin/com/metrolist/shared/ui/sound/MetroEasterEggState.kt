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
    private var skipSequence: Long = 0L
    private var lastSkipDirection: MetroSkipDirection = MetroSkipDirection.FORWARD
    private var lastBackwardMark: TimeSource.Monotonic.ValueTimeMark? = null

    fun currentSequence(): Long = skipSequence

    fun markBackwardSkip() {
        skipSequence++
        lastSkipDirection = MetroSkipDirection.BACKWARD
        lastBackwardMark = TimeSource.Monotonic.markNow()
    }

    fun markForwardSkip() {
        skipSequence++
        lastSkipDirection = MetroSkipDirection.FORWARD
        lastBackwardMark = null
    }

    fun skipDirectionFor(lastSeenSequence: Long): Pair<MetroSkipDirection, Long> {
        val currentSeq = skipSequence
        if (currentSeq == lastSeenSequence) return MetroSkipDirection.FORWARD to currentSeq
        val mark = lastBackwardMark
        val dir =
            if (lastSkipDirection == MetroSkipDirection.BACKWARD && mark != null && mark.elapsedNow() <= 2.seconds) {
                MetroSkipDirection.BACKWARD
            } else {
                MetroSkipDirection.FORWARD
            }
        return dir to currentSeq
    }
}
