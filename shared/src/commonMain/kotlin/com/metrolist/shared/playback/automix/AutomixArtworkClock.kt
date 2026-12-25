package com.metrolist.shared.playback.automix

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.sync.Mutex
import kotlin.math.abs

/** Smooths sampled media time without letting a pause rewind an extrapolated artwork frame. */
class AutomixArtworkClock(
    initialPositionMs: Long,
) {
    internal val frameDriver = Mutex()
    internal var displayedPositionMs by mutableFloatStateOf(initialPositionMs.toFloat())
        private set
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
        if (previousFrame == frameTimeNanos) return displayedPositionMs
        val speed = playbackSpeed.takeIf { it.isFinite() && it > 0f } ?: 0f
        val sampleChanged = positionMs != sampledPositionMs
        val seeked = positionMs < sampledPositionMs || (sampleChanged && abs(positionMs.toFloat() - displayedPositionMs) > 400f)
        if (previousFrame == null || sampleChanged || isPlaying != wasPlaying || speed != previousPlaybackSpeed) {
            sampledPositionMs = positionMs
            sampleTimeNanos = frameTimeNanos
        }

        if (previousFrame == null || seeked || (!isPlaying && !wasPlaying && sampleChanged)) {
            displayedPositionMs = positionMs.toFloat()
        } else if (isPlaying && wasPlaying) {
            val elapsedMs = (frameTimeNanos - sampleTimeNanos).coerceAtLeast(0L) / 1_000_000f
            val predictedPositionMs = sampledPositionMs + elapsedMs.coerceAtMost(150f) * speed
            val frameMs = (frameTimeNanos - previousFrame).coerceAtLeast(0L) / 1_000_000f
            val advancedPositionMs = displayedPositionMs + frameMs * speed
            val correctedPositionMs = advancedPositionMs + (predictedPositionMs - advancedPositionMs) * .2f
            displayedPositionMs =
                if (correctedPositionMs.isFinite()) {
                    correctedPositionMs.coerceIn(displayedPositionMs, maxOf(displayedPositionMs, predictedPositionMs))
                } else {
                    sampledPositionMs.toFloat()
                }
        }

        previousFrameTimeNanos = frameTimeNanos
        wasPlaying = isPlaying
        previousPlaybackSpeed = speed
        return displayedPositionMs
    }
}
