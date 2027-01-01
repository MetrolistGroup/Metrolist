package com.metrolist.shared.ui.utils

import androidx.compose.runtime.withFrameNanos

// Compose on Android takes its frame times from Choreographer, which uses System.nanoTime().
internal actual fun frameClockNowNanos(): Long? = System.nanoTime()

// Steps run on Compose's own frame clock, so each scroll lands before that frame's layout and draw.
internal actual suspend fun awaitEachFrame(onFrame: (frameTimeNanos: Long) -> Boolean) {
    do {
        val more = withFrameNanos(onFrame)
    } while (more)
}
