package com.metrolist.android.playback

import android.content.Context
import android.os.Handler
import androidx.compose.runtime.snapshotFlow
import androidx.media3.common.C
import androidx.media3.common.Format
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackParameters
import androidx.media3.common.Player
import androidx.media3.common.Timeline
import androidx.media3.common.TrackSelectionParameters.AudioOffloadPreferences
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.AudioProcessorChain
import androidx.media3.common.audio.BaseAudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.decoder.DecoderInputBuffer
import androidx.media3.decoder.opus.LibopusAudioRenderer
import androidx.media3.exoplayer.DefaultRenderersFactory
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.Renderer
import androidx.media3.exoplayer.audio.AudioOutputProvider
import androidx.media3.exoplayer.audio.AudioRendererEventListener
import androidx.media3.exoplayer.audio.AudioSink
import androidx.media3.exoplayer.audio.AudioTrackAudioOutputProvider
import androidx.media3.exoplayer.audio.DefaultAudioSink
import androidx.media3.exoplayer.audio.ForwardingAudioOutputProvider
import androidx.media3.exoplayer.audio.ForwardingAudioSink
import androidx.media3.exoplayer.audio.MediaCodecAudioRenderer
import androidx.media3.exoplayer.audio.SilenceSkippingAudioProcessor
import androidx.media3.exoplayer.mediacodec.MediaCodecSelector
import androidx.media3.exoplayer.source.MediaSource
import com.metrolist.shared.playback.InstantSilenceDetector
import com.metrolist.shared.playback.PlaybackSeekSource
import com.metrolist.shared.playback.instantSilenceSeekTarget
import com.metrolist.shared.settings.Settings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.abs
import kotlin.math.pow

private const val MUSIC_MINIMUM_SILENCE_DURATION_US = 500_000L
private const val MUSIC_SILENCE_THRESHOLD_DB = -50.0

