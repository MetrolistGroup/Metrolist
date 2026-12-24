@file:OptIn(ExperimentalForeignApi::class, BetaInteropApi::class)

package com.metrolist.shared.playback

import kotlinx.cinterop.BetaInteropApi
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.runBlocking
import platform.AVFoundation.AVAssetReader
import platform.AVFoundation.AVAssetReaderTrackOutput
import platform.AVFoundation.AVAssetTrack
import platform.AVFoundation.AVMediaTypeVideo
import platform.AVFoundation.AVURLAsset
import platform.AVFoundation.duration
import platform.AVFoundation.tracksWithMediaType
import platform.CoreFoundation.CFRelease
import platform.CoreMedia.CMSampleBufferGetNumSamples
import platform.CoreMedia.CMSampleBufferGetPresentationTimeStamp
import platform.CoreMedia.CMTimeGetSeconds
import platform.Foundation.NSData
import platform.Foundation.NSFileManager
import platform.Foundation.NSTemporaryDirectory
import platform.Foundation.NSURL
import platform.Foundation.NSUUID
import platform.Foundation.create
import kotlin.io.encoding.Base64
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class IosAnimatedArtworkRemuxerTest {
    @Test
    fun movesFragmentedClipToStartOfTimeline() {
        val base = "${NSTemporaryDirectory()}${NSUUID().UUIDString}"
        val source = "$base.source.mp4"
        val destination = "$base.mp4"
        val fileManager = NSFileManager.defaultManager
        try {
            val bytes = Base64.decode(FRAGMENTED_CLIP)
            val data = bytes.usePinned { NSData.create(it.addressOf(0), bytes.size.toULong()) }
            assertTrue(fileManager.createFileAtPath(source, contents = data, attributes = null))

            assertTrue(runBlocking { remuxAnimatedArtwork(source, destination) })

            val asset = AVURLAsset(uRL = NSURL.fileURLWithPath(destination), options = null)
            assertEquals(1.0, CMTimeGetSeconds(asset.duration), 0.05)
            val times = presentationTimes(asset)
            assertEquals(10, times.size)
            assertEquals(0.0, times.min(), 0.01)
            assertEquals(0.9, times.max(), 0.01)
        } finally {
            fileManager.removeItemAtPath(source, error = null)
            fileManager.removeItemAtPath(destination, error = null)
        }
    }

    private fun presentationTimes(asset: AVURLAsset): List<Double> {
        val output =
            AVAssetReaderTrackOutput(
                track = asset.tracksWithMediaType(AVMediaTypeVideo).single() as AVAssetTrack,
                outputSettings = null,
            )
        val reader = AVAssetReader(asset = asset, error = null)
        reader.addOutput(output)
        assertTrue(reader.startReading())
        return buildList {
            while (true) {
                val sample = output.copyNextSampleBuffer() ?: break
                if (CMSampleBufferGetNumSamples(sample) > 0L) {
                    add(CMTimeGetSeconds(CMSampleBufferGetPresentationTimeStamp(sample)))
                }
                CFRelease(sample)
            }
        }
    }
}

