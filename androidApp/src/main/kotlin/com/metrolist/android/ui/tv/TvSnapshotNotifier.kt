package com.metrolist.android.ui.tv

import androidx.compose.runtime.snapshots.ObserverHandle
import androidx.compose.runtime.snapshots.Snapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/**
 * The shared view models publish through Compose state, and `snapshotFlow` only sees a change after
 * the global snapshot is applied. Compose UI does that on its own, but the view-based TV screens have
 * no composition, so this applies pending changes after each write. Dispose the handle with the host.
 */
internal fun startTvSnapshotNotifications(scope: CoroutineScope): ObserverHandle {
    val writes = Channel<Unit>(Channel.CONFLATED)
    scope.launch(Dispatchers.Main) {
        for (write in writes) Snapshot.sendApplyNotifications()
    }
    return Snapshot.registerGlobalWriteObserver { writes.trySend(Unit) }
}
