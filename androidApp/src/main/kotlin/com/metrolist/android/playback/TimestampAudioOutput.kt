package com.metrolist.android.playback

import android.media.AudioTimestamp
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.audio.AudioOutput
import androidx.media3.exoplayer.audio.ForwardingAudioOutput
import java.nio.ByteBuffer

internal class TimestampAudioOutput(
    output: AudioOutput,
    private val bytesPerFrame: Int,
    private val readTimestamp: (AudioTimestamp) -> Boolean,
    nanoTime: () -> Long = System::nanoTime,
) : ForwardingAudioOutput(output) {
    private val clock = AudioTimestampClock(output.sampleRate, readTimestamp, nanoTime)
    private var writtenBytes = 0L
    private var playing = false
    private var stopped = false
    private var pausedPositionUs: Long? = null

    val lastTimestamp: AudioTimestamp? get() = clock.lastTimestamp

    @Volatile private var routeGeneration = 0L
    private var observedRouteGeneration = 0L
    private var lastPositionUs = 0L

    // AudioTrack.getPlaybackParams allocates through JNI; read it lazily during playback and invalidate on changes.
    private var speed: Float? = null
    private var speedReadFailed = false

    fun onRoutingChanged() {
        routeGeneration++
    }

    override fun getPositionUs(): Long {
        val fallbackUs = super.getPositionUs()
        if (!playing) return pausedPositionUs ?: fallbackUs
        val generation = routeGeneration
        if (generation != observedRouteGeneration) {
            observedRouteGeneration = generation
            clock.reset()
        }
        val currentSpeed =
            speed ?: if (speedReadFailed) {
                null
            } else {
                readPlaybackSpeed().also {
                    if (it != null) speed = it else speedReadFailed = true
                }
            }
        val writtenFrames = writtenBytes / bytesPerFrame
        val positionUs =
            currentSpeed?.let { clock.positionUs(writtenFrames, it, sampleTimestamp = !stopped) }
                ?: fallbackUs
        lastPositionUs = maxOf(lastPositionUs, positionUs)
        return lastPositionUs
    }

    override fun write(
        buffer: ByteBuffer,
        encodedAccessUnitCount: Int,
        presentationTimeUs: Long,
    ): Boolean {
        val start = buffer.position()
        return super.write(buffer, encodedAccessUnitCount, presentationTimeUs).also {
            writtenBytes += buffer.position() - start
        }
    }

    override fun play() {
        clock.reset(keepResumeAnchor = true)
        pausedPositionUs = null
        if (speed == null) speedReadFailed = false
        super.play()
        playing = true
    }

    override fun pause() {
        if (playing) pausedPositionUs = positionUs
        super.pause()
        playing = false
        clock.reset(keepResumeAnchor = true)
    }

    override fun stop() {
        stopped = true
        super.stop()
    }

    override fun flush() {
        super.flush()
        writtenBytes = 0L
        stopped = false
        pausedPositionUs = null
        lastPositionUs = 0L
        if (speed == null) speedReadFailed = false
        clock.reset(resetFrames = true)
    }

    override fun setPlaybackParameters(playbackParams: PlaybackParameters) {
        super.setPlaybackParameters(playbackParams)
        speed = null
        speedReadFailed = false
        clock.reset()
    }

    private fun readPlaybackSpeed(): Float? =
        try {
            playbackParameters.speed
        } catch (_: RuntimeException) {
            null
        }
}

