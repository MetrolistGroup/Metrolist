package com.metrolist.shared.playback.automix

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

enum class AutomixComponentsState { NOT_INSTALLED, DOWNLOADING, READY, FAILED }

/** Beat-matched song transitions; the analysis model and inference runtime are downloaded on demand. */
expect object Automix {
    val isSupported: Boolean
    val componentsState: StateFlow<AutomixComponentsState>

    /** The size of the one-time component download. */
    val downloadBytes: Long

    /** Only for a download the user just confirmed. [allowCellular] applies to that download alone. */
    fun installComponents(allowCellular: Boolean)
}

internal enum class AnalysisWait { WIFI, HEAT, BATTERY, FAILED }

internal object AnalysisStatus {
    val waiting = mutableStateMapOf<String, AnalysisWait>()
    var active by mutableStateOf<String?>(null)
    var paused by mutableStateOf<AnalysisWait?>(null)
}

/** Songs that are not cached are only downloaded on mobile data when the user allowed it. */
fun automixMayDownloadSongs(): Boolean = Settings.shared.automixMobileData || !PlaybackNetworkStateStore.current.isCellular

/** Whether background work can start a download now: connected, and allowed on this network. */
fun automixCanDownload(): Boolean = PlaybackNetworkStateStore.current.connected && automixMayDownloadSongs()

fun automixDownloadPermission(): Flow<Boolean> =
    combine(PlaybackNetworkStateStore.state, snapshotFlow { Settings.shared.automixMobileData }) { network, mobileData ->
        network.connected && (!network.isCellular || mobileData)
    }.distinctUntilChanged()

/** Emits each time [automixCanDownload] turns true, so work that was waiting for the network can run. */
fun automixDownloadsAvailable(): Flow<Boolean> = automixDownloadPermission().filter { it }
