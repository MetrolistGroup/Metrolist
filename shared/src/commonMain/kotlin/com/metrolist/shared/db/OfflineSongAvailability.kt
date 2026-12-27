package com.metrolist.shared.db

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf

fun interface OfflineSongAvailability {
    suspend fun songIds(): Set<String>

    /** Emits on collection and whenever [songIds] may have changed for a reason the database does not see. */
    val changes: Flow<Unit>
        get() = flowOf(Unit)
}
