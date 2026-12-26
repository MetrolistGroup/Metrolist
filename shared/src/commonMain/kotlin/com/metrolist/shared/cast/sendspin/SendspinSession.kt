package com.metrolist.shared.cast.sendspin

import com.metrolist.shared.cast.CastDevice
import com.metrolist.shared.cast.CastError
import com.metrolist.shared.cast.CastSession
import com.metrolist.shared.cast.CastSessionState
import com.metrolist.shared.deviceconnect.createDeviceConnectHttpClient
import com.metrolist.shared.deviceconnect.getDefaultDeviceName
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.utils.Logger
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.websocket.close
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.seconds

internal const val SENDSPIN_DEFAULT_PATH = "/sendspin"
internal const val SENDSPIN_APP_NAME = "Metrolist"

/** The connection, message loop and failure handling that both directions share. */
internal abstract class SendspinSession(
    parentScope: CoroutineScope,
    protected val device: CastDevice,
    protected val store: SendspinCredentialStore,
) : CastSession {
    protected val scope =
        CoroutineScope(parentScope.coroutineContext + SupervisorJob(parentScope.coroutineContext[Job]) + Dispatchers.Default)
    protected val mutableState = MutableStateFlow(CastSessionState())
    override val state: StateFlow<CastSessionState> = mutableState.asStateFlow()

    /** Serializes the user's commands with the ones the other side sends. */
    protected val control = Mutex()

    /** Pairing takes turns, so a peer that sends more than this is not pairing. */
    protected val pairingMessages = Channel<SendspinMessage>(16, BufferOverflow.DROP_OLDEST)
    protected val cancelCount = SendspinPairing.cancelCount
    private val ended = CompletableDeferred<Exception>()
    private val httpClient = createDeviceConnectHttpClient().config { followRedirects = false }
    private var socket: DefaultClientWebSocketSession? = null

    @Volatile
    protected var channel: SendspinChannel? = null
        private set

    protected val localName =
        "$SENDSPIN_APP_NAME (${Settings.shared.deviceConnectDeviceName.ifBlank(::getDefaultDeviceName)})".truncateUtf8(64)

    /** Stops reading the current track, whose media is about to go away. The connection stays open for the next one. */
    abstract suspend fun stopReading()

    protected abstract suspend fun handshake(socket: DefaultClientWebSocketSession): SendspinChannel

    protected abstract suspend fun onMessage(message: SendspinMessage)

    protected abstract suspend fun sayGoodbye(channel: SendspinChannel)

    protected suspend fun open(): SendspinChannel {
        val host = if (':' in device.host) "[${device.host.substringBefore('%')}]" else device.host
        val path = device.endpoint?.takeIf(::isSendspinPath) ?: SENDSPIN_DEFAULT_PATH
        val opened =
            sendspinTimeout(CONNECT_TIMEOUT) { httpClient.webSocketSession("ws://$host:${device.port}$path") }.also { socket = it }
        val next = handshake(opened).also { channel = it }
        scope.launch {
            try {
                while (true) onMessage(next.receive() ?: break)
                fail(SendspinException(CastError.CONNECTION_FAILED, "Connection closed"))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                fail(error)
            }
        }
        return next
    }

    /** Runs [block], but throws the reason when the session ends first. */
    protected suspend fun <T> untilEnded(block: suspend () -> T): T =
        coroutineScope {
            val work = async { block() }
            select<T> {
                work.onAwait { it }
                ended.onAwait {
                    work.cancel()
                    throw it
                }
            }
        }

    protected fun fail(error: Exception) {
        if (!ended.complete(error)) return
        val known = error as? SendspinException
        Logger.w(TAG, "session ended protocol=${device.protocol} type=${error::class.simpleName} reason=${known?.message}")
        mutableState.update { it.copy(connected = false, isPlaying = false, isBuffering = false, failure = known?.error) }
        shutDown()
    }

    /**
     * Runs a command from the other side, or a background step, without blocking the message loop.
     * It starts undispatched, so commands queue for [control] in the order in which they arrived.
     */
    protected fun launchStep(block: suspend () -> Unit): Job =
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            try {
                block()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                fail(error)
            }
        }

    override fun close() {
        if (ended.complete(SendspinException(null, "Closed"))) shutDown()
    }

    protected open fun releaseMedia() = Unit

    private fun shutDown() {
        SendspinPairing.clearHint()
        releaseMedia()
        // The caller's scope may already be cancelled, and the goodbye must still go out.
        CoroutineScope(Dispatchers.Default).launch {
            channel?.let { open -> withTimeoutOrNull(GOODBYE_TIMEOUT) { runCatching { sayGoodbye(open) } } }
            // Closing the client alone waits for the open socket.
            socket?.let { open -> withTimeoutOrNull(GOODBYE_TIMEOUT) { runCatching { open.close() } } }
            socket?.cancel()
            scope.cancel()
            httpClient.close()
        }
    }

    protected companion object {
        const val TAG = "SendspinSession"
        val CONNECT_TIMEOUT = 10.seconds
        val GOODBYE_TIMEOUT = 1.seconds
    }
}

/** The path-absolute rule of RFC 3986. An advertised path must not be able to change the host or add a query. */
internal fun isSendspinPath(path: String): Boolean =
    Regex("/(?:(?:[A-Za-z0-9._~!$&'()*+,;=:@-]|%[0-9A-Fa-f]{2})+(?:/(?:[A-Za-z0-9._~!$&'()*+,;=:@-]|%[0-9A-Fa-f]{2})*)*)?").matches(path)
