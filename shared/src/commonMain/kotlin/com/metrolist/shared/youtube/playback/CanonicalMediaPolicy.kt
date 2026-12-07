package com.metrolist.shared.youtube.playback

/** Reports whether synchronized playback requires keeping the queued track's canonical stream. */
fun interface CanonicalMediaPolicy {
    fun keepsCanonicalMedia(): Boolean
}
