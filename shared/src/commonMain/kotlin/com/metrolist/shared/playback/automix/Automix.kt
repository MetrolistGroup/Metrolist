package com.metrolist.shared.playback.automix

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import com.metrolist.shared.playback.MixTempo
import com.metrolist.shared.playback.MixingTransitionSpec
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter

/** Beat-matched song transitions. */
expect object Automix {
    val isSupported: Boolean
}

/** Auto checks both songs on the same clock as preview and playback. */
internal expect class Timing {
    val fadeStart: Double
    val fadeEnd: Double

    fun incomingSeconds(seconds: Double): Double
}

internal expect fun timingOf(
    spec: MixingTransitionSpec,
    outgoingTempo: MixTempo?,
    incomingTempo: MixTempo?,
): Timing

// Temporary audio for the playing pair and the editor pair can take up to 512 MiB.
internal const val MAX_MIX_SOURCE_BYTES = 128L * 1024 * 1024

internal val mixIoDispatcher get() = Dispatchers.IO

internal enum class AnalysisWait { WIFI, HEAT, FAILED }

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
