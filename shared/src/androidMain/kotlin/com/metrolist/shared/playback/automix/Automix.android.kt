package com.metrolist.shared.playback.automix

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.BatteryManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.Process
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import androidx.media3.decoder.opus.OpusPcmDecoder
import com.metrolist.shared.youtube.playback.AndroidContextProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import org.metrolist.beatweave.MixCancelledException
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.ShortBuffer
import java.util.ArrayDeque
import java.util.concurrent.CancellationException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.roundToLong

internal actual fun automixPlatform(): AutomixPlatform? {
    // BeatWeave's minimum.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
    val context = AndroidContextProvider.applicationContext
    return AutomixPlatform(
        pauseReason = watchHeat(context),
        analyzeAhead = watchCharging(context),
        enterBackground = {
            val thread = Process.myTid()
            val priority = Process.getThreadPriority(thread)
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            val restore = { Process.setThreadPriority(thread, priority) }
            restore
        },
    )
}

/** Keep only the current pair running at moderate heat. */
private fun watchHeat(context: Context): (Boolean) -> Flow<AnalysisWait?> {
    val power = context.getSystemService(PowerManager::class.java)
    if (power == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) return { flowOf(null) }
    val thermal = MutableStateFlow(power.currentThermalStatus)
    power.addThermalStatusListener(Runnable::run) { thermal.value = it }
    return { urgent ->
        val limit = if (urgent) PowerManager.THERMAL_STATUS_SEVERE else PowerManager.THERMAL_STATUS_MODERATE
        thermal.map { if (it >= limit) AnalysisWait.HEAT else null }
    }
}

/** On battery, only the songs about to play are analyzed. The rest of the playlist waits for a charger. */
private fun watchCharging(context: Context): Flow<Boolean> {
    val charging = MutableStateFlow(false)
    val receiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) {
                charging.value = intent.action == Intent.ACTION_POWER_CONNECTED
            }
        }
    context.registerReceiver(
        receiver,
        IntentFilter().apply {
            addAction(Intent.ACTION_POWER_CONNECTED)
            addAction(Intent.ACTION_POWER_DISCONNECTED)
        },
    )
    // Sticky, so a null receiver returns the current state without registering anything.
    val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    charging.value = (battery?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
    return charging
}

private const val PACKETS_PER_BUFFER = 32

internal actual fun decodeAutomixTrack(
    source: File,
    sampleRate: Int?,
    window: AutomixWindow,
    isCancelled: () -> Boolean,
): SongPcm = withDecoderFallback { batch -> checkNotNull(decode(source, sampleRate, null, window, true, batch, isCancelled)) }

internal actual fun decodeAutomixMono(
    source: File,
    urgent: Boolean,
    isCancelled: () -> Boolean,
): MonoPcm =
    withDecoderFallback { batch ->
        val mono = MonoResampler()
        decode(source, null, mono, AutomixWindow(0.0, Double.MAX_VALUE), urgent, batch, isCancelled)
        mono.finish()
    }

// Some vendor codecs reject large buffers at configure time or on the first batch. Restart with fresh PCM sinks.
private inline fun <T> withDecoderFallback(decode: (Boolean) -> T): T {
    if (Build.VERSION.SDK_INT >= 35) {
        try {
            return decode(true)
        } catch (error: Exception) {
            if (error is MixCancelledException || error is CancellationException) throw error
            if (error !is IllegalStateException && error !is IllegalArgumentException &&
                error !is UnsupportedOperationException
            ) {
                throw error
            }
        }
    }
    return decode(false)
}

