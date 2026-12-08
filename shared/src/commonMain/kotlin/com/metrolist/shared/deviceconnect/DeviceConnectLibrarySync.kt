package com.metrolist.shared.deviceconnect

import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.PersonalLibrarySyncSnapshot
import com.metrolist.shared.db.exportPersonalLibrarySync
import com.metrolist.shared.db.mergePersonalLibrarySync
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable

internal const val PERSONAL_LIBRARY_SYNC_VERSION = 1
private const val LIBRARY_SYNC_TIMEOUT_MS = 60_000L

enum class PersonalLibrarySyncStatus { SYNCING, SUCCESS, ERROR }

@Serializable
internal enum class LibrarySyncMessageType { REQUEST, RESPONSE, COMMIT, ACK, ERROR }

@Serializable
internal data class LibrarySyncMessage(
    val requestId: String,
    val type: LibrarySyncMessageType,
    val snapshot: PersonalLibrarySyncSnapshot? = null,
) {
    fun validate() {
        require(requestId.length == 24 && requestId.fromBase64().size == 16)
        require(requestId.fromBase64().toBase64() == requestId)
        require(
            (type in setOf(LibrarySyncMessageType.REQUEST, LibrarySyncMessageType.RESPONSE, LibrarySyncMessageType.COMMIT)) ==
                (snapshot != null),
        )
    }
}

// Framing shares the existing bounded codec, but library and playback have separate
// authenticated message types, assemblers, deadlines and application state.
@Serializable
internal data class LibraryChunkPayload(
    val chunk: PlaybackChunkPayload,
)