// Ten 64x64 H.264 frames in two fragments that start at ten seconds, like Apple Music motion artwork.
private const val FRAGMENTED_CLIP =
    "AAAAHGZ0eXBpc281AAACAGlzbzVpc282bXA0MQAAAu5tb292AAAAbG12aGQAAAAAAAAAAAAAAAAAAAPoAAAAAAABAAABAAAAAAAAAAAAAAAAAQ" +
        "AAAAAAAAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAACAAAB8HRyYWsAAABcdGtoZAAAAAMA" +
        "AAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAQAAAAAAAAAAAAAAAAAAAAEAAAAAAAAAAAAAAAAAAEAAAAAAQAAAAEAAAAAAAY" +
        "xtZGlhAAAAIG1kaGQAAAAAAAAAAAAAAAAAACgAAAAAAFXEAAAAAAAtaGRscgAAAAAAAAAAdmlkZQAAAAAAAAAAAAAAAFZpZGVvSGFuZGxlcgAA" +
        "AAE3bWluZgAAABR2bWhkAAAAAQAAAAAAAAAAAAAAJGRpbmYAAAAcZHJlZgAAAAAAAAABAAAADHVybCAAAAABAAAA93N0YmwAAACrc3RzZAAAAA" +
        "AAAAABAAAAm2F2YzEAAAAAAAAAAQAAAAAAAAAAAAAAAAAAAAAAQABAAEgAAABIAAAAAAAAAAEVTGF2YzYzLjI0LjEwMCBsaWJ4MjY0AAAAAAAA" +
        "AAAAAAAY//8AAAA1YXZjQwFkAAr/4QAYZ2QACqzZRCbARAAAAwAEAAADAFA8SJZYAQAGaOvgTSyL/fj4AAAAABBwYXNwAAAAAQAAAAEAAAAQc3" +
        "R0cwAAAAAAAAAAAAAAEHN0c2MAAAAAAAAAAAAAABRzdHN6AAAAAAAAAAAAAAAAAAAAEHN0Y28AAAAAAAAAAAAAAChtdmV4AAAAIHRyZXgAAAAA" +
        "AAAAAQAAAAEAAAAAAAAAAAAAAAAAAABidWR0YQAAAFptZXRhAAAAAAAAACFoZGxyAAAAAAAAAABtZGlyYXBwbAAAAAAAAAAAAAAAAC1pbHN0AA" +
        "AAJal0b28AAAAdZGF0YQAAAAEAAAAATGF2ZjYzLjE2LjEwMAAAAJBtb29mAAAAEG1maGQAAAAAAAAAAQAAAHh0cmFmAAAAHHRmaGQAAgA4AAAA" +
        "AQAABAAAAAD1AQEAAAAAABR0ZmR0AQAAAAAAAAAAAZAAAAAAQHRydW4AAAoFAAAABQAAAJgCAAAAAAAA9QAACAAAAAAXAAAQAAAAAAwAAAQAAA" +
        "AADAAABAAAAAAWAAAIAAAAAUJtZGF0AAAA8WWIhADfdt4H8z595/P92na4v8GIvFDaH3v6fcXqTVjSCrWsnNdVwgDhj+ZYTW1moZjJH2Q9b2We" +
        "PQ2pmEmbnTTx3pK8AbYx4qJaRw1FhnYuzCJlVEL3S81ONV9a3Vy/zKYK3q57XuKuZw2NyYVgdk0fumIlvufSmJnPGvvCdgRnae85ngFNeih2Fl" +
        "9mcsmqjXFVtAzYw2yO6PjZpa+3WIdU/61VNSu6TJzVC80C+gV20JEC3UKWqVcxlA5wjitmrpMdcQ3YKPOhg9RkvaeDxEPwXfKxGRnsGfwQbrrT" +
        "y9fDGiz90PkN0kmV0t6W/vFct/8AAAATQZojbEZ/jMQgoC74IA12hYJMPgAAAAhBnkF4jP+pgQAAAAgBnmJqRn+pgAAAABJBmmRJqEFomUwIz5" +
        "WS6PnM27sAAACQbW9vZgAAABBtZmhkAAAAAAAAAAIAAAB4dHJhZgAAABx0ZmhkAAIAOAAAAAEAAAQAAAABCgEBAAAAAAAUdGZkdAEAAAAAAAAA" +
        "AAGkAAAAAEB0cnVuAAAKBQAAAAUAAACYAgAAAAAAAQoAAAgAAAAAGQAAEAAAAAAMAAAEAAAAAAwAAAQAAAAAEQAACAAAAAFUbWRhdAAAAQZliI" +
        "IAJ8zKnF0N2XnlVfScKs5GjzT+TS1ibpqT07N08I7POCBqttIXvSiJwqaPMsJr6x+Oop4M/0z4/2uy7BrOSjnTTyTwZ3Ww6GFIo8Q2NRYZ2MUn" +
        "2NVQ/90vNSqnmyt1cr9Ak2q8+US8L6vV0+gF0yZ+jLPnSGNvufRI8DNtJelN+r8jE7uOXPZBL9NNCmzbfaQyDKiRzpL/Rh4Jti1rEK7W9dCQBM" +
        "3xIEy0zw6rm0KcE8PB6VAAmrV6K3bK4lTJ+wqVIzfNkkqUEhDKG4MTFZ2fXxGz+s7MQ3LKFe+haSd7r7fy5AD3GgicZaO5AsnbtjHw200eqZZp" +
        "tDEo0tW+pu+CuolRAAAAFUGaI2xGf4n7YyqVVBgQD51kqx6UWQAAAAhBnkF4jP+pgQAAAAgBnmJqRn+pgAAAAA1BmmRJqEFomUwIz3tA"
