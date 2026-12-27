package com.metrolist.shared.playback

/** An output the user can choose. [id] stays the same when the device reconnects and when the app restarts. */
data class AudioOutputDevice(
    val id: String,
    val name: String,
)