internal class SilenceSkippingSupport(
    context: Context,
    vararg extraProcessors: AudioProcessor,
    onAudioOutputEvent: ((String, Map<String, String>) -> Unit)? = null,
    onOutputSignal: (AudioOutputSignal) -> Unit = {},
    /** Runs first, so the equalizer applies to the mix it splices in. */
    private val splice: AutomixSpliceAudioProcessor? = null,
) {
    @Volatile var audioOffloadPreferences: AudioOffloadPreferences = AudioOffloadPreferences.DEFAULT
    private val mixing get() = splice?.mixing == true
    private val skipSilence get() = !mixing && Settings.shared.skipSilence

    private val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    private val detector = SilenceDetectorAudioProcessor()
    private val audioPositionDiagnostics = AudioPositionDiagnostics()
    val playoutTracker = AudioPlayoutTracker()
    val positionDiagnostics: Map<String, String> get() = audioPositionDiagnostics.details
    val lastOutputOffloaded: Boolean get() = audioPositionDiagnostics.lastOutputOffloaded

    @Volatile private var equalizer: EqualizerAudioProcessor? = null

    @Volatile
    var audioOutputDetails: Map<String, String> = emptyMap()
        private set

    fun pollPlaybackHead(): PlaybackHeadSample? = audioPositionDiagnostics.pollPlaybackHead()

    fun audioDiagnosticDetails(): Map<String, String> = positionDiagnostics + audioOutputDetails + equalizer?.diagnosticDetails().orEmpty()

    val renderersFactory =
        object : DefaultRenderersFactory(context) {
            init {
                setEnableDecoderFallback(true)
            }

            override fun buildAudioSink(
                context: Context,
                enableFloatOutput: Boolean,
                enableAudioOutputPlaybackParams: Boolean,
            ): AudioSink {
                val equalizer = EqualizerAudioProcessor().also { this@SilenceSkippingSupport.equalizer = it }
                val sink =
                    pitchSafeAudioSink(
                        context,
                        enableAudioOutputPlaybackParams,
                        playoutTracker.wrap(
                            musicAudioProcessorChain(
                                *listOfNotNull(splice, splice?.resampler, equalizer).toTypedArray(),
                                *extraProcessors,
                                detector,
                            ),
                        ),
                        outputProvider = {
                            val provider = AudioTrackAudioOutputProvider.Builder(context).build()
                            playoutTracker.wrap(
                                audioPositionDiagnostics.wrap(
                                    if (splice != null) AutomixOutputProvider(provider, splice) else provider,
                                    onOutputSignal = onOutputSignal,
                                    onOutputEvent =
                                        onAudioOutputEvent?.let { callback ->
                                            { event, details ->
                                                audioOutputDetails = details
                                                if (event != "sample") callback(event, details)
                                            }
                                        },
                                ),
                            )
                        },
                    )
                return if (splice != null) AutomixAudioSink(sink, splice) else sink
            }

            override fun buildAudioRenderers(
                context: Context,
                extensionRendererMode: Int,
                mediaCodecSelector: MediaCodecSelector,
                enableDecoderFallback: Boolean,
                audioSink: AudioSink,
                eventHandler: Handler,
                eventListener: AudioRendererEventListener,
                out: ArrayList<Renderer>,
            ) {
                // Keep MediaCodecAudioRenderer available for Opus hardware offload, while preferring in-process libopus for PCM decoding.
                val startIndex = out.size
                val mixSink = audioSink as? AutomixAudioSink
                var streamOffsetUs = 0L
                out.add(
                    object : MediaCodecAudioRenderer(
                        context,
                        LibopusCodecAdapter.Factory(codecAdapterFactory) { streamOffsetUs },
                        mediaCodecSelector,
                        enableDecoderFallback,
                        eventHandler,
                        eventListener,
                        audioSink,
                    ) {
                        override fun onStreamChanged(
                            formats: Array<out Format>,
                            startPositionUs: Long,
                            offsetUs: Long,
                            mediaPeriodId: MediaSource.MediaPeriodId,
                        ) {
                            streamOffsetUs = offsetUs
                            super.onStreamChanged(formats, startPositionUs, offsetUs, mediaPeriodId)
                            mixSink?.onStreamChanged(
                                timeline,
                                mediaPeriodId.periodUid,
                                startPositionUs,
                                offsetUs,
                                formats.firstOrNull()?.sampleMimeType,
                            )
                        }

                        override fun resetCodecStateForFlush() {
                            // At decoder drain the final output PTS can fall short of the last queued input.
                            // Finish that stream before rc02 clears the timestamps, including on AAC reuse.
                            if (mixSink?.awaitingEntry == true && largestQueuedPresentationTimeUs > lastProcessedOutputBufferTimeUs) {
                                super.onProcessedOutputBuffer(largestQueuedPresentationTimeUs)
                            }
                            super.resetCodecStateForFlush()
                        }

                        override fun shouldSkipDecoderInputBuffer(buffer: DecoderInputBuffer): Boolean =
                            mixSink?.skipPreroll(buffer.timeUs) == true || super.shouldSkipDecoderInputBuffer(buffer)
                    },
                )
                out.add(
                    startIndex,
                    OffloadDeferringLibopusAudioRenderer(
                        eventHandler = eventHandler,
                        eventListener = eventListener,
                        audioSink = audioSink,
                        offloadPreferences = { this@SilenceSkippingSupport.audioOffloadPreferences },
                        mixing = { mixing },
                    ),
                )
            }
        }

    fun attach(player: ExoPlayer) {
        player.skipSilenceEnabled = skipSilence
        detector.enabled = skipSilence && Settings.shared.skipSilenceInstant
        val playing = MutableStateFlow(player.isPlaying)
        val listener =
            object : Player.Listener {
                override fun onIsPlayingChanged(isPlaying: Boolean) {
                    detector.resetTracking()
                    playing.value = isPlaying
                }

                override fun onPositionDiscontinuity(
                    oldPosition: Player.PositionInfo,
                    newPosition: Player.PositionInfo,
                    reason: Int,
                ) {
                    detector.resetTracking()
                }

                override fun onTimelineChanged(
                    timeline: Timeline,
                    reason: Int,
                ) {
                    // A newly available duration can allow the pending silence seek.
                    detector.signalSilence()
                }
            }
        player.addListener(listener)
        scope.launch {
            try {
                snapshotFlow { skipSilence to Settings.shared.skipSilenceInstant }
                    .combine(playing) { settings, isPlaying -> Triple(settings.first, settings.second, isPlaying) }
                    .collectLatest { (enabled, instant, isPlaying) ->
                        player.skipSilenceEnabled = enabled
                        detector.enabled = enabled && instant
                        detector.resetTracking()
                        if (enabled && instant && isPlaying) {
                            detector.skipWhenConfirmed(
                                isPlaying = { player.isPlaying },
                                positionMs = { player.currentPosition },
                                durationMs = { player.duration },
                                seekTo = { position ->
                                    PlaybackSeekSource(
                                        "silence_skip",
                                        mapOf("playerId" to Integer.toHexString(System.identityHashCode(player))),
                                    ).record(player.currentPosition, position, player.currentMediaItem?.mediaId)
                                    player.seekTo(position)
                                },
                            )
                        }
                    }
            } finally {
                player.removeListener(listener)
            }
        }
    }

    fun close() = scope.cancel()
}