/** Feeds [mono], or returns the stereo PCM when that is null. */
private fun decode(
    source: File,
    sampleRate: Int?,
    mono: MonoResampler?,
    window: AutomixWindow,
    urgent: Boolean,
    batch: Boolean,
    isCancelled: () -> Boolean,
): SongPcm? {
    val extractor = MediaExtractor()
    val callbacks = HandlerThread("AutomixDecoder")
    var codec: MediaCodec? = null
    try {
        source.inputStream().use { extractor.setDataSource(it.fd) }
        val track =
            (0 until extractor.trackCount).first {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true
            }
        extractor.selectTrack(track)
        val format = extractor.getTrackFormat(track)
        val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else 0L
        check(!window.fromEnd || durationUs > 0) { "Unknown duration" }
        val start = window.startSeconds ?: (durationUs / 1_000_000.0 - window.seconds).coerceAtLeast(0.0)
        val startUs = (start * 1_000_000).toLong()
        val endUs = if (window.fromEnd || mono != null) Long.MAX_VALUE else startUs + (window.seconds * 1_000_000).toLong()
        // The seek can land a packet late, and the first packets only prime the decoder. The sink drops what is early.
        if (startUs > SEEK_PRE_ROLL_US) extractor.seekTo(startUs - SEEK_PRE_ROLL_US, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val mime = format.getString(MediaFormat.KEY_MIME)!!
        val available = if (durationUs > 0) (durationUs / 1_000_000.0 - start).coerceAtLeast(0.0) else Double.MAX_VALUE
        val pcm = PcmSink(sampleRate, mono, start, minOf(window.seconds, available), startUs, endUs)
        val header =
            (0..2).mapNotNull { format.getByteBuffer("csd-$it") }.map { data ->
                ByteArray(data.remaining()).also { data.duplicate().get(it) }
            }
        if (mime == MediaFormat.MIMETYPE_AUDIO_OPUS && OpusPcmDecoder.supports(header)) {
            OpusPcmDecoder(header, mono != null).use { decodeOpus(extractor, format, it, pcm, isCancelled) }
            return pcm.finish()
        }
        codec = MediaCodec.createDecoderByType(mime)
        format.setInteger(MediaFormat.KEY_PRIORITY, if (urgent) 0 else 1)
        if (batch && Build.VERSION.SDK_INT >= 35) {
            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, maxOf(16 * 1024, format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 0)))
            if (codec.codecInfo.getCapabilitiesForType(mime).isFeatureSupported(MediaCodecInfo.CodecCapabilities.FEATURE_MultipleFrames)) {
                format.setInteger(MediaFormat.KEY_BUFFER_BATCH_MAX_OUTPUT_SIZE, 128 * 1024)
                format.setInteger(MediaFormat.KEY_BUFFER_BATCH_THRESHOLD_OUTPUT_SIZE, 64 * 1024)
            }
        }

        // Multiple access units require asynchronous mode. Callbacks only signal availability. Keep the
        // extractor, PCM and cancellation on this worker so no callback can race teardown.
        val events = DecoderEvents()
        callbacks.start()
        codec.setCallback(events, Handler(callbacks.looper))
        codec.configure(format, null, null, 0)
        codec.start()
        var inputDone = false
        var channels = 0
        var rate = 0
        var idle = 0
        while (true) {
            if (isCancelled()) throw MixCancelledException()
            val event = events.ready.poll(100, TimeUnit.MILLISECONDS)
            if (event == null) {
                check(++idle < 50) { "Decoder stalled" }
                continue
            }
            idle = 0
            val (index, info) = event.getOrThrow()
            if (info == null) {
                if (!inputDone) inputDone = feed(codec, index, extractor, batch)
                continue
            }
            var done = info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
            if (info.size > 0) {
                if (rate == 0) {
                    val output = codec.getOutputFormat(index)
                    channels = output.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    rate = output.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                }
                val output = codec.getOutputBuffer(index)!!.order(ByteOrder.LITTLE_ENDIAN)
                output.position(info.offset)
                output.limit(info.offset + info.size)
                if (pcm.write(output.asShortBuffer(), channels, rate, info.presentationTimeUs)) done = true
            }
            codec.releaseOutputBuffer(index, false)
            if (done) break
        }
        return pcm.finish()
    } finally {
        runCatching { codec?.release() }
        callbacks.quit()
        extractor.release()
    }
}

// Opus needs 80 ms to converge after a seek.
private const val SEEK_PRE_ROLL_US = 150_000L

