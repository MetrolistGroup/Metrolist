package com.metrolist.shared.playback.automix

import com.metrolist.shared.playback.ffmpeg.DirectPlaybackCache
import java.io.File
import kotlin.concurrent.thread

typealias MixFile = File

internal val mixCompletions get() = DirectPlaybackCache.completions

internal fun waitForMix(ms: Long) = Thread.sleep(ms)

internal fun startPreviewWorker(block: () -> Unit) {
    thread(name = "MixPreview", block = block)
}

/** Null where Mix is unavailable. */
internal expect fun automixPlatform(): AutomixPlatform?

/** Decodes [window] of [source] at [sampleRate], or at its own rate when null. */
internal expect fun decodeAutomixTrack(
    source: File,
    sampleRate: Int?,
    window: AutomixWindow,
    isCancelled: () -> Boolean,
): SongPcm

/** The whole of [source] as 22050 Hz mono, on the same clock as [decodeAutomixTrack]'s. */
internal expect fun decodeAutomixMono(
    source: File,
    urgent: Boolean,
    isCancelled: () -> Boolean,
): MonoPcm

/** Interleaved 16-bit stereo at [sampleRate]. */
internal expect fun openPreviewOutput(sampleRate: Int): PreviewOutput

/** Takes audio focus where the platform has it, calling [onLost] to stop; returns how to give it up, or null when refused. */
internal expect fun requestPreviewFocus(onLost: () -> Unit): (() -> Unit)?
