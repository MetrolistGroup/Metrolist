package com.metrolist.android.utils

import android.content.BroadcastReceiver
import android.os.Process
import android.os.SystemClock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import timber.log.Timber
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds

// Android reports an ANR when a foreground broadcast is held for 10 seconds.
private val BROADCAST_HOLD_LIMIT = 8.seconds
private val COLD_START_WINDOW = 30.seconds

internal fun BroadcastReceiver.launchAsync(
    dispatcher: CoroutineDispatcher = Dispatchers.Main,
    workLimit: Duration = BROADCAST_HOLD_LIMIT,
    block: suspend CoroutineScope.() -> Unit,
): Job {
    val pendingResult = goAsync()
    return CoroutineScope(dispatcher).launchAsyncBroadcast(
        finish = { pendingResult?.finish() },
        holdLimit = remainingBroadcastHold(),
        workLimit = workLimit,
        block = block,
    )
}

// A broadcast that starts the process is already on the clock while Application and the content providers start.
private fun remainingBroadcastHold(): Duration {
    val processAge = (SystemClock.uptimeMillis() - Process.getStartUptimeMillis()).milliseconds
    if (processAge > COLD_START_WINDOW) return BROADCAST_HOLD_LIMIT
    return (BROADCAST_HOLD_LIMIT - processAge).coerceAtLeast(Duration.ZERO)
}

/**
 * Runs [block] for at most [workLimit] and finishes the broadcast when it ends or after [holdLimit], whichever is first.
 * Blocking calls ignore coroutine timeouts, so the hold has its own timer.
 */
private fun CoroutineScope.launchAsyncBroadcast(
    finish: () -> Unit,
    holdLimit: Duration,
    workLimit: Duration,
    block: suspend CoroutineScope.() -> Unit,
): Job {
    val finished = AtomicBoolean()

    fun finishOnce() {
        if (!finished.compareAndSet(false, true)) return
        try {
            finish()
        } catch (error: IllegalStateException) {
            if (error.message != "Broadcast already finished") throw error
            // Android may have finished the broadcast before the async work completes.
            Timber.w(error, "Async broadcast was already finished")
        }
    }
    val holdTimer =
        launch(Dispatchers.Default) {
            delay(holdLimit)
            finishOnce()
        }
    return try {
        launch {
            try {
                withTimeout(workLimit, block)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                Timber.e(error, "Async broadcast failed")
            }
        }.also { job ->
            job.invokeOnCompletion {
                holdTimer.cancel()
                finishOnce()
            }
        }
    } catch (error: Throwable) {
        finishOnce()
        throw error
    }
}
