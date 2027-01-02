@file:OptIn(ExperimentalForeignApi::class)

package com.metrolist.shared.playback

import com.metrolist.shared.db.daos.DatabaseDao
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.automix.Automix
import com.metrolist.shared.playback.automix.MAX_MIX_SOURCE_BYTES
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.job
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import platform.Foundation.NSFileManager
import platform.Foundation.NSURL
import platform.darwin.dispatch_async
import platform.darwin.dispatch_get_main_queue

internal class IosMix(
    scope: CoroutineScope,
    private val player: MusicPlayer,
    private val dao: DatabaseDao,
    private val resolve: suspend (SongItem, localOnly: Boolean) -> PlaybackResource?,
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

    private class Source {
        val lock = Mutex()
        val users = mutableSetOf<Job>()
        var copy: AudioCopy? = null
    }

    private val sources = mutableMapOf<String, Source>()

    // Analysis, playback and the editor can be using the same file at once.
    private fun retain(
        id: String,
        owner: Job,
    ): Source {
        val source = sources.getOrPut(id) { Source() }
        if (source.users.add(owner)) {
            owner.invokeOnCompletion {
                dispatch_async(dispatch_get_main_queue()) {
                    source.users.remove(owner)
                    if (source.users.isEmpty()) {
                        sources.remove(id)
                        source.copy?.let { NSFileManager.defaultManager.removeItemAtPath(it.path, error = null) }
                    }
                }
            }
        }
        return source
    }

    private val analysis by lazy {
        Automix.analysisQueue(scope, dao, player.queueState) { song, urgent ->
            source(song, localOnly = !urgent)?.let { MixFile(it.path) }
        }
    }

    fun preview(
        editor: Job,
        pause: suspend () -> Boolean,
    ) = TransitionPreviewHost(
        source = { source(it) },
        pausePlayback = pause,
        playbackStarts = player.isPlaying.drop(1).filter { it },
        volume = player.volume,
        analyzeFirst = { id, songs ->
            songs.forEach { retain(it.id, editor) }
            analysis.focus(id, songs)
        },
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
        incomingSeconds: Double,
        lead: Long,
        isCurrent: () -> Boolean,
    ): IosMixBridge? {
        if (current.hasVideo || next.hasVideo || current.isLive || next.isLive) return null
        val cache = player.playbackCache ?: return null
        val owner = currentCoroutineContext().job
        retain(from.id, owner)
        retain(to.id, owner)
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
        return writeIosMixBridge(incoming?.path ?: return null, destination, mix, gain, incomingSeconds, cache)
    }

    // Only the playing pair and editor pair need complete audio. The player's cache owns the network transfer.
    private suspend fun source(
        song: SongItem,
        known: PlaybackResource? = null,
        localOnly: Boolean = false,
    ): MixPreviewSource? {
        val owner = currentCoroutineContext().job
        return withContext(Dispatchers.Main) {
            val source = retain(song.id, owner)
            source.lock.withLock {
                val files = NSFileManager.defaultManager
                source.copy?.takeIf { files.fileExistsAtPath(it.path) }?.let { return@withLock it.preview() }
                val cached = known ?: player.mixResource(song.id)
                val resource =
                    cached?.takeIf { !localOnly || NSURL.URLWithString(it.url)?.isFileURL() == true }
                        ?: resolve(song, localOnly) ?: return@withLock null
                NSURL.URLWithString(resource.url)?.takeIf { it.isFileURL() }?.path?.let {
                    return@withLock MixPreviewSource(it, resource.normalizationGain())
                }
                if (localOnly || !automixCanDownload()) return@withLock null
                val cache = player.playbackCache ?: return@withLock null
                val capture = cache.acquireForMix(resource) ?: return@withLock null
                val path = newIosCrossfadeBridgePath(iosAudioFileExtension(if (capture.isRemuxed) "audio/mp4" else resource.mimeType))
                try {
                    val bytes = withContext(Dispatchers.IO) { capture.playbackInformation().second }
                    if (bytes > MAX_MIX_SOURCE_BYTES) return@withLock null
                    cache.withMixSpace(bytes) {
                        withContext(Dispatchers.IO) {
                            capture.copyCompleted(path, maximumBytes = bytes, mayContinue = ::automixCanDownload)
                        }
                        val copy = AudioCopy(path, resource.loudnessDb, resource.perceptualLoudnessDb)
                        source.copy = copy
                        copy.preview()
                    }
                } finally {
                    if (source.copy?.path != path) files.removeItemAtPath(path, error = null)
                    cache.release(capture)
                }
            }
        }
    }
}
