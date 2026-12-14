package com.metrolist.shared.playback

data class SleepTimerDefaults(
    val durationMinutes: Int = 15,
    val finishCurrentSong: Boolean = false,
    val fadeOut: Boolean = false,
    val stopAtTimeOfDay: Boolean = false,
    // Minute of the day, 0 until 1440; null until the user saves a time of day.
    val timeOfDayMinutes: Int? = null,
)
