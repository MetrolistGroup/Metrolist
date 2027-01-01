@file:OptIn(ExperimentalForeignApi::class)

package com.metrolist.shared.playback

import com.metrolist.shared.db.daos.DatabaseDao
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.automix.Automix
import com.metrolist.shared.playback.automix.MixFile
import com.metrolist.shared.playback.automix.MixPreviewSource
import com.metrolist.shared.playback.automix.automixCanDownload
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.storage.iosAudioFileExtension
import com.metrolist.shared.ui.mixing.TransitionPreviewHost
import com.metrolist.shared.youtube.playback.PlaybackResource
import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL

internal class IosMix(
    scope: CoroutineScope,
    private val player: MusicPlayer,
    private val dao: DatabaseDao,
    private val resolve: suspend (SongItem) -> PlaybackResource?,
) {
    private class AudioCopy(
        val path: String,
        val loudnessDb: Double?,
        val perceptualLoudnessDb: Double?,
    ) {
        fun preview() =
            MixPreviewSource(
                path,
                playbackNormalizationGain(
                    loudnessDb,
                    Settings.shared.audioNormalization,
                    Settings.shared.loudnessLevel,
                    perceptualLoudnessDb,
                ),
            )
    }

    private val transfers = mutableMapOf<String, Mutex>()
    private val copies = linkedMapOf<String, AudioCopy>()
    private val analysis by lazy {
        Automix.analysisQueue(scope, dao, player.queueState) { song, _ -> source(song)?.let { MixFile(it.path) } }
    }

    fun preview(pause: suspend () -> Boolean) =
        TransitionPreviewHost(
            source = { source(it) },
            pausePlayback = pause,
            playbackStarts = player.isPlaying.drop(1).filter { it },
            volume = player.volume,
            analyzeFirst = { id, songs -> analysis.focus(id, songs) },
            stopAnalyzingFirst = analysis::unfocus,
        )

    suspend fun render(
        origin: String,
        from: SongItem,
        to: SongItem,
        current: PlaybackResource,
        next: PlaybackResource,
        gain: Float,
        destination: String,
        lead: Long,
        isCurrent: () -> Boolean,
    ): IosMixBridge? {
        if (current.hasVideo || next.hasVideo || current.isLive || next.isLive) return null
        analysis.enqueueAndAwait(origin, listOf(from, to))
        var incoming: MixFile? = null
        val mix =
            Automix.renderForQueue(
                current,
                next,
                pair = { dao.mixingPair(origin, from.id, to.id) },
                outgoingFile = { source(from, it)?.let { file -> MixFile(file.path) } },
                incomingFile = { source(to, next)?.let { MixFile(it.path) }.also { incoming = it } },
                playbackPosition = player.currentPosition,
                positionMs = player::currentPositionMs,
                isCurrent = isCurrent,
                lead = lead,
                outputSampleRate = { IOS_CROSSFADE_BRIDGE_SAMPLE_RATE },
                incomingGain = gain,
            ) ?: return null
        return writeIosMixBridge(incoming?.path ?: return null, destination, mix, gain)
    }

    // Only the playing pair and editor pair need complete audio. The player's cache owns the network transfer.
    private suspend fun source(
        song: SongItem,
        known: PlaybackResource? = null,
    ): MixPreviewSource? =
        withContext(Dispatchers.Main) {
            val lock = transfers.getOrPut(song.id) { Mutex() }
            try {
                lock.withLock {
                    val files = NSFileManager.defaultManager
                    copies.remove(song.id)?.takeIf { files.fileExistsAtPath(it.path) }?.let {
                        copies[song.id] = it
                        return@withLock it.preview()
                    }
                    val resource = known ?: player.mixResource(song.id) ?: resolve(song) ?: return@withLock null
                    NSURL.URLWithString(resource.url)?.takeIf { it.isFileURL() }?.path?.let {
                        return@withLock MixPreviewSource(it, resource.normalizationGain())
                    }
                    if (!automixCanDownload()) return@withLock null
                    val cache = player.playbackCache ?: return@withLock null
                    val capture = cache.acquireForMix(resource) ?: return@withLock null
                    val path = newIosCrossfadeBridgePath(iosAudioFileExtension(if (capture.isRemuxed) "audio/mp4" else resource.mimeType))
                    try {
                        withContext(Dispatchers.IO) { capture.copyCompleted(path, mayContinue = ::automixCanDownload) }
                        val copy = AudioCopy(path, resource.loudnessDb, resource.perceptualLoudnessDb)
                        copies[song.id] = copy
                        if (copies.size > 4) {
                            copies.remove(copies.keys.first())?.let { files.removeItemAtPath(it.path, error = null) }
                        }
                        copy.preview()
                    } finally {
                        if (copies[song.id]?.path != path) files.removeItemAtPath(path, error = null)
                        cache.release(capture)
                    }
                }
            } finally {
                if (!lock.isLocked) transfers.remove(song.id)
            }
        }
}
