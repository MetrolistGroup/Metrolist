package com.metrolist.shared.playback.automix

import com.metrolist.shared.db.entities.SongAnalysisEntity
import com.metrolist.shared.playback.MixingTransitionSpec
import kotlinx.coroutines.flow.StateFlow

/** A song the preview plays: a complete audio file on this device, and its loudness normalization gain. */
class MixPreviewSource(
    val path: String,
    val gain: Float,
)

/** Where a preview is, in each song's own seconds. The outgoing clock runs on after the handoff; null for a song not heard yet. */
data class MixPreviewPlayhead(
    val outgoingSeconds: Double?,
    val incomingSeconds: Double?,
)

/** Values per second in [MixPreviewWaveforms]. */
const val MIXING_PEAKS_PER_SECOND = 400

/**
 * Each song's loudness, [MIXING_PEAKS_PER_SECOND] values of 0–255 per second, shaped so single hits stand out; null until
 * that song is decoded whole.
 */
class MixPreviewWaveforms(
    val outgoing: ByteArray? = null,
    val incoming: ByteArray? = null,
)

/** [LOADING] is a requested playback waiting for the audio it needs to be decoded. */
enum class MixPreviewStatus { STOPPED, LOADING, PLAYING }

/**
 * Plays a transition between two songs live, mixing their decoded audio block by block with the current spec through the
 * same DSP as the offline render, so edits are heard at once. It has its own audio output and never touches the player.
 */
interface MixingLivePreview {
    /** The local master volume, separate from both songs' normalization. */
    var volume: Float
    val ready: StateFlow<Boolean>
    val status: StateFlow<MixPreviewStatus>
    val playhead: StateFlow<MixPreviewPlayhead?>
    val waveforms: StateFlow<MixPreviewWaveforms>

    /** Whether the current spec plays beat to beat, and not as a plain fade. */
    val matched: StateFlow<Boolean>

    /** Decodes both songs, first around the points of [spec]; returns false if decoding failed. Call once. */
    suspend fun load(
        outgoing: MixPreviewSource,
        incoming: MixPreviewSource,
        outgoingAnalysis: SongAnalysisEntity?,
        incomingAnalysis: SongAnalysisEntity?,
        spec: MixingTransitionSpec,
    ): Boolean

    /**
     * Takes over an edited [spec]. A playing blend changes in place, or restarts a bar before the blend when the edit moved
     * its start points or length.
     */
    fun update(spec: MixingTransitionSpec)

    /** Takes over better beats of the same songs, with [spec] placed on them. A playing blend restarts a bar before it. */
    fun retime(
        outgoingAnalysis: SongAnalysisEntity?,
        incomingAnalysis: SongAnalysisEntity?,
        spec: MixingTransitionSpec,
    )

    /** Loops the blend with two bars either side, starting [leadBars] bars before it. */
    fun play(leadBars: Int = 2)

    /** Plays one song alone, from [fromSeconds] on its own clock. */
    fun playSong(
        incoming: Boolean,
        fromSeconds: Double,
    )

    fun stop()

    fun releaseFocus()

    /** Stops, gives up audio focus and deletes the decoded audio. */
    fun close()
}

/** Only where [Automix] is supported. */
internal expect fun mixingLivePreview(onFocusLost: () -> Unit): MixingLivePreview