internal class AudioTimestampClock(
    private val sampleRate: Int,
    private val readTimestamp: (AudioTimestamp) -> Boolean,
    private val nanoTime: () -> Long,
) {
    private val timestamp = AudioTimestamp()

    // Diagnostics read this only on the playback thread, without another native timestamp query.
    val lastTimestamp: AudioTimestamp? get() = timestamp.takeIf { previousFrames >= 0L }

    private var validFromNs = nanoTime()
    private var lastPollNs = Long.MIN_VALUE
    private var previousFrames = -1L
    private var previousTimeNs = Long.MIN_VALUE
    private var resumeAnchorFrames = -1L
    private var rawFrames = 0L
    private var wrapFrames = 0L
    private var advancing = false

    fun reset(
        resetFrames: Boolean = false,
        keepResumeAnchor: Boolean = false,
    ) {
        resumeAnchorFrames =
            if (keepResumeAnchor) {
                if (advancing && previousFrames >= 0L) previousFrames else resumeAnchorFrames
            } else {
                -1L
            }
        validFromNs = nanoTime()
        lastPollNs = Long.MIN_VALUE
        previousFrames = -1L
        previousTimeNs = Long.MIN_VALUE
        advancing = false
        if (resetFrames) {
            rawFrames = 0L
            wrapFrames = 0L
        }
    }

    fun positionUs(
        writtenFrames: Long,
        speed: Float,
        sampleTimestamp: Boolean = true,
    ): Long? {
        val nowNs = nanoTime()
        val pollIntervalNs =
            if (advancing || (nowNs - validFromNs > INITIAL_FAST_POLL_WINDOW_NS && previousFrames < 0L)) {
                STEADY_POLL_INTERVAL_NS
            } else {
                FAST_POLL_INTERVAL_NS
            }
        if (sampleTimestamp && (lastPollNs == Long.MIN_VALUE || nowNs - lastPollNs >= pollIntervalNs)) {
            lastPollNs = nowNs
            val available =
                try {
                    readTimestamp(timestamp)
                } catch (_: RuntimeException) {
                    false
                }
            if (!available || timestamp.nanoTime < validFromNs || timestamp.framePosition < 0L) {
                advancing = false
                previousFrames = -1L
                resumeAnchorFrames = -1L
                return null
            }
            val raw = timestamp.framePosition
            val wrapped = rawFrames - raw >= (1L shl 31)
            val frames = raw + wrapFrames + if (wrapped) 1L shl 32 else 0L
            val projectedUs = timestampPositionUs(frames, timestamp.nanoTime, nowNs, speed)
            val writtenUs = Util.sampleCountToDurationUs(writtenFrames, sampleRate)
            if (frames > writtenFrames || (raw < rawFrames && !wrapped) || timestamp.nanoTime < previousTimeNs ||
                projectedUs > writtenUs
            ) {
                advancing = false
                previousFrames = -1L
                resumeAnchorFrames = -1L
                return null
            }
            if (projectedUs < 0L) {
                // AudioFlinger reports frame 0 with a future nanoTime while the first frame is still in flight.
                val futureDeltaNs = timestamp.nanoTime - nowNs
                if (futureDeltaNs in 1L..MAX_FUTURE_TIMESTAMP_NS && nowNs - validFromNs <= MAX_STARTUP_HOLD_NS) {
                    rawFrames = raw
                    if (wrapped) wrapFrames += 1L shl 32
                    previousFrames = frames
                    previousTimeNs = timestamp.nanoTime
                    advancing = false
                    return 0L
                }
                advancing = false
                previousFrames = -1L
                resumeAnchorFrames = -1L
                return null
            }
            if (frames == previousFrames && timestamp.nanoTime > previousTimeNs) advancing = false
            val advancedFromPrevious = frames > previousFrames && timestamp.nanoTime > previousTimeNs && previousFrames >= 0L
            val advancedFromResume = previousFrames < 0L && resumeAnchorFrames >= 0L && frames > resumeAnchorFrames
            if (advancedFromPrevious || advancedFromResume) {
                advancing = true
                resumeAnchorFrames = -1L
            }
            rawFrames = raw
            if (wrapped) wrapFrames += 1L shl 32
            previousFrames = frames
            previousTimeNs = timestamp.nanoTime
        }
        if (!advancing) {
            return if (previousFrames >= 0L && previousTimeNs > nowNs && nowNs - validFromNs <= MAX_STARTUP_HOLD_NS) {
                0L
            } else {
                null
            }
        }
        val positionUs = timestampPositionUs(previousFrames, previousTimeNs, nowNs, speed)
        val writtenUs = Util.sampleCountToDurationUs(writtenFrames, sampleRate)
        if (positionUs >= writtenUs) {
            // Underruns and drained streams need a fresh timestamp before extrapolating again.
            reset()
            return writtenUs
        }
        return positionUs.takeIf { it >= 0L }
    }

    private fun timestampPositionUs(
        frames: Long,
        timestampNs: Long,
        nowNs: Long,
        speed: Float,
    ): Long = Util.sampleCountToDurationUs(frames, sampleRate) + ((nowNs - timestampNs) / 1_000L * speed).toLong()

    companion object {
        private const val FAST_POLL_INTERVAL_NS = 10_000_000L
        private const val STEADY_POLL_INTERVAL_NS = 500_000_000L
        private const val INITIAL_FAST_POLL_WINDOW_NS = 2_000_000_000L
        private const val MAX_FUTURE_TIMESTAMP_NS = 2_000_000_000L
        private const val MAX_STARTUP_HOLD_NS = 1_000_000_000L
    }
}