internal fun pitchSafeAudioSink(
    context: Context,
    hardwarePlaybackParameters: Boolean,
    processors: AudioProcessorChain,
    outputProvider: () -> AudioOutputProvider = { AudioTrackAudioOutputProvider.Builder(context).build() },
): AudioSink {
    val sink =
        DefaultAudioSink
            .Builder(context)
            .setEnableFloatOutput(false)
            .setEnableAudioOutputPlaybackParameters(hardwarePlaybackParameters)
            .setAudioOutputProvider(outputProvider())
            .setAudioProcessorChain(processors)
            .build()
    return object : ForwardingAudioSink(sink) {
        private var softwarePitch = !hardwarePlaybackParameters

        override fun setPlaybackParameters(playbackParameters: PlaybackParameters) {
            if (!softwarePitch && playbackParameters.pitch != 1f) {
                softwarePitch = true
                sink.setAudioOutputProvider(
                    object : ForwardingAudioOutputProvider(outputProvider()) {
                        override fun getOutputConfig(formatConfig: AudioOutputProvider.FormatConfig): AudioOutputProvider.OutputConfig =
                            super.getOutputConfig(formatConfig.buildUpon().setEnablePlaybackParameters(false).build())
                    },
                )
            }
            super.setPlaybackParameters(playbackParameters)
        }
    }
}

internal fun musicAudioProcessorChain(vararg processors: AudioProcessor): AudioProcessorChain {
    val chain =
        DefaultAudioSink.DefaultAudioProcessorChain(
            arrayOf(*processors),
            SilenceSkippingAudioProcessor(
                MUSIC_MINIMUM_SILENCE_DURATION_US,
                SilenceSkippingAudioProcessor.DEFAULT_SILENCE_RETENTION_RATIO,
                SilenceSkippingAudioProcessor.DEFAULT_MAX_SILENCE_TO_KEEP_DURATION_US,
                SilenceSkippingAudioProcessor.DEFAULT_MIN_VOLUME_TO_KEEP_PERCENTAGE,
                (Short.MAX_VALUE * 10.0.pow(MUSIC_SILENCE_THRESHOLD_DB / 20.0)).toInt().toShort(),
            ),
            SonicAudioProcessor(),
        )
    val guarded =
        chain.audioProcessors
            .map { if (it is SonicAudioProcessor) SingleEndOfStreamAudioProcessor(it) else it }
            .toTypedArray()
    return object : AudioProcessorChain by chain {
        override fun getAudioProcessors(): Array<AudioProcessor> = guarded
    }
}

/**
 * Media3 repeats the end-of-stream signal on every pass over a draining pipeline. Below normal pitch, Sonic's rounding
 * can add one more frame for each signal, so the drain never ends and the playback thread stops handling messages.
 */
internal class SingleEndOfStreamAudioProcessor(
    private val processor: AudioProcessor,
) : AudioProcessor by processor {
    private var endQueued = false

    // Kotlin delegation skips Java default methods, so this one has to be forwarded by hand.
    override fun getDurationAfterProcessorApplied(durationUs: Long): Long = processor.getDurationAfterProcessorApplied(durationUs)

    override fun queueEndOfStream() {
        if (endQueued) return
        endQueued = true
        processor.queueEndOfStream()
    }

    override fun flush(streamMetadata: AudioProcessor.StreamMetadata) {
        endQueued = false
        processor.flush(streamMetadata)
    }

    override fun reset() {
        endQueued = false
        processor.reset()
    }
}

internal class SilenceDetectorAudioProcessor : BaseAudioProcessor() {
    @Volatile var enabled = false
        @Synchronized set(value) {
            if (field == value) return
            field = value
            resetTracking()
        }
    private var detector: InstantSilenceDetector? = null
    private val thresholds = Channel<Long>(Channel.CONFLATED)
    private var generation = 0L
    private var pendingInput = AudioProcessor.EMPTY_BUFFER
    private var pendingOutput = AudioProcessor.EMPTY_BUFFER
    private val passthrough = PassthroughView()

