package com.metrolist.shared.ui.utils

import androidx.compose.runtime.withFrameNanos

internal actual fun frameClockNowNanos(): Long? = null

internal actual suspend fun awaitEachFrame(onFrame: (frameTimeNanos: Long) -> Boolean) {
    while (withFrameNanos(onFrame)) Unit
}
