package com.metrolist.shared.deviceconnect

import com.metrolist.shared.db.HistorySyncBatch
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.exportHistorySyncBatch
import com.metrolist.shared.db.mergeHistorySyncBatch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.Serializable

internal const val HISTORY_SYNC_VERSION = 1
private const val HISTORY_SYNC_BATCH_SIZE = 200
private const val HISTORY_SYNC_REPLY_TIMEOUT_MS = 60_000L

@Serializable
internal enum class HistorySyncMessageType { PULL, PAGE, PUSH, SAVED, ERROR }

@Serializable
internal data class HistorySyncMessage(
    val requestId: String,
    val type: HistorySyncMessageType,
    val cursor: String? = null,
    val batch: HistorySyncBatch? = null,
) {
    fun validate() {
        require(requestId.length == 24 && requestId.fromBase64().size == 16)
        require(requestId.fromBase64().toBase64() == requestId)
        require(cursor == null || cursor.length <= 128)
        require((type == HistorySyncMessageType.PAGE || type == HistorySyncMessageType.PUSH) == (batch != null))
        require(type == HistorySyncMessageType.PULL || cursor == null)
        require(batch == null || batch.records.size <= HISTORY_SYNC_BATCH_SIZE)
    }
}

@Serializable
internal data class HistoryChunkPayload(
    val chunk: PlaybackChunkPayload,
)

/** Each page is acknowledged after its database transaction, so a retry is safe. */
internal class DeviceConnectHistoryExchange(
    private val database: () -> MusicDatabase?,
    private val isAuthorized: suspend () -> Boolean,
    private val send: suspend (HistorySyncMessage) -> Boolean,
) {
    private val syncMutex = Mutex()
    private val responseMutex = Mutex()
    private var pending: Pair<String, CompletableDeferred<HistorySyncMessage>>? = null
    private var closed = false

    suspend fun synchronize(): Boolean =
        syncMutex.withLock {
            if (closed || !isAuthorized()) return@withLock false
            try {
                val db = checkNotNull(database())
                var cursor: String? = null
                do {
                    val response = request(HistorySyncMessageType.PULL, cursor = cursor)
                    check(response.type == HistorySyncMessageType.PAGE)
                    val batch = checkNotNull(response.batch)
                    db.mergeHistorySyncBatch(batch)
                    check(batch.nextCursor == null || cursor == null || batch.nextCursor > cursor)
                    cursor = batch.nextCursor
                } while (cursor != null)

                cursor = null
                do {
                    val batch = db.exportHistorySyncBatch(cursor, HISTORY_SYNC_BATCH_SIZE)
                    check(batch.nextCursor == null || cursor == null || batch.nextCursor > cursor)
                    val response = request(HistorySyncMessageType.PUSH, batch = batch)
                    check(response.type == HistorySyncMessageType.SAVED)
                    cursor = batch.nextCursor
                } while (cursor != null)
                true
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                false
            }
        }

    private suspend fun request(
        type: HistorySyncMessageType,
        cursor: String? = null,
        batch: HistorySyncBatch? = null,
    ): HistorySyncMessage {
        check(isAuthorized())
        val id = DeviceCrypto.secureRandomBytes(16).toBase64()
        val reply = CompletableDeferred<HistorySyncMessage>()
        responseMutex.withLock {
            check(!closed && pending == null)
            pending = id to reply
        }
        try {
            check(send(HistorySyncMessage(id, type, cursor, batch)))
            return withTimeout(HISTORY_SYNC_REPLY_TIMEOUT_MS) { reply.await() }
        } finally {
            responseMutex.withLock {
                if (pending?.second === reply) pending = null
            }
        }
    }

    suspend fun receive(message: HistorySyncMessage) {
        message.validate()
        check(!closed && isAuthorized())
        when (message.type) {
            HistorySyncMessageType.PULL -> {
                respond(message) {
                    HistorySyncMessage(
                        message.requestId,
                        HistorySyncMessageType.PAGE,
                        batch = checkNotNull(database()).exportHistorySyncBatch(message.cursor, HISTORY_SYNC_BATCH_SIZE),
                    )
                }
            }

            HistorySyncMessageType.PUSH -> {
                respond(message) {
                    checkNotNull(database()).mergeHistorySyncBatch(checkNotNull(message.batch))
                    HistorySyncMessage(message.requestId, HistorySyncMessageType.SAVED)
                }
            }

            HistorySyncMessageType.PAGE, HistorySyncMessageType.SAVED, HistorySyncMessageType.ERROR -> {
                responseMutex.withLock {
                    val waiting = pending
                    check(waiting != null && waiting.first == message.requestId)
                    if (message.type == HistorySyncMessageType.ERROR) {
                        waiting.second.completeExceptionally(IllegalStateException("Peer rejected history synchronization"))
                    } else {
                        check(waiting.second.complete(message))
                    }
                }
            }
        }
    }

    private suspend fun respond(
        message: HistorySyncMessage,
        action: suspend () -> HistorySyncMessage,
    ) {
        val reply =
            try {
                action()
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                HistorySyncMessage(message.requestId, HistorySyncMessageType.ERROR)
            }
        check(send(reply))
    }

    suspend fun close() {
        responseMutex.withLock {
            closed = true
            pending?.second?.completeExceptionally(IllegalStateException("History connection closed"))
            pending = null
        }
    }
}
