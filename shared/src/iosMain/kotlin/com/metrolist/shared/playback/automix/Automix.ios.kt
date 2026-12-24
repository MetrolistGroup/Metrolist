package com.metrolist.shared.playback.automix

import com.metrolist.shared.db.entities.SongAnalysisEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

actual object Automix {
    actual val isSupported = false
    actual val componentsState: StateFlow<AutomixComponentsState> = MutableStateFlow(AutomixComponentsState.NOT_INSTALLED)

    actual val downloadBytes = 0L

    actual fun installComponents() = Unit

    actual fun analyzeSong(
        songId: String,
        path: String,
        isCancelled: () -> Boolean,
    ): SongAnalysisEntity? = null
}
