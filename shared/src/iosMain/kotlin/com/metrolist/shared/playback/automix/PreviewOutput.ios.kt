@file:OptIn(ExperimentalForeignApi::class)

package com.metrolist.shared.playback.automix

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.cinterop.get
import kotlinx.cinterop.set
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.launch
import platform.AVFAudio.AVAudioEngine
import platform.AVFAudio.AVAudioFormat
import platform.AVFAudio.AVAudioPCMBuffer
import platform.AVFAudio.AVAudioPlayerNode
import platform.AVFAudio.AVAudioSession
import platform.AVFAudio.AVAudioSessionInterruptionNotification
import platform.AVFAudio.AVAudioSessionInterruptionTypeBegan
import platform.AVFAudio.AVAudioSessionInterruptionTypeKey
import platform.AVFAudio.AVAudioSessionRouteChangeNotification
import platform.AVFAudio.AVAudioSessionRouteChangeReasonKey
import platform.AVFAudio.AVAudioSessionRouteChangeReasonOldDeviceUnavailable
import platform.AVFAudio.setActive
import platform.Foundation.NSNotificationCenter
import platform.Foundation.NSNumber
import platform.Foundation.NSOperationQueue
import platform.UIKit.UIApplicationDidEnterBackgroundNotification

internal fun startPreviewWorker(block: () -> Unit) {
    CoroutineScope(Dispatchers.IO).launch { block() }
}

internal fun requestPreviewFocus(onLost: () -> Unit): (() -> Unit)? {
    if (!AVAudioSession.sharedInstance().setActive(true, error = null)) return null
    val center = NSNotificationCenter.defaultCenter
    val observers =
        listOf(
            center.addObserverForName(AVAudioSessionInterruptionNotification, null, NSOperationQueue.mainQueue) { event ->
                val type = event?.userInfo?.get(AVAudioSessionInterruptionTypeKey) as? NSNumber
                if (type?.unsignedLongValue == AVAudioSessionInterruptionTypeBegan) onLost()
            },
            center.addObserverForName(AVAudioSessionRouteChangeNotification, null, NSOperationQueue.mainQueue) { event ->
                val reason = event?.userInfo?.get(AVAudioSessionRouteChangeReasonKey) as? NSNumber
                if (reason?.unsignedLongValue == AVAudioSessionRouteChangeReasonOldDeviceUnavailable) onLost()
            },
            center.addObserverForName(UIApplicationDidEnterBackgroundNotification, null, NSOperationQueue.mainQueue) { onLost() },
        )
    return { observers.forEach { center.removeObserver(it) } }
}

internal fun openPreviewOutput(sampleRate: Int): PreviewOutput = IosPreviewOutput(sampleRate)

private class IosPreviewOutput(
    private val rate: Int,
) : PreviewOutput {
    private val engine = AVAudioEngine()
    private val node = AVAudioPlayerNode()
    private val format = AVAudioFormat(standardFormatWithSampleRate = rate.toDouble(), channels = 2u)
    private var written = 0L

    init {
        engine.attachNode(node)
        engine.connect(node, engine.mainMixerNode, format)
        check(engine.startAndReturnError(null))
    }

    override val playedFrames: Long
        get() =
            node.lastRenderTime
                ?.let { node.playerTimeForNodeTime(it) }
                ?.sampleTime
                ?.coerceAtLeast(0L) ?: 0L

    override fun write(
        samples: ShortArray,
        frames: Int,
        isStopped: () -> Boolean,
    ) {
        // Bound latency when a curve changes and give up if the audio route stopped rendering.
        var waits = 0
        while (written - playedFrames > rate / 10) {
            if (isStopped()) return
            check(engine.running && waits++ < 200)
            waitForMix(5)
        }
        val buffer = AVAudioPCMBuffer(pCMFormat = format, frameCapacity = frames.toUInt())
        buffer.frameLength = frames.toUInt()
        val channels = checkNotNull(buffer.floatChannelData)
        for (channel in 0..1) {
            val data = checkNotNull(channels[channel])
            for (i in 0 until frames) data[i] = samples[2 * i + channel] / 32768f
        }
        node.scheduleBuffer(buffer, completionHandler = null)
        if (written == 0L) node.play()
        written += frames
    }

    override fun close() {
        node.stop()
        engine.stop()
    }
}
