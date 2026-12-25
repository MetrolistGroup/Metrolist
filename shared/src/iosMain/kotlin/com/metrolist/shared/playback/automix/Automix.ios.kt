package com.metrolist.shared.playback.automix

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

actual object Automix {
    actual val isSupported = false
    actual val componentsState: StateFlow<AutomixComponentsState> = MutableStateFlow(AutomixComponentsState.NOT_INSTALLED)

    actual val downloadBytes = 0L

    actual fun installComponents(allowCellular: Boolean) = Unit
}