/** Decodes on this thread. The platform codec would switch processes several times for every 20 ms packet. */
private fun decodeOpus(
    extractor: MediaExtractor,
    format: MediaFormat,
    decoder: OpusPcmDecoder,
    pcm: PcmSink,
    isCancelled: () -> Boolean,
) {
    val longest = if (format.containsKey(MediaFormat.KEY_MAX_INPUT_SIZE)) format.getInteger(MediaFormat.KEY_MAX_INPUT_SIZE) else 0
    val input = ByteBuffer.allocateDirect(maxOf(16 * 1024, longest))
    val output =
        ByteBuffer.allocateDirect(OpusPcmDecoder.MAX_PACKET_FRAMES * decoder.channelCount * 2).order(ByteOrder.nativeOrder())
    val frameSize = decoder.channelCount * 2
    var position = -1L
    while (true) {
        if (isCancelled()) throw MixCancelledException()
        val size = extractor.readSampleData(input, 0)
        if (size < 0) return
        val time = extractor.sampleTime
        extractor.advance()
        if (size == 0) continue
        decoder.decode(input, size, output)
        val frames = output.limit() / frameSize
        if (position < 0) {
            if (frames == 0) continue
            // WebM rounds times to 1 ms and includes the pre-skip, while Ogg leaves it out. Streams keep one packet
            // length, so the nearest packet boundary is the exact position in both.
            position = (time * OpusPcmDecoder.SAMPLE_RATE / 1_000_000.0 / frames).roundToLong() * frames
        }
        val first = position - decoder.preSkipFrames + output.position() / frameSize
        position += frames
        val firstUs = first * 1_000_000 / OpusPcmDecoder.SAMPLE_RATE
        if (pcm.write(output.asShortBuffer(), decoder.channelCount, OpusPcmDecoder.SAMPLE_RATE, firstUs)) return
    }
}

/** Cuts decoded PCM16 to the window and passes it to the analysis or the render. */
private class PcmSink(
    private val sampleRate: Int?,
    private val mono: MonoResampler?,
    private val startSeconds: Double,
    private val seconds: Double,
    private val startUs: Long,
    private val endUs: Long,
) {
    private var stereo: SongPcm? = null
    private var resampler: PcmResampler? = null
    private var samples = ShortArray(0)

    /** Returns true once the window's end has been reached. */
    fun write(
        pcm: ShortBuffer,
        channels: Int,
        rate: Int,
        timeUs: Long,
    ): Boolean {
        require(rate > 0 && channels > 0)
        // A seek can land before the window, and priming samples can have negative times.
        val frames = pcm.remaining() / channels

        fun frameAt(positionUs: Long) = ((positionUs - timeUs) * rate / 1_000_000).coerceIn(0L, frames.toLong()).toInt()
        val first = frameAt(startUs)
        val last = if (endUs == Long.MAX_VALUE) frames else frameAt(endUs)
        if (last > first) {
            val count = (last - first) * channels
            if (samples.size != count) samples = ShortArray(count)
            pcm.position(pcm.position() + first * channels)
            pcm.get(samples)
            if (mono != null) mono.append(samples, channels, rate) else store(samples, channels, rate)
        }
        return last < frames
    }

    private fun store(
        samples: ShortArray,
        channels: Int,
        rate: Int,
    ) {
        val target =
            stereo ?: SongPcm(sampleRate ?: rate, startSeconds, seconds).also {
                stereo = it
                if (rate != it.sampleRate) resampler = PcmResampler(rate, it.sampleRate, it::add)
            }
        val block =
            if (channels == 2) {
                samples
            } else {
                ShortArray(samples.size / channels * 2) { samples[(it / 2) * channels + if (channels > 1) it % 2 else 0] }
            }
        resampler?.queue(block) ?: target.add(block)
    }

    fun finish(): SongPcm? {
        resampler?.end()
        check(mono != null || stereo != null) { "No decoded audio" }
        return stereo
    }
}

private class DecoderEvents : MediaCodec.Callback() {
    val ready = LinkedBlockingQueue<Result<Pair<Int, MediaCodec.BufferInfo?>>>()

    override fun onInputBufferAvailable(
        codec: MediaCodec,
        index: Int,
    ) {
        ready.add(Result.success(index to null))
    }

    override fun onOutputBufferAvailable(
        codec: MediaCodec,
        index: Int,
        info: MediaCodec.BufferInfo,
    ) {
        ready.add(Result.success(index to info))
    }

