package com.metrolist.shared.playback.ffmpeg

import com.metrolist.shared.playback.AudioOutputDevice
import com.metrolist.shared.utils.OsUtil
import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import com.sun.jna.NativeLibrary
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.ServiceConfigurationError
import java.util.ServiceLoader
import java.util.concurrent.atomic.AtomicBoolean
import javax.sound.sampled.AudioFormat
import javax.sound.sampled.AudioSystem
import javax.sound.sampled.DataLine
import javax.sound.sampled.Line
import javax.sound.sampled.LineUnavailableException
import javax.sound.sampled.Mixer
import javax.sound.sampled.SourceDataLine
import javax.sound.sampled.spi.MixerProvider

internal interface AudioSink {
    val isOpen: Boolean
    val isActive: Boolean
    val isRunning: Boolean
    val bufferSize: Int
    val longFramePosition: Long

    fun available(): Int

    fun write(
        data: ByteArray,
        offset: Int,
        length: Int,
    ): Int

    fun start()

    fun stop()

    fun flush()

    fun close()
}

internal class JavaSoundSink(
    private val line: SourceDataLine,
) : AudioSink {
    override val isOpen get() = line.isOpen
    override val isActive get() = line.isActive
    override val isRunning get() = line.isRunning
    override val bufferSize get() = line.bufferSize
    override val longFramePosition get() = line.longFramePosition

    override fun available() = line.available()

    override fun write(
        data: ByteArray,
        offset: Int,
        length: Int,
    ) = line.write(data, offset, length)

    override fun start() = line.start()

    override fun stop() = line.stop()

    override fun flush() = line.flush()

    override fun close() = line.close()
}

object LinuxAudioOutput {
    private val legacyOutput = MutableStateFlow(false)
    private val noticeShown = AtomicBoolean(false)
    val usingLegacyOutput = legacyOutput.asStateFlow()

    fun claimFallbackNotice(): Boolean = legacyOutput.value && noticeShown.compareAndSet(false, true)

    internal fun fallBack(error: Throwable) {
        if (legacyOutput.compareAndSet(false, true)) {
            PlaybackEventLog.warn(PlaybackEventKind.PLAYER, "PipeWire output unavailable; using Java Sound.", error = error)
        }
    }

    internal fun open(
        format: AudioFormat,
        bufferSize: Int,
        target: String?,
    ): AudioSink {
        if (isLinux && !legacyOutput.value) {
            try {
                return PipeWireAudioSink(format, bufferSize, target)
            } catch (error: LinkageError) {
                fallBack(error)
            } catch (error: Exception) {
                if (error is InterruptedException) throw error
                fallBack(error)
            }
        }
        // PipeWire queues its ring plus native PCM; a Java Sound line only has its own buffer, and DirectSound replays stale audio when it runs dry.
        val lineBufferSize = bufferSize * 2
        val line =
            if (isLinux && target != null) {
                try {
                    AlsaPluginTarget.open(target) { openAudioLine(format, lineBufferSize) }
                } catch (_: LineUnavailableException) {
                    // PulseAudio refuses a stream for a missing sink. PipeWire plays it on the default sink.
                    openAudioLine(format, lineBufferSize)
                }
            } else {
                openAudioLine(format, lineBufferSize, target)
            }
        return JavaSoundSink(line)
    }
}

internal fun openAudioLine(
    format: AudioFormat,
    bufferSize: Int,
    target: String? = null,
): SourceDataLine {
    val configuredLine = System.getProperty(SourceDataLine::class.java.name)
    return openAudioLine(
        format,
        bufferSize,
        System.getProperty("os.name"),
        configuredLine,
        { playbackMixerProviders().flatMap { it.playbackMixerInfo() } },
        { mixer, info ->
            val line =
                when {
                    mixer != null -> {
                        playbackMixerProviders()
                            .firstOrNull { mixer in it.playbackMixerInfo() }
                            ?.playbackMixer(mixer)
                            ?.getLine(info)
                            ?: throw IllegalArgumentException("Audio output is unavailable: ${mixer.name}")
                    }

                    configuredLine.isNullOrBlank() -> {
                        defaultPlaybackLine(info)
                    }

                    else -> {
                        AudioSystem.getLine(info)
                    }
                }
            (line as SourceDataLine).apply {
                // Line events arrive on Java Sound's own thread, which silences the part of the DirectSound ring that has played.
                if (OsUtil.isWindows) addLineListener { WindowsAudioScheduling.prioritizeCurrentThread() }
            }
        },
        Thread::sleep,
        { target?.let { id -> javaSoundOutputs().firstOrNull { (device, _) -> device.id == id }?.second } },
    )
}

private const val PORT_MIXER_PROVIDER = "com.sun.media.sound.PortMixerProvider"

/**
 * Java Sound's mixer providers without the volume controls, which AudioSystem searches first. GraalVM cannot decode a
 * device name with a character outside the Basic Multilingual Plane, such as an emoji. Java Sound then lists null for that
 * device and throws a NullPointerException for every lookup that reaches it.
 */
private fun playbackMixerProviders(): List<MixerProvider> =
    ServiceLoader
        .load(MixerProvider::class.java)
        .stream()
        .toList()
        .filter { it.type().name != PORT_MIXER_PROVIDER }
        .mapNotNull { provider ->
            try {
                provider.get()
            } catch (_: ServiceConfigurationError) {
                null
            }
        }

