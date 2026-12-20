package com.metrolist.shared.youtube.playback

import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch

class PlaybackEventBuffer internal constructor(
    private val capacity: Int,
    dispatcher: CoroutineDispatcher = Dispatchers.Default,
) {
    init {
        require(capacity > 0)
    }

    private val lock = SynchronizedObject()
    private val entries = ArrayDeque<Lazy<PlaybackEvent>>(capacity)
    private val revision = MutableStateFlow(0L)
    private var nextId = 0L

    private val pending = Channel<Lazy<PlaybackEvent>>(capacity, BufferOverflow.DROP_OLDEST)

    init {
        // Resolve entries promptly so the buffer releases raw messages and throwables even without readers.
        CoroutineScope(dispatcher).launch {
            for (entry in pending) entry.value
        }
    }

    val value: List<PlaybackEvent>
        get() = snapshot().map { it.value }

    internal fun snapshot(): List<Lazy<PlaybackEvent>> = synchronized(lock) { entries.toList() }

    val updates: Flow<List<PlaybackEvent>> =
        flow {
            revision.collect {
                emit(value)
                delay(250)
            }
        }.flowOn(dispatcher)

    internal fun append(event: (Long) -> PlaybackEvent) {
        synchronized(lock) {
            val id = ++nextId
            if (entries.size == capacity) entries.removeFirst()
            val entry = lazy { event(id) }
            entries.addLast(entry)
            pending.trySend(entry)
            revision.value++
        }
    }

    internal fun clear() {
        synchronized(lock) {
            entries.clear()
            while (pending.tryReceive().isSuccess) Unit
            revision.value++
        }
    }
}
