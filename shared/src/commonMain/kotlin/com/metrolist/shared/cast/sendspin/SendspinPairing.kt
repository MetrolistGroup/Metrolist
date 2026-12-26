package com.metrolist.shared.cast.sendspin

import com.metrolist.shared.cast.CastError
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes

/** What the user has to do before a Sendspin connection can continue. */
sealed interface SendspinPrompt {
    val deviceName: String

    /** The speaker waits for a button press or similar. [message] is the speaker's own text. */
    data class WaitForSpeaker(
        override val deviceName: String,
        val message: String? = null,
    ) : SendspinPrompt

    /** The speaker shows, speaks or has a printed code of [digits] digits. */
    data class EnterCode(
        override val deviceName: String,
        val digits: Int,
        val isPrinted: Boolean,
        val wasRejected: Boolean = false,
    ) : SendspinPrompt

    /** The speaker pairs with a token that comes with it. */
    data class EnterToken(
        override val deviceName: String,
        val wasRejected: Boolean = false,
    ) : SendspinPrompt

    /** The server asks for [code], or for [token] when it pairs by token. */
    data class ShowCode(
        override val deviceName: String,
        val token: String,
        val code: String? = null,
    ) : SendspinPrompt

    /** Connected, but the server is not playing this device's input. */
    data class ChooseInput(
        override val deviceName: String,
    ) : SendspinPrompt
}

/** Connects a connecting Sendspin session to the dialog that every app window hosts. */
object SendspinPairing {
    private val currentPrompt = MutableStateFlow<SendspinPrompt?>(null)
    val prompt: StateFlow<SendspinPrompt?> = currentPrompt.asStateFlow()

    private val answers = MutableSharedFlow<String>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    private val cancellations = MutableStateFlow(0)

    /** Goes up with every [cancel], so a connection can tell that it was cancelled before it began to pair. */
    internal val cancelCount: Int
        get() = cancellations.value

    fun submit(text: String) {
        val _ = answers.tryEmit(text)
    }

    fun cancel() {
        currentPrompt.value = null
        cancellations.update { it + 1 }
    }

    internal fun show(prompt: SendspinPrompt?) {
        currentPrompt.value = prompt
    }

    /** Clears [ChooseInput][SendspinPrompt.ChooseInput], which no session waits for. */
    internal fun clearHint() {
        if (currentPrompt.value is SendspinPrompt.ChooseInput) currentPrompt.value = null
    }

    internal suspend fun ask(prompt: SendspinPrompt): String =
        coroutineScope {
            val answer = async(start = CoroutineStart.UNDISPATCHED) { answers.first() }
            currentPrompt.value = prompt
            answer.await().also { currentPrompt.value = SendspinPrompt.WaitForSpeaker(prompt.deviceName) }
        }

    /** Runs [block], which may show prompts, until it returns or the user has cancelled since [cancelCount] was [since]. */
    internal suspend fun <T> run(
        since: Int,
        block: suspend () -> T,
    ): T =
        try {
            withTimeoutOrNull(PROMPT_TIMEOUT) {
                coroutineScope {
                    val cancelled = async(start = CoroutineStart.UNDISPATCHED) { cancellations.first { it != since } }
                    val work = async { block() }
                    select<Result<T>> {
                        cancelled.onAwait {
                            work.cancel()
                            Result.failure<T>(SendspinException(null, "Pairing cancelled"))
                        }
                        work.onAwait { result ->
                            cancelled.cancel()
                            Result.success(result)
                        }
                    }
                }
            }?.getOrThrow() ?: throw SendspinException(CastError.CONNECTION_FAILED, "Pairing timed out")
        } finally {
            currentPrompt.value = null
        }

    private val PROMPT_TIMEOUT = 10.minutes
}
