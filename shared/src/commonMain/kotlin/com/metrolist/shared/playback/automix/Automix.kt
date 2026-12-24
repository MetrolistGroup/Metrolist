package com.metrolist.shared.playback.automix

import com.metrolist.shared.settings.Settings
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import kotlinx.coroutines.flow.StateFlow

enum class AutomixComponentsState { NOT_INSTALLED, DOWNLOADING, READY, FAILED }

/** Beat-matched song transitions; the analysis model and inference runtime are downloaded on demand. */
expect object Automix {
    val isSupported: Boolean
    val componentsState: StateFlow<AutomixComponentsState>

    /** The size of the one-time component download. */
    val downloadBytes: Long

    /** Starts the one-time component download when it is not installed yet. */
    fun installComponents()
}

/** Songs that are not cached are only downloaded on mobile data when the user allowed it. */
fun automixMayDownloadSongs(): Boolean = Settings.shared.automixMobileData || !PlaybackNetworkStateStore.current.isCellular
