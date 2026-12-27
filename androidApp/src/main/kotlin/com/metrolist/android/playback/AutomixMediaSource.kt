package com.metrolist.android.playback

import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.Timeline
import androidx.media3.common.util.ExperimentalApi
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.source.ClippingMediaSource
import androidx.media3.exoplayer.source.ForwardingTimeline
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import androidx.media3.exoplayer.source.WrappingMediaSource

/** Clip the playing period in place. Enter the next item on its own clock, keeping its whole seek range. */
@OptIn(UnstableApi::class, ExperimentalApi::class)
internal class AutomixMediaSource(
    source: ProgressiveMediaSource,
    private var entryUs: Long,
) : WrappingMediaSource(
        ClippingMediaSource
            .Builder(source)
            // A discontinuity here finalizes even a shared renderer. AutomixAudioSink drops decoded preroll.
            .setEnableInitialDiscontinuity(entryUs == 0L)
            .setEnableClippingInMediaPeriod(true)
            .build(),
    ) {
    private var child: Timeline? = null

    override fun onChildSourceInfoRefreshed(timeline: Timeline) {
        child = timeline
        val start = entryUs
        if (start == 0L) return refreshSourceInfo(timeline)
        refreshSourceInfo(
            object : ForwardingTimeline(timeline) {
                override fun getWindow(
                    index: Int,
                    window: Timeline.Window,
                    projectionUs: Long,
                ): Timeline.Window =
                    super.getWindow(index, window, projectionUs).apply {
                        if (durationUs == C.TIME_UNSET || start < durationUs) defaultPositionUs = start
                    }
            },
        )
    }

    // Only the automatic entry skips the already mixed intro. Repeat starts at zero.
    fun clearEntry() {
        entryUs = 0L
        child?.let(::refreshSourceInfo)
    }

    override fun releaseSourceInternal() {
        child = null
        super.releaseSourceInternal()
    }
}
