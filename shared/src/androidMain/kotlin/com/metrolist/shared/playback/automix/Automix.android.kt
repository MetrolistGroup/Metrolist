package com.metrolist.shared.playback.automix

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.os.Build
import android.os.PowerManager
import android.os.Process
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import androidx.media3.common.audio.SonicAudioProcessor
import com.metrolist.shared.youtube.playback.AndroidContextProvider
import org.metrolist.beatweave.MixCancelledException
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean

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
        enterBackground = {
            val thread = Process.myTid()
            val priority = Process.getThreadPriority(thread)
            Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND)
            val restore = { Process.setThreadPriority(thread, priority) }
            restore
        },
    )
}

/** Follows the thermal status and battery saver through their listeners, so asking costs nothing. */
private fun watchDeviceStrain(context: Context): () -> String? {
    val power = context.getSystemService(PowerManager::class.java) ?: return { null }
    val hot = AtomicBoolean()
    val saving = AtomicBoolean(power.isPowerSaveMode)
    context.registerReceiver(
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) = saving.set(power.isPowerSaveMode)
        },
        IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
    )
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        hot.set(power.currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE)
        power.addThermalStatusListener(Runnable::run) { hot.set(it >= PowerManager.THERMAL_STATUS_MODERATE) }
    }
    return {
        when {
            hot.get() -> "device is hot"
            saving.get() -> "battery saver is on"
            else -> null
        }
    }
}

private const val CODEC_TIMEOUT_US = 10_000L

internal actual fun decodeAutomixTrack(
    source: File,
    sampleRate: Int?,
    stereoOut: File,
    withAnalysisAudio: Boolean,
    window: AutomixWindow,
    isCancelled: () -> Boolean,
): DecodedAutomixTrack {
    val mono = if (withAnalysisAudio) MonoPcmBuffer() else null
    val writer = AutomixPcmWriter(stereoOut)
    val (outputRate, startSeconds) = decode(source, sampleRate, writer, mono, window, urgent = true, isCancelled)
    return DecodedAutomixTrack(FileStereoPcm(stereoOut, outputRate), mono?.toAnalysisArray(writer.frames, outputRate), startSeconds)
}

internal actual fun decodeAutomixMono(
    source: File,
    isCancelled: () -> Boolean,
): FloatArray {
    val mono = MonoPcmBuffer()
    val writer = AutomixPcmWriter(null)
    val (outputRate, _) = decode(source, null, writer, mono, AutomixWindow.WHOLE, urgent = false, isCancelled)
    return mono.toAnalysisArray(writer.frames, outputRate)
}

