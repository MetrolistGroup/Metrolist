package com.metrolist.shared.listentogether

import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate

internal suspend fun observeHostPlayback(
    changes: Flow<Boolean>,
    intervalMs: Long,
    publish: suspend () -> Unit,
) {
    channelFlow {
        changes.collectLatest { playing ->
            send(Unit)
            while (playing) {
                delay(intervalMs)
                send(Unit)
            }
        }
    }.conflate().collect {
        // A queued message can outlive cancellation, so finish recording its publication first.
        publish()
    }
}
