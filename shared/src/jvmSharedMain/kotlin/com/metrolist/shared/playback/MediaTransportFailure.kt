package com.metrolist.shared.playback

import com.metrolist.innertubex.sabr.findSabrProtocolException
import java.io.IOException

fun Throwable.isMediaTransportFailure(): Boolean {
    if (findSabrProtocolException() != null) return true
    val visited = mutableSetOf<Throwable>()
    var current: Throwable? = this
    while (current != null && visited.add(current)) {
        if (current is IOException) return true
        current = current.cause
    }
    return false
}
