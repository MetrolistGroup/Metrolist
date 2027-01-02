package com.metrolist.shared.auth

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

object YouTubeSyncState {
    data class Failure internal constructor(
        val operation: String,
        val retry: suspend () -> Unit,
        internal val id: Any = Any(),
        internal val acknowledged: Boolean = false,
    )

    private val pending = MutableStateFlow<Map<String, Failure>>(emptyMap())
    val failures = pending.asStateFlow()

    private val appForeground = MutableStateFlow(true)
    val isAppForeground = appForeground.asStateFlow()

    fun setAppForeground(foreground: Boolean) {
        appForeground.value = foreground
    }

    fun failed(
        operation: String,
        replaceExisting: Boolean = false,
        retry: suspend () -> Unit,
    ) {
        pending.update { failures ->
            val previous = failures[operation]
            when {
                previous == null -> failures + (operation to Failure(operation, retry))
                replaceExisting -> failures + (operation to previous.copy(retry = retry))
                else -> failures
            }
        }
    }

    // A refresh can replace the retry callback while the snackbar is open.
    internal fun acknowledge(failure: Failure): Failure? {
        val key = failure.operation
        while (true) {
            val failures = pending.value
            val current = failures[key] ?: return null
            if (current.id !== failure.id || current.acknowledged) return null
            if (pending.compareAndSet(failures, failures + (key to current.copy(acknowledged = true)))) return current
        }
    }

    fun succeeded(operation: String) {
        pending.update { it - operation }
    }

    fun clear() {
        pending.value = emptyMap()
    }
}
