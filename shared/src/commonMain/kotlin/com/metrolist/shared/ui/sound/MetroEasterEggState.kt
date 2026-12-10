/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.sound

enum class MetroSkipDirection {
    FORWARD,
    BACKWARD,
}

object MetroEasterEggState {
    private var skipSequence: Long = 0L
    private var lastSkipDirection: MetroSkipDirection = MetroSkipDirection.FORWARD

    fun currentSequence(): Long = skipSequence

    fun markBackwardSkip() {
        skipSequence++
        lastSkipDirection = MetroSkipDirection.BACKWARD
    }

    fun markForwardSkip() {
        skipSequence++
        lastSkipDirection = MetroSkipDirection.FORWARD
    }

    fun skipDirectionFor(lastSeenSequence: Long): Pair<MetroSkipDirection, Long> {
        val currentSeq = skipSequence
        if (currentSeq == lastSeenSequence) return MetroSkipDirection.FORWARD to currentSeq
        return lastSkipDirection to currentSeq
    }
}