private fun MixerProvider.playbackMixerInfo(): List<Mixer.Info> = mixerInfo.asList<Mixer.Info?>().filterNotNull()

private fun MixerProvider.playbackMixer(info: Mixer.Info): Mixer? =
    try {
        getMixer(info)
    } catch (_: NullPointerException) {
        null
    }

/**
 * Searches in the order of AudioSystem.getLine: mixers that can play several lines at once, then every mixer that fits.
 * A mixer that has no free line does not end the search.
 */
private fun defaultPlaybackLine(info: DataLine.Info): Line {
    // Lazy, because creating a mixer can open its device.
    val mixers =
        playbackMixerProviders()
            .asSequence()
            .flatMap { provider -> provider.playbackMixerInfo().asSequence().mapNotNull(provider::playbackMixer) }
            .filter { it.isLineSupported(info) }
    val shared = mixers.filter { it.getMaxLines(info) == AudioSystem.NOT_SPECIFIED || it.getMaxLines(info) > 1 }
    var unavailable: LineUnavailableException? = null
    for (mixer in shared + mixers) {
        try {
            return mixer.getLine(info)
        } catch (error: LineUnavailableException) {
            unavailable = error
        } catch (_: IllegalArgumentException) {
            // The mixer no longer supports this line, such as after its device was removed.
        }
    }
    throw unavailable ?: IllegalArgumentException("No audio output supports $info")
}

/**
 * The Java Sound mixers that play audio. Java Sound exposes no device ID, so the name identifies the device.
 * The first mixer on Windows and macOS is the system default, which plays through whatever device is the default at the time.
 */
internal fun javaSoundOutputs(): List<Pair<AudioOutputDevice, Mixer.Info>> =
    playbackMixerProviders()
        .flatMap { provider ->
            provider
                .playbackMixerInfo()
                .drop(1)
                .filter { info ->
                    // A device can disappear between listing it and asking for its mixer.
                    try {
                        provider.playbackMixer(info)?.isLineSupported(Line.Info(SourceDataLine::class.java)) == true
                    } catch (_: IllegalArgumentException) {
                        false
                    }
                }
        }.withUniqueNames { it.name }
        .map { (name, info) -> AudioOutputDevice(name, name) to info }

/**
 * PipeWire's and PulseAudio's ALSA plugins take the target of a new stream from the environment. Java Sound has no way
 * to pass one.
 */
private object AlsaPluginTarget {
    private val variables = listOf("PIPEWIRE_NODE", "PULSE_SINK")

    @Synchronized
    fun <T> open(
        target: String,
        openLine: () -> T,
    ): T {
        val libc = NativeLibrary.getInstance("c")
        try {
            for (name in variables) {
                val _ = libc.getFunction("setenv").invokeInt(arrayOf<Any>(name, target, 1))
            }
            return openLine()
        } finally {
            for (name in variables) {
                val previous = System.getenv(name)
                val _ =
                    if (previous == null) {
                        libc.getFunction("unsetenv").invokeInt(arrayOf<Any>(name))
                    } else {
                        libc.getFunction("setenv").invokeInt(arrayOf<Any>(name, previous, 1))
                    }
            }
        }
    }
}

internal fun openAudioLine(
    format: AudioFormat,
    bufferSize: Int,
    osName: String,
    configuredLine: String?,
    mixers: () -> List<Mixer.Info>,
    getLine: (Mixer.Info?, DataLine.Info) -> SourceDataLine,
    sleep: (Long) -> Unit,
    chosenMixer: () -> Mixer.Info? = { null },
): SourceDataLine {
    val info = DataLine.Info(SourceDataLine::class.java, format)
    var failure: Exception? = null
    for (attempt in 0..3) {
        if (attempt > 0) sleep(100L shl (attempt - 1))
        for (mixer in listOfNotNull(chosenMixer()) + audioOutputMixers(osName, configuredLine, mixers())) {
            var line: SourceDataLine? = null
            var opened = false
            try {
                line = getLine(mixer, info)
                line.open(format, bufferSize)
                opened = true
                return line
            } catch (error: Exception) {
                if (error !is LineUnavailableException && error !is IllegalArgumentException) throw error
                failure = error
            } finally {
                if (!opened) {
                    val _ = runCatching { line?.close() }
                }
            }
        }
    }
    throw LineUnavailableException().apply { failure?.let(::initCause) }
}

internal fun audioOutputMixers(
    osName: String,
    configuredLine: String?,
    mixers: List<Mixer.Info>,
): List<Mixer.Info?> {
    if (!configuredLine.isNullOrBlank()) return listOf(null)
    if (!osName.equals("Linux", ignoreCase = true)) return listOf(null) + mixers
    // Do not bypass an available system route with Java Sound's default, which can select hardware or loopback devices.
    val systemMixers =
        mixers.filter { it.name.endsWith(" [default]") } +
            mixers.filter { it.name.endsWith(" [pipewire]") || it.name.endsWith(" [pulse]") }
    return systemMixers.ifEmpty { listOf(null) }
}

fun Throwable.isAudioOutputUnavailable(): Boolean =
    generateSequence(this) { it.cause?.takeUnless { cause -> cause === it } }.any { it is LineUnavailableException }
