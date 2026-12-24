package com.metrolist.shared.playback

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import platform.AVFoundation.AVAssetReader
import platform.AVFoundation.AVAssetReaderStatusCompleted
import platform.AVFoundation.AVAssetReaderTrackOutput
import platform.AVFoundation.AVAssetTrack
import platform.AVFoundation.AVAssetWriter
import platform.AVFoundation.AVAssetWriterInput
import platform.AVFoundation.AVAssetWriterStatusCompleted
import platform.AVFoundation.AVAssetWriterStatusWriting
import platform.AVFoundation.AVFileTypeMPEG4
import platform.AVFoundation.AVMediaTypeVideo
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.preferredTransform
import platform.AVFoundation.tracksWithMediaType
import platform.AVFoundation.transform
import platform.CoreFoundation.CFRelease
import platform.CoreMedia.CMSampleBufferGetFormatDescription
import platform.CoreMedia.CMSampleBufferGetNumSamples
import platform.CoreMedia.CMSampleBufferGetPresentationTimeStamp
import platform.CoreMedia.CMSampleBufferRef
import platform.Foundation.NSURL
import kotlin.time.Duration.Companion.milliseconds

/**
 * Copies the video samples of [sourcePath] into a plain MP4 whose timeline starts at zero.
 *
 * Apple Music HLS fragments start around ten seconds and declare no duration, so the lock screen shows
 * a still image when it gets them without their playlist. Both paths need an `.mp4` extension.
 */
@OptIn(ExperimentalForeignApi::class)
internal suspend fun remuxAnimatedArtwork(
    sourcePath: String,
    destinationPath: String,
): Boolean {
    val asset = AVURLAsset(uRL = NSURL.fileURLWithPath(sourcePath), options = null)
    val track = asset.tracksWithMediaType(AVMediaTypeVideo).firstOrNull() as? AVAssetTrack ?: return false
    val reader = AVAssetReader(asset = asset, error = null)
    val output = AVAssetReaderTrackOutput(track = track, outputSettings = null)
    if (!reader.canAddOutput(output)) return false
    reader.addOutput(output)
    val writer =
        AVAssetWriter(uRL = NSURL.fileURLWithPath(destinationPath), fileType = AVFileTypeMPEG4, error = null)
    var finished = false
    try {
        if (!reader.startReading()) return false
        var input: AVAssetWriterInput? = null
        while (true) {
            currentCoroutineContext().ensureActive()
            val sample = output.copyNextSampleBuffer() ?: break
            try {
                // The reader reports the empty lead-in as a buffer without samples.
                if (CMSampleBufferGetNumSamples(sample) == 0L) continue
                val activeInput = input ?: startWriting(writer, track, sample)?.also { input = it } ?: return false
                while (!activeInput.readyForMoreMediaData) {
                    if (writer.status != AVAssetWriterStatusWriting) return false
                    delay(5.milliseconds)
                }
                if (!activeInput.appendSampleBuffer(sample)) return false
            } finally {
                CFRelease(sample)
            }
        }
        if (reader.status != AVAssetReaderStatusCompleted) return false
        val activeInput = input ?: return false
        activeInput.markAsFinished()
        val completion = CompletableDeferred<Unit>()
        writer.finishWritingWithCompletionHandler { completion.complete(Unit) }
        completion.await()
        finished = writer.status == AVAssetWriterStatusCompleted
        return finished
    } finally {
        reader.cancelReading()
        if (!finished && writer.status == AVAssetWriterStatusWriting) writer.cancelWriting()
    }
}

@OptIn(ExperimentalForeignApi::class)
private fun startWriting(
    writer: AVAssetWriter,
    track: AVAssetTrack,
    firstSample: CMSampleBufferRef,
): AVAssetWriterInput? {
    val input =
        AVAssetWriterInput(
            mediaType = AVMediaTypeVideo,
            outputSettings = null,
            sourceFormatHint = CMSampleBufferGetFormatDescription(firstSample),
        )
    input.expectsMediaDataInRealTime = false
    input.transform = track.preferredTransform
    if (!writer.canAddInput(input)) return null
    writer.addInput(input)
    if (!writer.startWriting()) return null
    writer.startSessionAtSourceTime(CMSampleBufferGetPresentationTimeStamp(firstSample))
    return input
}
