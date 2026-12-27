package com.metrolist.shared.utils

import kotlinx.coroutines.CancellationException

/** [runCatching] for suspending work: cancellation still propagates to the caller. */
inline fun <T> runCatchingCancellable(block: () -> T): Result<T> =
    runCatching(block).onFailure { error -> if (error is CancellationException) throw error }