    override fun onOutputBuffersAvailable(
        codec: MediaCodec,
        index: Int,
        infos: ArrayDeque<MediaCodec.BufferInfo>,
    ) {
        // Access units share one contiguous PCM buffer, which must be released exactly once.
        val first = infos.first
        val info =
            MediaCodec.BufferInfo().apply {
                set(first.offset, infos.sumOf { it.size }, first.presentationTimeUs, infos.last.flags)
            }
        onOutputBufferAvailable(codec, index, info)
    }

    override fun onError(
        codec: MediaCodec,
        error: MediaCodec.CodecException,
    ) {
        ready.add(Result.failure(error))
    }

    override fun onOutputFormatChanged(
        codec: MediaCodec,
        format: MediaFormat,
    ) = Unit
}

/** Returns true once the end marker has been queued. */
private fun feed(
    codec: MediaCodec,
    index: Int,
    extractor: MediaExtractor,
    batch: Boolean,
): Boolean {
    val buffer = codec.getInputBuffer(index)!!
    val size = extractor.readSampleData(buffer, 0)
    if (size < 0) {
        codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
        return true
    }
    val time = extractor.sampleTime
    extractor.advance()
    if (batch && Build.VERSION.SDK_INT >= 35) {
        val infos = ArrayDeque<MediaCodec.BufferInfo>()
        infos.add(MediaCodec.BufferInfo().apply { set(0, size, time, 0) })
        var offset = size
        while (infos.size < PACKETS_PER_BUFFER && extractor.sampleSize in 1L..(buffer.capacity() - offset).toLong()) {
            buffer.clear()
            val bytes = extractor.readSampleData(buffer, offset)
            check(bytes > 0)
            infos.add(MediaCodec.BufferInfo().apply { set(offset, bytes, extractor.sampleTime, 0) })
            offset += bytes
            extractor.advance()
        }
        codec.queueInputBuffers(index, infos)
    } else {
        codec.queueInputBuffer(index, 0, size, time, 0)
    }
    return false
}

// Fuse downmix and Sonic's linear interpolation. The integer phase carries across packet boundaries.
private class MonoResampler {
    private val mono = MonoPcm()
    private var frames = 0L
    private var rate = 0
    private var phase = 0
    private var previous = 0

    fun finish(): MonoPcm = mono.also { it.alignTo(frames, rate) }

    fun append(
        samples: ShortArray,
        channels: Int,
        inputRate: Int,
    ) {
        frames += samples.size / channels
        rate = inputRate
        val step = AUTOMIX_ANALYSIS_SAMPLE_RATE
        for (i in samples.indices step channels) {
            val current = if (channels == 1) samples[i].toInt() else (samples[i] + samples[i + 1]) / 2
            while (phase <= 0) {
                val sample = (current * (step + phase) - previous * phase) / step
                mono.add(sample.toShort())
                phase += inputRate
            }
            phase -= step
            previous = current
        }
    }
}

// Sonic interpolates rather than band-limits; fine for beat analysis and same-rate YouTube
// streams, swap in a windowed-sinc resampler if mixed-rate transitions sound dull.
internal class PcmResampler(
    inputRate: Int,
    outputRate: Int,
    private val sink: (ShortArray) -> Unit,
) {
    private val sonic =
        SonicAudioProcessor().apply {
            setOutputSampleRateHz(outputRate)
            configure(AudioProcessor.AudioFormat(inputRate, 2, C.ENCODING_PCM_16BIT))
            flush(AudioProcessor.StreamMetadata.DEFAULT)
        }

    fun queue(samples: ShortArray) {
        val input = ByteBuffer.allocateDirect(samples.size * 2).order(ByteOrder.nativeOrder())
        input.asShortBuffer().put(samples)
        sonic.queueInput(input)
        drain()
    }

    fun end() {
        sonic.queueEndOfStream()
        drain()
    }

    private fun drain() {
        while (true) {
            val output = sonic.output
            if (!output.hasRemaining()) return
            val samples = ShortArray(output.remaining() / 2)
            output.asShortBuffer().get(samples)
            output.position(output.limit())
            sink(samples)
        }
    }
}
