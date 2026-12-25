package com.metrolist.shared.playback.automix

import com.metrolist.shared.db.entities.SongAnalysisEntity
import com.metrolist.shared.playback.MixingTransitionSpec
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

actual class MixingLivePreview actual constructor(
    onFocusLost: () -> Unit,
) {
    actual var volume: Float = 0f
    actual val ready: StateFlow<Boolean> = MutableStateFlow(false)
    actual val status: StateFlow<MixPreviewStatus> = MutableStateFlow(MixPreviewStatus.STOPPED)
    actual val playhead: StateFlow<MixPreviewPlayhead?> = MutableStateFlow(null)
    actual val waveforms: StateFlow<MixPreviewWaveforms> = MutableStateFlow(MixPreviewWaveforms())
    actual val matched: StateFlow<Boolean> = MutableStateFlow(true)

    actual suspend fun load(
        outgoing: MixPreviewSource,
        incoming: MixPreviewSource,
        outgoingAnalysis: SongAnalysisEntity?,
        incomingAnalysis: SongAnalysisEntity?,
        spec: MixingTransitionSpec,
    ): Boolean = false

    actual fun update(spec: MixingTransitionSpec) = Unit

    actual fun retime(
        outgoingAnalysis: SongAnalysisEntity?,
        incomingAnalysis: SongAnalysisEntity?,
        spec: MixingTransitionSpec,
    ) = Unit

    actual fun play(leadBars: Int) = Unit

    actual fun playSong(
        incoming: Boolean,
        fromSeconds: Double,
    ) = Unit

    actual fun stop() = Unit

    actual fun releaseFocus() = Unit

    actual fun close() = Unit
}
