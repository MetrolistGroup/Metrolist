package com.metrolist.shared.playback.automix

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.Process
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import com.metrolist.shared.youtube.playback.AndroidContextProvider
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOf
import org.metrolist.beatweave.MixCancelledException
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.ArrayDeque
import java.util.concurrent.CancellationException
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

private const val URGENT_MODEL_THREADS = 4

// Empty lets Android schedule the workers. ORT accepts one CPU set per worker, excluding the caller.
private const val URGENT_MODEL_AFFINITY = ""

internal actual fun automixPlatform(): AutomixPlatform? {
    // BeatWeave's minimum.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return null
    val abi = (if (Process.is64Bit()) Build.SUPPORTED_64_BIT_ABIS else Build.SUPPORTED_32_BIT_ABIS).firstOrNull()
    if (abi !in setOf("arm64-v8a", "armeabi-v7a", "x86_64")) return null
    val context = AndroidContextProvider.applicationContext
    return AutomixPlatform(
        storageDirectory = File(context.noBackupFilesDir, "automix"),
        workDirectory = File(context.cacheDir, "automix"),
        runtimeArtifact =
            AutomixArtifact(
                url = "https://repo1.maven.org/maven2/com/microsoft/onnxruntime/onnxruntime-android/1.22.0/onnxruntime-android-1.22.0.aar",
                sha256 = "04a4617a9c797cf49225595e45b5546081cb34c86ac817581141577d3b7dbfe2",
                bytes = 28_515_295,
                maxBytes = 40L * 1024 * 1024,
                format = AutomixArtifactFormat.ZIP,
                fileName = "libonnxruntime.so",
                entryPath = "jni/$abi/libonnxruntime.so",
            ),
        // The APK keeps ONNX Runtime's JNI glue only. Its later System.loadLibrary("onnxruntime")
        // resolves to this already-loaded library by soname.
        // API 37 refuses to load a native library that the app can still write to.
        loadRuntime = {
            check(it.setReadOnly()) { "Could not make ${it.name} read-only" }
            System.load(it.absolutePath)
        },
        pauseReason = watchDeviceStrain(context),
        urgentThreads = minOf(URGENT_MODEL_THREADS, Runtime.getRuntime().availableProcessors()),
        urgentAffinity = URGENT_MODEL_AFFINITY,
        enterBackground = {
            val thread = Process.myTid()
            val priority = Process.getThreadPriority(thread)
            Process.setThreadPriority(Process.THREAD_PRIORITY_LESS_FAVORABLE)
            val restore = { Process.setThreadPriority(thread, priority) }
            restore
        },
    )
}

/** Keep only the current pair running at moderate heat or on battery saver. */
private fun watchDeviceStrain(context: Context): (Boolean) -> Flow<AnalysisWait?> {
    val power = context.getSystemService(PowerManager::class.java) ?: return { flowOf(null) }
    val thermal = MutableStateFlow(0)
    val saving = MutableStateFlow(power.isPowerSaveMode)
    context.registerReceiver(
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) {
                saving.value = power.isPowerSaveMode
            }
        },
        IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
    )
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        thermal.value = power.currentThermalStatus
        power.addThermalStatusListener(Runnable::run) { thermal.value = it }
    }
    return { urgent ->
        combine(thermal, saving) { status, saver ->
            val limit = if (urgent) PowerManager.THERMAL_STATUS_SEVERE else PowerManager.THERMAL_STATUS_MODERATE
            when {
                status >= limit -> AnalysisWait.HEAT
                !urgent && saver -> AnalysisWait.BATTERY
                else -> null
            }
        }
    }
}

private const val PACKETS_PER_BUFFER = 32

internal actual fun decodeAutomixTrack(
    source: File,
    sampleRate: Int?,
    stereoOut: File,
    withAnalysisAudio: Boolean,
    window: AutomixWindow,
    isCancelled: () -> Boolean,
): DecodedAutomixTrack =
    withDecoderFallback { batch ->
        val mono = if (withAnalysisAudio) MonoResampler() else null
        val writer = AutomixPcmWriter(stereoOut)
        val (outputRate, startSeconds) = decode(source, sampleRate, writer, mono, window, true, batch, isCancelled)
        DecodedAutomixTrack(FileStereoPcm(stereoOut, outputRate), mono?.toArray(outputRate, writer.frames), startSeconds)
    }

