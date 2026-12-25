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

/** [LOADING] is a requested playback waiting for the audio it needs to be decoded. */
enum class MixPreviewStatus { STOPPED, LOADING, PLAYING }

/**
 * Plays a transition between two songs live, mixing their decoded audio block by block with the current spec through the
 * same DSP as the offline render, so edits are heard at once. It has its own audio output and never touches the player.
 */
interface MixingLivePreview {
    /** The local master volume, separate from both songs' normalization. */
    var volume: Float
    val status: StateFlow<MixPreviewStatus>
    val playhead: StateFlow<MixPreviewPlayhead?>

    /** Whether the current spec plays beat to beat, and not as a plain fade. */
    val matched: StateFlow<Boolean>

    /** Takes both songs and decodes them around the current spec's blend; returns false if that failed. */
    suspend fun load(
        outgoing: MixPreviewSource,
        incoming: MixPreviewSource,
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

    fun stop()

    /** Stops and gives up audio focus. */
    fun close()
}

/** Only where [Automix] is supported. */
internal expect fun mixingLivePreview(onFocusLost: () -> Unit): MixingLivePreview
