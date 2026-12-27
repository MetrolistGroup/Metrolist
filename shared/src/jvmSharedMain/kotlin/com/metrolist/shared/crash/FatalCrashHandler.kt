package com.metrolist.shared.crash

import java.util.concurrent.atomic.AtomicBoolean

class FatalCrashHandler(
    private val fallback: Thread.UncaughtExceptionHandler?,
    private val onFailureWhileHandling: Thread.UncaughtExceptionHandler? = fallback,
    private val handoff: (Thread, Throwable) -> Unit,
) : Thread.UncaughtExceptionHandler {
    private val handling = AtomicBoolean()

    val isHandling: Boolean get() = handling.get()

    override fun uncaughtException(
        thread: Thread,
        error: Throwable,
    ) {
        if (!handling.compareAndSet(false, true)) {
            onFailureWhileHandling?.uncaughtException(thread, error)
            return
        }
        try {
            handoff(thread, error)
        } catch (failure: Throwable) {
            fallback?.uncaughtException(thread, failure)
        }
    }
}