internal actual fun decodeAutomixMono(
    source: File,
    urgent: Boolean,
    isCancelled: () -> Boolean,
): FloatArray =
    withDecoderFallback { batch ->
        val mono = MonoResampler()
        val (rate, _) = decode(source, null, null, mono, AutomixWindow.WHOLE, urgent, batch, isCancelled)
        mono.toArray(rate)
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

private fun decode(
    source: File,
    sampleRate: Int?,
    writer: AutomixPcmWriter?,
    mono: MonoResampler?,
    window: AutomixWindow,
    urgent: Boolean,
    batch: Boolean,
    isCancelled: () -> Boolean,
): Pair<Int, Double> {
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
        val windowUs = (window.seconds * 1_000_000).toLong()
        val startUs = if (window.fromEnd) (durationUs - windowUs).coerceAtLeast(0L) else (window.startSeconds * 1_000_000).toLong()
        val endUs = if (window.fromEnd) Long.MAX_VALUE else saturatingEndUs(startUs, window.seconds)
        if (startUs > 0) extractor.seekTo(startUs, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
        val mime = format.getString(MediaFormat.KEY_MIME)!!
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
        var inputRate = 0
        var channels = 0
        var outputRate = 0
        var stereoResampler: PcmResampler? = null
        var samples = ShortArray(0)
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
                if (inputRate == 0) {
                    val output = codec.getOutputFormat(index)
                    channels = output.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    inputRate = output.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                    require(inputRate > 0 && channels > 0)
                    outputRate = sampleRate ?: inputRate
                    if (writer != null && inputRate != outputRate) {
                        stereoResampler = PcmResampler(inputRate, 2, outputRate) { writer.writeStereo(it.toFloats()) }
                    }
                }
                // A seek can land before the window, and priming samples can have negative times.
                val frames = info.size / (2 * channels)

                fun frameAt(timeUs: Long) =
                    ((timeUs - info.presentationTimeUs) * inputRate / 1_000_000).coerceIn(0L, frames.toLong()).toInt()
                val first = frameAt(startUs)
                val last = if (endUs == Long.MAX_VALUE) frames else frameAt(endUs)
                if (last < frames) done = true
                if (last > first) {
                    val count = (last - first) * channels
                    if (samples.size != count) samples = ShortArray(count)
                    val pcm = codec.getOutputBuffer(index)!!.order(ByteOrder.LITTLE_ENDIAN)
                    pcm.position(info.offset + first * channels * 2)
                    pcm.asShortBuffer().get(samples)
                    mono?.append(samples, channels, inputRate)
                    if (writer != null) {
                        val stereo =
                            if (channels == 2) {
                                samples
                            } else {
                                ShortArray((last - first) * 2) { samples[(it / 2) * channels + if (channels > 1) it % 2 else 0] }
                            }
                        if (stereoResampler == null) {
                            writer.writeStereo(FloatArray(stereo.size) { stereo[it] / 32768f })
                        } else {
                            stereoResampler.queue(stereo.toByteBuffer())
                        }
                    }
                }
            }
            codec.releaseOutputBuffer(index, false)
            if (done) break
        }
        stereoResampler?.end()
        check(outputRate > 0) { "No decoded audio" }
        return outputRate to startUs / 1_000_000.0
    } finally {
        runCatching { codec?.release() }
        callbacks.quit()
        extractor.release()
        writer?.close()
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
    private val mono = MonoPcmBuffer()
    private var frames = 0L
    private var phase = 0
    private var previous = 0

    fun toArray(
        rate: Int,
        frameCount: Long = frames,
    ): FloatArray = mono.toAnalysisArray(frameCount, rate)

    fun append(
        samples: ShortArray,
        channels: Int,
        inputRate: Int,
    ) {
        frames += samples.size / channels
        val rate = AUTOMIX_ANALYSIS_SAMPLE_RATE
        for (i in samples.indices step channels) {
            val current = if (channels == 1) samples[i].toInt() else (samples[i] + samples[i + 1]) / 2
            while (phase <= 0) {
                val sample = (current * (rate + phase) - previous * phase) / rate
                mono.add(sample / 32768f)
                phase += inputRate
            }
            phase -= rate
            previous = current
        }
    }
}

// ponytail: Sonic interpolates rather than band-limits; fine for beat analysis and same-rate YouTube
// streams, swap in a windowed-sinc resampler if mixed-rate transitions sound dull.
private class PcmResampler(
    inputRate: Int,
    channels: Int,
    outputRate: Int,
    private val sink: (ByteBuffer) -> Unit,
) {
    private val sonic =
        SonicAudioProcessor().apply {
            setOutputSampleRateHz(outputRate)
            configure(AudioProcessor.AudioFormat(inputRate, channels, C.ENCODING_PCM_16BIT))
            flush(AudioProcessor.StreamMetadata.DEFAULT)
        }
    private val passthrough = !sonic.isActive

    fun queue(input: ByteBuffer) {
        if (passthrough) return sink(input)
        sonic.queueInput(input)
        drain()
    }

    fun end() {
        if (passthrough) return
        sonic.queueEndOfStream()
        drain()
    }

    private fun drain() {
        while (true) {
            val output = sonic.output
            if (!output.hasRemaining()) return
            sink(output.order(ByteOrder.LITTLE_ENDIAN))
        }
    }
}

private fun ShortArray.toByteBuffer(): ByteBuffer =
    ByteBuffer.allocate(size * 2).order(ByteOrder.LITTLE_ENDIAN).also { it.asShortBuffer().put(this) }

private fun ByteBuffer.toFloats(): FloatArray {
    val samples = ShortArray(remaining() / 2)
    asShortBuffer().get(samples)
    position(limit())
    return FloatArray(samples.size) { samples[it] / 32768f }
}