    override fun onConfigure(inputAudioFormat: AudioProcessor.AudioFormat): AudioProcessor.AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT) return AudioProcessor.AudioFormat.NOT_SET
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        if (pendingOutput.hasRemaining()) return
        pendingInput.position(pendingInput.limit())
        pendingInput = AudioProcessor.EMPTY_BUFFER
        pendingOutput = AudioProcessor.EMPTY_BUFFER
        if (!inputBuffer.hasRemaining()) return
        if (enabled) {
            synchronized(this) {
                if (enabled) {
                    val detector = checkNotNull(detector)
                    inputBuffer.order(ByteOrder.LITTLE_ENDIAN)
                    var offset = inputBuffer.position()
                    while (offset + inputAudioFormat.bytesPerFrame <= inputBuffer.limit()) {
                        var peak = 0
                        repeat(inputAudioFormat.channelCount) {
                            peak = maxOf(peak, abs(inputBuffer.getShort(offset + it * 2).toInt()))
                        }
                        val wasSilent = detector.isSilent
                        detector.frame(peak)
                        if (wasSilent != detector.isSilent) {
                            generation++
                            if (detector.isSilent) thresholds.trySend(generation)
                        }
                        offset += inputAudioFormat.bytesPerFrame
                    }
                }
            }
        }
        // A separate cursor keeps upstream from reusing the PCM until downstream drains this view.
        pendingInput = inputBuffer
        pendingOutput = passthrough.of(inputBuffer)
    }

    override fun getOutput(): ByteBuffer {
        super.getOutput()
        return pendingOutput
    }

    override fun isEnded(): Boolean = super.isEnded() && !pendingOutput.hasRemaining()

    internal suspend fun skipWhenConfirmed(
        isPlaying: () -> Boolean,
        positionMs: () -> Long,
        durationMs: () -> Long,
        seekTo: (Long) -> Unit,
    ) {
        for (threshold in thresholds) {
            if (!isPlaying() || !isSilent(threshold)) continue
            delay(200)
            if (!isPlaying() || !isSilent(threshold)) continue
            val target = instantSilenceSeekTarget(positionMs(), durationMs()) ?: continue
            resetTracking()
            seekTo(target)
            delay(350)
        }
    }

    @Synchronized private fun isSilent(threshold: Long): Boolean = enabled && generation == threshold && detector?.isSilent == true

    @Synchronized fun signalSilence() {
        if (enabled && detector?.isSilent == true) thresholds.trySend(generation)
    }

    @Synchronized fun resetTracking() {
        generation++
        detector?.reset()
    }

    @Synchronized
    override fun onFlush(streamMetadata: AudioProcessor.StreamMetadata) {
        pendingInput = AudioProcessor.EMPTY_BUFFER
        pendingOutput = AudioProcessor.EMPTY_BUFFER
        detector =
            if (inputAudioFormat.encoding == C.ENCODING_PCM_16BIT) {
                InstantSilenceDetector(inputAudioFormat.sampleRate)
            } else {
                null
            }
        resetTracking()
    }

    @Synchronized
    override fun onReset() {
        pendingInput = AudioProcessor.EMPTY_BUFFER
        pendingOutput = AudioProcessor.EMPTY_BUFFER
        passthrough.reset()
        detector = null
        resetTracking()
    }
}

private class OffloadDeferringLibopusAudioRenderer(
    eventHandler: Handler,
    eventListener: AudioRendererEventListener,
    private val audioSink: AudioSink,
    private val offloadPreferences: () -> AudioOffloadPreferences,
    private val mixing: () -> Boolean,
) : LibopusAudioRenderer(eventHandler, eventListener, audioSink) {
    override fun supportsFormatInternal(format: Format): Int {
        // Both items must select MediaCodecAudioRenderer or Media3 finalizes the outgoing stream.
        if (mixing()) return C.FORMAT_UNSUPPORTED_TYPE
        val preferences = offloadPreferences()
        if (
            preferences.audioOffloadMode != AudioOffloadPreferences.AUDIO_OFFLOAD_MODE_DISABLED &&
            MimeTypes.AUDIO_OPUS.equals(format.sampleMimeType, ignoreCase = true)
        ) {
            val support = audioSink.getFormatOffloadSupport(format)
            if (support.isFormatSupported &&
                (!preferences.isGaplessSupportRequired || support.isGaplessSupported) &&
                (!preferences.isSpeedChangeSupportRequired || support.isSpeedChangeSupported)
            ) {
                return C.FORMAT_UNSUPPORTED_SUBTYPE
            }
        }
        return super.supportsFormatInternal(format)
    }
}
