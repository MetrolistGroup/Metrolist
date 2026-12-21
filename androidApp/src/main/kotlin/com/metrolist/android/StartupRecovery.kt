package com.metrolist.android

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class StartupRecovery(
    pendingReportId: String?,
    private val onFailure: (Throwable) -> Failure,
) {
    sealed interface Failure {
        data class Report(
            val id: String,
        ) : Failure

        data object StorageFull : Failure
    }

    private val pending = MutableStateFlow<Failure?>(pendingReportId?.let { Failure.Report(it) })
    val failure = pending.asStateFlow()
    val isRecovering: Boolean get() = pending.value != null
    private var handedOff = false

    @Synchronized
    fun capture(error: Throwable) {
        if (!isRecovering) pending.value = onFailure(error)
    }

    fun run(block: () -> Unit) {
        if (isRecovering) return
        try {
            block()
        } catch (error: Throwable) {
            capture(error)
        }
    }

    @Synchronized
    fun claimFailure(hasWindowFocus: Boolean): Failure? {
        if (!hasWindowFocus || handedOff) return null
        return pending.value?.also { handedOff = true }
    }
}
