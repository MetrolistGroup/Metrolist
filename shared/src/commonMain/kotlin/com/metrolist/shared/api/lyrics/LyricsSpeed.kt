package com.metrolist.shared.api.lyrics

import com.metrolist.shared.model.LyricsEntry
import com.metrolist.shared.model.WordTimestamp
import kotlin.math.roundToLong

const val DEFAULT_LYRICS_SPEED = 1f
const val MIN_LYRICS_SPEED = 0.5f
const val MAX_LYRICS_SPEED = 2f

/** Retimes lyrics for a song that runs faster or slower than the recording they were timed to. */
fun List<LyricsEntry>.atLyricsSpeed(speed: Float): List<LyricsEntry> {
    if (speed == DEFAULT_LYRICS_SPEED || speed <= 0f) return this
    val factor = speed.toDouble()

    fun List<WordTimestamp>.retimed() = map { it.copy(startTime = it.startTime / factor, endTime = it.endTime / factor) }

    return map { entry ->
        entry.copy(
            time = (entry.time / factor).roundToLong(),
            endTime = entry.endTime?.let { (it / factor).roundToLong() },
            words = entry.words?.retimed(),
            romanizedWords = entry.romanizedWords?.retimed(),
        )
    }
}