internal class DeviceConnectLibraryExchange(
    private val scope: CoroutineScope,
    private val database: () -> MusicDatabase?,
    private val isAuthorized: suspend () -> Boolean,
    private val send: suspend (LibrarySyncMessage) -> Boolean,
    private val onStatus: (PersonalLibrarySyncStatus) -> Unit,
) {
    private class Exchange(
        val id: String,
        val outgoing: Boolean,
    ) {
        val response = CompletableDeferred<PersonalLibrarySyncSnapshot>()
        val acknowledged = CompletableDeferred<Unit>()
        var waitingForAck = false
        var timeout: Job? = null
    }

    private val mutex = Mutex()
    private var exchange: Exchange? = null
    private var closed = false

    suspend fun synchronize() {
        val current =
            mutex.withLock {
                if (closed || exchange != null) return
                Exchange(DeviceCrypto.secureRandomBytes(16).toBase64(), outgoing = true).also {
                    exchange = it
                    onStatus(PersonalLibrarySyncStatus.SYNCING)
                }
            }
        var succeeded = false
        try {
            withTimeout(LIBRARY_SYNC_TIMEOUT_MS) {
                check(isAuthorized())
                val db = checkNotNull(database())
                check(send(LibrarySyncMessage(current.id, LibrarySyncMessageType.REQUEST, db.exportPersonalLibrarySync())))
                val remote = current.response.await()
                check(isAuthorized())
                val merged = db.mergePersonalLibrarySync(remote)
                mutex.withLock {
                    check(exchange === current && !closed)
                    current.waitingForAck = true
                }
                check(send(LibrarySyncMessage(current.id, LibrarySyncMessageType.COMMIT, merged)))
                current.acknowledged.await()
                succeeded = true
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // UI receives a localized error; no personal snapshot is logged.
        } finally {
            mutex.withLock {
                if (exchange === current) {
                    exchange = null
                    onStatus(if (succeeded) PersonalLibrarySyncStatus.SUCCESS else PersonalLibrarySyncStatus.ERROR)
                }
            }
        }
    }

    suspend fun receive(message: LibrarySyncMessage) {
        message.validate()
        check(isAuthorized())
        when (message.type) {
            LibrarySyncMessageType.REQUEST -> {
                acceptRequest(message)
            }

            LibrarySyncMessageType.COMMIT -> {
                acceptCommit(message)
            }

            LibrarySyncMessageType.RESPONSE -> {
                mutex.withLock {
                    val current = checkNotNull(exchange)
                    check(current.outgoing && current.id == message.requestId && !current.waitingForAck)
                    check(current.response.complete(checkNotNull(message.snapshot)))
                }
            }

            LibrarySyncMessageType.ACK -> {
                mutex.withLock {
                    val current = checkNotNull(exchange)
                    check(current.outgoing && current.id == message.requestId && current.waitingForAck)
                    check(current.acknowledged.complete(Unit))
                }
            }

            LibrarySyncMessageType.ERROR -> {
                mutex.withLock {
                    val current = exchange ?: return
                    if (current.id != message.requestId) return
                    current.timeout?.cancel()
                    current.response.completeExceptionally(IllegalStateException("Peer rejected library synchronization"))
                    current.acknowledged.completeExceptionally(IllegalStateException("Peer rejected library synchronization"))
                    if (!current.outgoing) {
                        exchange = null
                        onStatus(PersonalLibrarySyncStatus.ERROR)
                    }
                }
            }
        }
    }

    private suspend fun acceptRequest(message: LibrarySyncMessage) {
        val current =
            mutex.withLock {
                val previous = exchange
                if (closed || (previous != null && !(previous.outgoing && message.requestId < previous.id))) {
                    null
                } else {
                    previous?.let {
                        it.response.completeExceptionally(IllegalStateException("Another synchronization won the simultaneous start"))
                        it.acknowledged.completeExceptionally(IllegalStateException("Another synchronization won the simultaneous start"))
                    }
                    Exchange(message.requestId, outgoing = false).also {
                        exchange = it
                        onStatus(PersonalLibrarySyncStatus.SYNCING)
                        it.timeout =
                            scope.launch {
                                delay(LIBRARY_SYNC_TIMEOUT_MS)
                                mutex.withLock {
                                    if (exchange === it) {
                                        exchange = null
                                        onStatus(PersonalLibrarySyncStatus.ERROR)
                                    }
                                }
                            }
                    }
                }
            }
        if (current == null) {
            send(LibrarySyncMessage(message.requestId, LibrarySyncMessageType.ERROR))
            return
        }
        try {
            check(isAuthorized())
            val merged = checkNotNull(database()).mergePersonalLibrarySync(checkNotNull(message.snapshot))
            check(send(LibrarySyncMessage(current.id, LibrarySyncMessageType.RESPONSE, merged)))
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            failIncoming(current)
        }
    }

    private suspend fun acceptCommit(message: LibrarySyncMessage) {
        val current =
            mutex.withLock {
                checkNotNull(exchange).also { check(!it.outgoing && it.id == message.requestId && !closed) }
            }
        try {
            check(isAuthorized())
            checkNotNull(database()).mergePersonalLibrarySync(checkNotNull(message.snapshot))
            check(send(LibrarySyncMessage(current.id, LibrarySyncMessageType.ACK)))
            mutex.withLock {
                if (exchange === current) {
                    current.timeout?.cancel()
                    exchange = null
                    onStatus(PersonalLibrarySyncStatus.SUCCESS)
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            failIncoming(current)
        }
    }

    private suspend fun failIncoming(current: Exchange) {
        mutex.withLock {
            if (exchange === current) {
                current.timeout?.cancel()
                exchange = null
                onStatus(PersonalLibrarySyncStatus.ERROR)
            }
        }
        send(LibrarySyncMessage(current.id, LibrarySyncMessageType.ERROR))
    }

    suspend fun close() {
        mutex.withLock {
            closed = true
            exchange?.let {
                it.timeout?.cancel()
                it.response.completeExceptionally(IllegalStateException("Library connection closed"))
                it.acknowledged.completeExceptionally(IllegalStateException("Library connection closed"))
                onStatus(PersonalLibrarySyncStatus.ERROR)
            }
            exchange = null
        }
    }
}
