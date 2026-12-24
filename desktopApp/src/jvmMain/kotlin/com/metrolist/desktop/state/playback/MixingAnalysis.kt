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
import com.metrolist.shared.playback.automix.MixPreviewSource
import com.metrolist.shared.playback.automix.automixCanDownload
import com.metrolist.shared.playback.automix.automixDownloadsAvailable
import com.metrolist.shared.playback.normalizationGain
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.youtube.extraction.models.toContentHints
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.merge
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
            upNext = {
                PlayerState.queue.items.value
                    .drop(
                        PlayerState.queue.currentIndex.value
                            .coerceAtLeast(0),
                    )
            },
            retry = merge(Automix.componentsState.filter { it == AutomixComponentsState.READY }, automixDownloadsAvailable()),
        )
    }

    fun enqueue(
        playlistId: String,
        songs: List<SongItem>,
    ) = queue.enqueue(playlistId, songs)

    private suspend fun resourceOf(song: SongItem) =
        DownloadManager.getLocalPlaybackResource(song.id, song)
            ?: runCatching { SongCacheManager.getCachedPlaybackResource(song.id, song) }.getOrNull()
            ?: PlayerState.fetchPlaybackResource(song.id, song.toContentHints().copy(wantVideo = false), song = song)

    /** A complete local copy of [song] with its loudness gain, for the transition editor's live preview. */
    suspend fun previewSource(song: SongItem): MixPreviewSource? {
        val resource = resourceOf(song) ?: return null
        val file = AutomixSources.file(resource) ?: return null
        return MixPreviewSource(file.path, resource.normalizationGain())
    }

    private suspend fun analyze(song: SongItem): SongAnalysisEntity? {
        // Nothing else may have asked for the model yet. A failed download stays FAILED,
        // so the songs after it don't start it again.
        if (Automix.componentsState.value == AutomixComponentsState.NOT_INSTALLED && automixCanDownload()) {
            Automix.installComponents()
        }
        if (Automix.componentsState.value != AutomixComponentsState.READY) throw AnalysisDeferredException()
        val resource = resourceOf(song)
        val file = resource?.let { AutomixSources.file(it, AutomixSources.analysisDirectory) }
        if (file == null) {
            if (!automixCanDownload()) throw AnalysisDeferredException()
            return null
        }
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
