@file:OptIn(ExperimentalForeignApi::class)

package com.metrolist.shared.playback.automix

import com.metrolist.shared.playback.IOS_CROSSFADE_BRIDGE_SAMPLE_RATE
import com.metrolist.shared.playback.decodePcm
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import org.metrolist.beatweave.MixCancelledException
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.duration
import platform.CoreMedia.CMTimeGetSeconds
import platform.Foundation.NSThread
import platform.Foundation.NSURL

data class MixFile(
    val path: String,
)

internal fun automixPlatform(): AutomixPlatform? = AutomixPlatform(analyzeAhead = flowOf(false))

internal val mixCompletions = emptyFlow<String>()

internal fun waitForMix(ms: Long) = NSThread.sleepForTimeInterval(ms / 1000.0)

internal fun decodeAutomixTrack(
    source: MixFile,
    sampleRate: Int?,
    window: AutomixWindow,
    isCancelled: () -> Boolean,
): SongPcm {
    val rate = sampleRate ?: IOS_CROSSFADE_BRIDGE_SAMPLE_RATE
    val url = NSURL.fileURLWithPath(source.path)
    val start =
        window.startSeconds ?: (CMTimeGetSeconds(AVURLAsset(uRL = url, options = null).duration) - window.seconds).coerceAtLeast(0.0)
    require(start.isFinite())
    var pcm: SongPcm? = null
    val decoded =
        decodePcm(url, start, window.seconds, rate) { first, samples, count ->
            if (isCancelled()) throw MixCancelledException()
            val target = pcm ?: SongPcm(rate, first, window.seconds).also { pcm = it }
            target.add(ShortArray(count) { s16(samples[it]) })
            true
        }
    check(decoded)
    return checkNotNull(pcm)
}

internal fun decodeAutomixMono(
    source: MixFile,
    urgent: Boolean,
    isCancelled: () -> Boolean,
): MonoPcm {
    val mono = MonoPcm()
    val decoded =
        decodePcm(NSURL.fileURLWithPath(source.path), 0.0, null, AUTOMIX_ANALYSIS_SAMPLE_RATE, channels = 1) { _, samples, count ->
            if (isCancelled()) throw MixCancelledException()
            for (i in 0 until count) mono.add(s16(samples[i]))
            mono.size <= 601 * AUTOMIX_ANALYSIS_SAMPLE_RATE
        }
    check(decoded)
    return mono
}
