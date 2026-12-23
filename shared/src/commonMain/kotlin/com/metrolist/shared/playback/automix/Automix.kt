package com.metrolist.shared.playback.automix

import kotlinx.coroutines.flow.StateFlow

enum class AutomixComponentsState { NOT_INSTALLED, DOWNLOADING, READY, FAILED }

/** Beat-matched song transitions; the analysis model and inference runtime are downloaded on demand. */
expect object Automix {
    val isSupported: Boolean
    val componentsState: StateFlow<AutomixComponentsState>

    /** Starts the one-time component download when it is not installed yet. */
    fun installComponents()
}
