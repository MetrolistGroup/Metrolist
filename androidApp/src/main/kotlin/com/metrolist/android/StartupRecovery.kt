package com.metrolist.android

import android.content.Context
import android.database.sqlite.SQLiteFullException
import android.system.ErrnoException
import android.system.OsConstants
import com.metrolist.android.utils.CrashHandler
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal class StartupRecovery(
    private val context: Context,
    private val onFailure: () -> Unit,
) {
    sealed interface Failure {
        data class Report(
            val id: String,
        ) : Failure

        data object StorageFull : Failure
    }

    private val pending = MutableStateFlow(reportOrStorageFull { CrashHandler.pendingReportId(context) })
    val failure = pending.asStateFlow()
    val isRecovering: Boolean get() = pending.value != null
    private var handedOff = false

    @Synchronized
    fun capture(error: Throwable) {
        if (isRecovering) return
        onFailure()
        pending.value =
            if (error.isStorageFull()) {
                Failure.StorageFull
            } else {
                reportOrStorageFull { CrashHandler.record(context, error) }
            }
    }

    // Even looking up a pending report can create the store's lock file.
    private inline fun reportOrStorageFull(reportId: () -> String?): Failure? =
        try {
            reportId()?.let { Failure.Report(it) }
        } catch (error: Exception) {
            if (!error.isStorageFull()) throw error
            Failure.StorageFull
        }

    private fun Throwable.isStorageFull(): Boolean =
        generateSequence(this) { it.cause }.take(16).any {
            it is SQLiteFullException || (it is ErrnoException && it.errno == OsConstants.ENOSPC)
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