/** Decodes [window] into [writer] and [mono], closing [writer]. Returns the stereo rate and where the window starts. */
private fun decode(
    source: File,
    sampleRate: Int?,
    writer: AutomixPcmWriter,
    mono: MonoPcmBuffer?,
    window: AutomixWindow,
    urgent: Boolean,
    isCancelled: () -> Boolean,
): Pair<Int, Double> {
    val extractor = MediaExtractor()
    var codec: MediaCodec? = null
    var stereoResampler: PcmResampler? = null
    var monoResampler: PcmResampler? = null
    var outputRate = 0
    var windowStartSeconds = 0.0
    try {
        extractor.setDataSource(source.absolutePath)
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
        windowStartSeconds = startUs / 1_000_000.0
        codec = startDecoder(format, urgent) { extractor.getTrackFormat(track) }
        var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        var inputRate = 0
        var inputDone = false
        var windowDone = false
        var outputDone = false
        val info = MediaCodec.BufferInfo()
        while (!outputDone) {
            if (isCancelled()) throw MixCancelledException()
            // Keeping the codec's queue full is what makes it fast: one packet in flight waits a round trip each time.
            var queued = false
            while (!inputDone) {
                val index = codec.dequeueInputBuffer(0L)
                if (index < 0) break
                val size = extractor.readSampleData(codec.getInputBuffer(index)!!, 0)
                if (size < 0) {
                    codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                    inputDone = true
                } else {
                    codec.queueInputBuffer(index, 0, size, extractor.sampleTime, 0)
                    extractor.advance()
                }
                queued = true
            }
            // Only waits when no input buffer was free either.
            var index = codec.dequeueOutputBuffer(info, if (queued) 0L else CODEC_TIMEOUT_US)
            while (!outputDone && index != MediaCodec.INFO_TRY_AGAIN_LATER) {
                if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    channels = codec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                    inputRate = codec.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                } else if (index >= 0) {
                    if (info.size > 0) {
                        if (inputRate == 0) inputRate = codec.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                        if (outputRate == 0) {
                            outputRate = sampleRate ?: inputRate
                            if (inputRate != outputRate) {
                                stereoResampler = PcmResampler(inputRate, 2, outputRate) { writer.writeStereo(it.toFloats()) }
                            }
                            if (mono != null) {
                                monoResampler =
                                    PcmResampler(inputRate, 1, AUTOMIX_ANALYSIS_SAMPLE_RATE) { mono.add(it.toFloats()) }
                            }
                        }
                        val pcm =
                            codec
                                .getOutputBuffer(index)!!
                                .apply {
                                    position(info.offset)
                                    limit(info.offset + info.size)
                                }.order(ByteOrder.LITTLE_ENDIAN)
                                .asShortBuffer()
                        val allFrames = pcm.remaining() / channels
                        // Seeking lands on an earlier sync point; trim to the exact window.
                        val first =
                            ((startUs - info.presentationTimeUs) * inputRate / 1_000_000).coerceIn(0L, allFrames.toLong()).toInt()
                        val last =
                            if (endUs == Long.MAX_VALUE) {
                                allFrames
                            } else {
                                ((endUs - info.presentationTimeUs) * inputRate / 1_000_000).coerceIn(0L, allFrames.toLong()).toInt()
                            }
                        // A buffer wholly before the window is skipped: priming samples have negative times, and a seek can
                        // land early.
                        if (last < allFrames) windowDone = true
                        val frames = (last - first).coerceAtLeast(0)
                        // The decoder's samples are copied in bulk: reading them one at a time through the buffer is very slow.
                        val samples = ShortArray(frames * channels)
                        pcm.position(first * channels)
                        pcm.get(samples)
                        val stereo =
                            if (channels == 2) {
                                samples
                            } else {
                                ShortArray(frames * 2) { samples[(it / 2) * channels + if (channels > 1) it % 2 else 0] }
                            }
                        if (stereoResampler == null) {
                            writer.writeStereo(FloatArray(stereo.size) { stereo[it] / 32768f })
                        } else {
                            stereoResampler.queue(stereo.toByteBuffer())
                        }
                        monoResampler?.let { resampler ->
                            val downmix = ShortArray(frames) { ((stereo[2 * it] + stereo[2 * it + 1]) / 2).toShort() }
                            resampler.queue(downmix.toByteBuffer())
                        }
                    }
                    codec.releaseOutputBuffer(index, false)
                    outputDone = windowDone || info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0
                }
                if (!outputDone) index = codec.dequeueOutputBuffer(info, 0L)
            }
        }
        stereoResampler?.end()
        monoResampler?.end()
    } finally {
        writer.close()
        runCatching { codec?.stop() }
        runCatching { codec?.release() }
        extractor.release()
    }
    check(outputRate > 0) { "No decoded audio" }
    return outputRate to windowStartSeconds
}

/**
 * An [urgent] decoder is asked to run as fast as the device can, any other at background priority. Starts a plain
 * decoder where that is refused.
 */
private fun startDecoder(
    format: MediaFormat,
    urgent: Boolean,
    plainFormat: () -> MediaFormat,
): MediaCodec {
    fun start(configuration: MediaFormat): MediaCodec {
        val codec = MediaCodec.createDecoderByType(configuration.getString(MediaFormat.KEY_MIME)!!)
        try {
            codec.configure(configuration, null, null, 0)
            codec.start()
        } catch (error: Exception) {
            codec.release()
            throw error
        }
        return codec
    }
    format.setInteger(MediaFormat.KEY_PRIORITY, if (urgent) 0 else 1)
    if (urgent) format.setInteger(MediaFormat.KEY_OPERATING_RATE, Short.MAX_VALUE.toInt())
    return try {
        start(format)
    } catch (_: Exception) {
        start(plainFormat())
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
