package com.metrolist.android.playback

import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.util.Util
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.LoadControl
import androidx.media3.exoplayer.analytics.PlayerId
import androidx.media3.exoplayer.source.TrackGroupArray
import androidx.media3.exoplayer.trackselection.ExoTrackSelection
import androidx.media3.exoplayer.upstream.DefaultAllocator

private const val AUDIO_BURST_TARGET_BYTES = 4 * 1024 * 1024
private const val AUDIO_BURST_MAX_BUFFER_US = 180_000_000L
private const val AUDIO_BURST_REFILL_DURATION_US = 20_000_000L

internal fun playbackTargetBufferBytes(hasVideo: Boolean): Int =
    if (hasVideo) {
        DefaultLoadControl.DEFAULT_VIDEO_BUFFER_SIZE_FOR_LOCAL_PLAYBACK + DefaultLoadControl.DEFAULT_AUDIO_BUFFER_SIZE
    } else {
        AUDIO_BURST_TARGET_BYTES
    }

internal fun createPlaybackLoadControl(
    bufferForPlaybackMs: Int = 500,
    bufferForPlaybackAfterRebufferMs: Int = 2_000,
): DefaultLoadControl = PlaybackLoadControl(bufferForPlaybackMs, bufferForPlaybackAfterRebufferMs)

private class PlaybackLoadControl(
    bufferForPlaybackMs: Int,
    bufferForPlaybackAfterRebufferMs: Int,
) : DefaultLoadControl(
        DefaultAllocator(true, C.DEFAULT_BUFFER_SEGMENT_SIZE),
        10_000,
        10_000,
        20_000,
        20_000,
        bufferForPlaybackMs,
        bufferForPlaybackMs,
        bufferForPlaybackAfterRebufferMs,
        bufferForPlaybackAfterRebufferMs,
        C.LENGTH_UNSET,
        false,
        false,
        0,
        false,
        emptyMap(),
    ) {
    private var usesAudioBursts = false
    private var loadingAudioBurst = false

    override fun onPrepared(playerId: PlayerId) {
        usesAudioBursts = false
        loadingAudioBurst = false
        super.onPrepared(playerId)
    }

    override fun onTracksSelected(
        parameters: LoadControl.Parameters,
        trackGroups: TrackGroupArray,
        trackSelections: Array<out ExoTrackSelection?>,
    ) {
        val windowIndex = parameters.timeline.getPeriodByUid(parameters.mediaPeriodId.periodUid, Timeline.Period()).windowIndex
        val uri =
            parameters.timeline
                .getWindow(windowIndex, Timeline.Window())
                .mediaItem.localConfiguration
                ?.uri
        val isNetworkAudioUri =
            uri?.scheme in listOf("http", "https") ||
                (uri?.scheme == "metrolist" && uri.host == "sabr")
        usesAudioBursts =
            isNetworkAudioUri &&
            trackSelections.any { it?.trackGroup?.type == C.TRACK_TYPE_AUDIO } &&
            trackSelections.none { it?.trackGroup?.type == C.TRACK_TYPE_VIDEO }
        loadingAudioBurst = false
        super.onTracksSelected(parameters, trackGroups, trackSelections)
    }

    override fun shouldContinueLoading(parameters: LoadControl.Parameters): Boolean {
        if (!usesAudioBursts) return super.shouldContinueLoading(parameters)
        val byteBudgetReached = getAllocator(parameters.playerId).totalBytesAllocated >= playbackTargetBufferBytes(false)
        val refillDurationUs =
            Util
                .getMediaDurationForPlayoutDuration(AUDIO_BURST_REFILL_DURATION_US, parameters.playbackSpeed.coerceAtLeast(1f))
                .coerceAtMost(AUDIO_BURST_MAX_BUFFER_US)
        loadingAudioBurst =
            when {
                byteBudgetReached || parameters.bufferedDurationUs >= AUDIO_BURST_MAX_BUFFER_US -> false
                parameters.bufferedDurationUs < refillDurationUs -> true
                else -> loadingAudioBurst
            }
        return loadingAudioBurst
    }

    override fun calculateTargetBufferBytes(
        parameters: LoadControl.Parameters,
        trackSelectionArray: Array<out ExoTrackSelection?>,
    ): Int = playbackTargetBufferBytes(trackSelectionArray.any { it?.trackGroup?.type == C.TRACK_TYPE_VIDEO })
}
