package com.metrolist.shared.playback.automix

import kotlin.math.abs

/** Smooths sampled media time without letting a pause rewind an extrapolated artwork frame. */
class AutomixArtworkClock(
    initialPositionMs: Long,
) {
    private var displayedPositionMs = initialPositionMs.toFloat()
    private var sampledPositionMs = initialPositionMs
    private var sampleTimeNanos = 0L
    private var previousFrameTimeNanos: Long? = null
    private var wasPlaying = false
    private var previousPlaybackSpeed = 1f

    fun positionAt(
        positionMs: Long,
        isPlaying: Boolean,
        playbackSpeed: Float,
        frameTimeNanos: Long,
    ): Float {
        val previousFrame = previousFrameTimeNanos
        val sampleChanged = positionMs != sampledPositionMs
        val seeked = sampleChanged && abs(positionMs.toFloat() - displayedPositionMs) > 400f
        if (previousFrame == null || sampleChanged || isPlaying != wasPlaying || playbackSpeed != previousPlaybackSpeed) {
            sampledPositionMs = positionMs
            sampleTimeNanos = frameTimeNanos
        }

        if (previousFrame == null || seeked) {
            displayedPositionMs = positionMs.toFloat()
        } else if (isPlaying && wasPlaying) {
            val elapsedMs = (frameTimeNanos - sampleTimeNanos).coerceAtLeast(0L) / 1_000_000f
            val predictedPositionMs = sampledPositionMs + elapsedMs.coerceAtMost(150f) * playbackSpeed
            val frameMs = (frameTimeNanos - previousFrame).coerceAtLeast(0L) / 1_000_000f
            val advancedPositionMs = displayedPositionMs + frameMs * playbackSpeed
            val correctedPositionMs = advancedPositionMs + (predictedPositionMs - advancedPositionMs) * .2f
            displayedPositionMs =
                correctedPositionMs.coerceIn(
                    displayedPositionMs,
                    maxOf(displayedPositionMs, predictedPositionMs),
                )
        }

        previousFrameTimeNanos = frameTimeNanos
        wasPlaying = isPlaying
        previousPlaybackSpeed = playbackSpeed
        return displayedPositionMs
    }
}
