package com.metrolist.shared.playback.ffmpeg

import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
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
        if (System.getProperty("os.name").equals("Linux", ignoreCase = true) && !legacyOutput.value) {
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
        return JavaSoundSink(openAudioLine(format, bufferSize * 2, target))
    }
}

internal fun openAudioLine(
    format: AudioFormat,
    bufferSize: Int,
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
            line as SourceDataLine
        },
        Thread::sleep,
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

fun javaSoundOutputDevices(): List<String> =
    AudioSystem
        .getMixerInfo()
        .filter { AudioSystem.getMixer(it).isLineSupported(Line.Info(SourceDataLine::class.java)) }
        .map { it.name }
        .distinct()

// Falls back to the default route when the chosen device is unplugged or busy.
private fun openAudioLine(
    format: AudioFormat,
    bufferSize: Int,
    device: String?,
): SourceDataLine = device?.let { openDeviceLine(format, bufferSize, it) } ?: openAudioLine(format, bufferSize)

private fun openDeviceLine(
    format: AudioFormat,
    bufferSize: Int,
    device: String,
): SourceDataLine? {
    val mixer = AudioSystem.getMixerInfo().firstOrNull { it.name == device } ?: return null
    var line: SourceDataLine? = null
    return runCatching {
        val info = DataLine.Info(SourceDataLine::class.java, format)
        (AudioSystem.getMixer(mixer).getLine(info) as SourceDataLine).also {
            line = it
            it.open(format, bufferSize)
        }
    }.onFailure { val _ = runCatching { line?.close() } }
        .getOrNull()
}

internal fun openAudioLine(
    format: AudioFormat,
    bufferSize: Int,
    osName: String,
    configuredLine: String?,
    mixers: () -> List<Mixer.Info>,
    getLine: (Mixer.Info?, DataLine.Info) -> SourceDataLine,
    sleep: (Long) -> Unit,
): SourceDataLine {
    val info = DataLine.Info(SourceDataLine::class.java, format)
    var failure: Exception? = null
    for (attempt in 0..3) {
        if (attempt > 0) sleep(100L shl (attempt - 1))
        for (mixer in audioOutputMixers(osName, configuredLine, mixers())) {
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
