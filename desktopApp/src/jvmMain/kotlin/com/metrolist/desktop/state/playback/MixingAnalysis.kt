package com.metrolist.desktop.state.playback

import com.metrolist.desktop.storage.DownloadManager
import com.metrolist.desktop.storage.SongCacheManager
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.SongAnalysisEntity
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.AnalysisDeferredException
import com.metrolist.shared.playback.MixingAnalysisQueue
import com.metrolist.shared.playback.automix.Automix
import com.metrolist.shared.playback.automix.AutomixComponentsState
import com.metrolist.shared.playback.automix.AutomixSources
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.youtube.extraction.models.toContentHints
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext

/** Background BeatWeave analysis (BPM, key, beats) of the songs in mixed playlists. */
object MixingAnalysis {
    private val database by lazy { GlobalContext.get().get<MusicDatabase>() }
    private val queue by lazy {
        MixingAnalysisQueue(
            scope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
            isAnalyzed = { database.dao().hasSongAnalysis(it) },
            analyze = ::analyze,
            store = { database.dao().upsert(it) },
            onError = { song, error -> Logger.w("MixingAnalysis", "Analysis failed for ${song.id}: ${error.message}") },
            retry = Automix.componentsState.filter { it == AutomixComponentsState.READY },
        )
    }

    fun enqueue(
        playlistId: String,
        songs: List<SongItem>,
    ) = queue.enqueue(playlistId, songs)

    private suspend fun analyze(song: SongItem): SongAnalysisEntity? {
        // Mixing can be on with Automix off, so nothing else may have asked for the model yet. A failed download stays FAILED,
        // so the songs after it don't start it again.
        if (Automix.componentsState.value == AutomixComponentsState.NOT_INSTALLED) Automix.installComponents()
        if (Automix.componentsState.value != AutomixComponentsState.READY) throw AnalysisDeferredException()
        val resource =
            DownloadManager.getLocalPlaybackResource(song.id)
                ?: runCatching { SongCacheManager.getCachedPlaybackResource(song.id) }.getOrNull()
                ?: PlayerState.fetchPlaybackResource(song.id, song.toContentHints().copy(wantVideo = false), song = song)
                ?: return null
        val file = AutomixSources.file(resource, AutomixSources.analysisDirectory) ?: return null
        return try {
            withContext(Dispatchers.Default) {
                val job = coroutineContext.job
                Automix.analyzeSong(song.id, file.path, isCancelled = { !job.isActive })
            }.also { Logger.d("MixingAnalysis", "Analyzed ${song.id}: bpm=${it?.bpm} key=${it?.keyName}") }
        } finally {
            if (file.parentFile == AutomixSources.analysisDirectory) file.delete()
        }
    }
}
