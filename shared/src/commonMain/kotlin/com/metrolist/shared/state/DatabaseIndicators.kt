package com.metrolist.shared.state

import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.KIND_DOWNLOAD
import com.metrolist.shared.db.isDatabaseReadFailure
import com.metrolist.shared.youtube.logging.YtLogger
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch

fun MusicDatabase.observeDownloadedSongIds(): Flow<List<String>> = dao().cachedAudioIdsByKind(KIND_DOWNLOAD).keepLastOnDatabaseFailure()

internal fun <T> Flow<T>.keepLastOnDatabaseFailure(): Flow<T> =
    catch { error ->
        if (!error.isDatabaseReadFailure()) throw error
        // An empty result would mark every download or listened episode as missing.
        YtLogger.e("DatabaseIndicators", "Could not refresh library indicators", error)
    }
