package com.metrolist.shared.playback

data class SleepTimerDefaults(
    val durationMinutes: Int = 15,
    val finishCurrentSong: Boolean = false,
    val fadeOut: Boolean = false,
    val lockMediaButtons: Boolean = false,
)
