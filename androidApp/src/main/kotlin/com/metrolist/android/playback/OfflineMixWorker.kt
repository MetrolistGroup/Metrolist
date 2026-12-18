/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.playback

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.BatteryManager
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.metrolist.android.App
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.KIND_DOWNLOAD
import com.metrolist.shared.db.entities.toSongItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.isNonMusicalVideo
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTubeRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.withContext
import org.koin.core.context.GlobalContext
import timber.log.Timber
import java.util.concurrent.TimeUnit

class OfflineMixWorker(
    context: Context,
    parameters: WorkerParameters,
) : CoroutineWorker(context, parameters) {
    override suspend fun doWork(): Result =
        withContext(Dispatchers.IO) {
            (applicationContext as App).startup.await()
            val manual = MANUAL in tags
            val requestedSize = Settings.shared.offlineMixSize
            val requestedDiscovery = Settings.shared.offlineMixDiscovery

            fun unchanged() = requestedSize == Settings.shared.offlineMixSize && requestedDiscovery == Settings.shared.offlineMixDiscovery
            val battery = applicationContext.getSystemService(BatteryManager::class.java)
            if (!manual && !Settings.shared.autoDownloadOfflineMix) return@withContext Result.success()
            val manager = applicationContext.getSystemService(ConnectivityManager::class.java) ?: return@withContext Result.retry()
            val wifi = manager.activeNetwork ?: return@withContext Result.retry()

            fun allowed(): Boolean {
                val caps = manager.getNetworkCapabilities(wifi) ?: return false
                return (manual || Settings.shared.autoDownloadOfflineMix) &&
                    unchanged() &&
                    (!Settings.shared.offlineMixChargingOnly || battery?.isCharging == true) &&
                    manager.activeNetwork == wifi &&
                    caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                    !caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED) &&
                    caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
            }

            // UNMETERED also matches some mobile plans. Stop an in-flight radio or audio request on handover.
            if (!allowed()) return@withContext Result.retry()
            val work =
                async(start = CoroutineStart.LAZY) {
                    if (!refreshLock.tryLock()) return@async if (manual) Result.retry() else Result.success()
                    try {
                        fillMix(::allowed)
                    } catch (error: Exception) {
                        currentCoroutineContext().ensureActive()
                        Timber.w(error, "Offline mix update failed")
                        if (runAttemptCount < 3) Result.retry() else Result.failure()
                    } finally {
                        refreshLock.unlock()
                    }
                }
            val callback =
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        if (network != wifi) work.cancel()
                    }

                    override fun onLost(network: Network) {
                        if (network == wifi) work.cancel()
                    }

                    override fun onCapabilitiesChanged(
                        network: Network,
                        networkCapabilities: NetworkCapabilities,
                    ) {
                        if (network == wifi && !allowed()) work.cancel()
                    }
                }
            manager.registerDefaultNetworkCallback(callback)
            try {
                val result = work.await()
                if (unchanged()) result else Result.success()
            } catch (_: CancellationException) {
                currentCoroutineContext().ensureActive()
                if (unchanged()) Result.retry() else Result.success()
            } finally {
                manager.unregisterNetworkCallback(callback)
            }
        }

    private suspend fun fillMix(allowed: () -> Boolean): Result {
        val koin = GlobalContext.get()
        val downloads = koin.get<SongDownloadManager>()
        val revision = downloads.offlineMixRevision()
        val dao = koin.get<MusicDatabase>().dao()
        val saved = dao.cachedAudioByKind(KIND_DOWNLOAD).first().mapTo(mutableSetOf()) { it.songId }
        val settings = Settings.shared
        val limit = settings.offlineMixSize.coerceIn(25, 500)
        val previous =
            settings.offlineMixDownloadIds
                .split(',')
                .filter { it.isNotBlank() }
                .distinct()
        val mix = previous.filter { it in saved }.toMutableList()

        fun persist() {
            settings.offlineMixDownloadIds = mix.joinToString(",")
            settings.flush()
        }

        val discovery = settings.offlineMixDiscovery.coerceIn(0, 100)
        val familiarTarget = limit - discoveryCount(limit, discovery)
        val likes = dao.likedSongsByCreateDateAsc().first()
        val familiarIds = likes.mapTo(mutableSetOf()) { it.id }
        if (mix.isNotEmpty()) familiarIds.addAll(dao.playedSongIds(mix))

        fun nextRetirement(): String {
            val known = mix.count { it in familiarIds }
            return when {
                known > familiarTarget -> mix.first { it in familiarIds }
                mix.size - known > limit - familiarTarget -> mix.first { it !in familiarIds }
                else -> mix.first()
            }
        }

        suspend fun retire(old: String) {
            mix.remove(old)
            persist()
            downloads.retireRecommendation(old)
        }

        persist()
        val shrinking = mix.size > limit
        while (mix.size > limit) {
            if (!allowed() || downloads.offlineMixRevision() != revision) return Result.retry()
            retire(nextRetirement())
        }
        if (shrinking) return Result.success()

        // Waiting for Wi-Fi can itself increment runAttemptCount before a single song is fetched.
        val replacing = mix.size == limit
        val target = if (replacing) limit / 5 else limit - mix.size
        if (target == 0) return Result.success()
        val recent = dao.mostPlayedSongs(System.currentTimeMillis() - TimeUnit.DAYS.toMillis(30), limit = 30).first()
        val popular = dao.mostPlayedSongs(0L, limit = maxOf(60, limit * 2)).first()
        val knownSongs = (recent + likes.asReversed() + popular).distinctBy { it.id }.filterNot { it.song.isEpisode }
        familiarIds.addAll(knownSongs.map { it.id })
        val playable = BlockedContent.filterPlayableSongs(knownSongs.map { it.toSongItem() }).filter { it.canRecommend() }
        val seedIds = (recent + likes.takeLast(30)).mapTo(mutableSetOf()) { it.id }
        val seeds =
            playable
                .filter { it.id in seedIds }
                .ifEmpty { playable }
                .shuffled()
                .take(20)
        val familiar = playable.filterNot { it.id in previous }.shuffled().iterator()
        val seen = (saved + previous + familiarIds).toMutableSet()
        var failures = 0
        var added = 0
        val continuations = ArrayDeque<String>()
        val tokens = mutableSetOf<String>()
        val sources = seeds.iterator()
        val discoveries = ArrayDeque<SongItem>()
        var pages = 0

        suspend fun nextDiscovery(): SongItem? {
            while (discoveries.isEmpty() && pages < 40 && (sources.hasNext() || continuations.isNotEmpty())) {
                if (!allowed() || downloads.offlineMixRevision() != revision) return null
                pages++
                val page =
                    try {
                        val repository = GlobalYouTubeRepository.instance
                        if (sources.hasNext()) {
                            repository.startRadioQueue(sources.next().id)
                        } else {
                            repository.continueRadioQueue(continuations.removeFirst())
                        }
                    } catch (error: Exception) {
                        currentCoroutineContext().ensureActive()
                        Timber.w(error, "Offline mix radio failed")
                        if (++failures >= 3) return null
                        continue
                    }
                page.continuation?.takeIf { it.isNotBlank() && tokens.add(it) }?.let { continuations.addLast(it) }
                val candidates =
                    BlockedContent
                        .filterPlayableSongs(page.songs)
                        .filter { it.canRecommend() && it.id !in seen }
                        .distinctBy { it.id }
                if (candidates.isEmpty()) continue
                val heard = dao.playedSongIds(candidates.map { it.id }).toSet()
                seen.addAll(heard)
                val batchSize = if (pages <= 2 && sources.hasNext()) (target + 2) / 3 else target - added
                discoveries.addAll(candidates.filterNot { it.id in heard }.shuffled().take(batchSize))
            }
            return discoveries.removeFirstOrNull()
        }

        while (added < target && failures < 3) {
            if (!allowed()) return Result.retry()
            if (downloads.offlineMixRevision() != revision) return Result.success()
            val old = if (replacing) nextRetirement() else null
            val size = minOf(limit, mix.size + 1)
            val knownAfterRemoval = mix.count { it != old && it in familiarIds }
            val preferFamiliar = knownAfterRemoval < size - discoveryCount(size, discovery)
            val song =
                when {
                    preferFamiliar && familiar.hasNext() -> {
                        familiar.next()
                    }

                    discovery == 0 -> {
                        null
                    }

                    // A shortage may slow rebalancing, but should never move a full mix further from its target.
                    preferFamiliar && old != null && old in familiarIds -> {
                        null
                    }

                    else -> {
                        nextDiscovery()
                            ?: if (discovery < 100 && familiar.hasNext() && (old == null || old in familiarIds)) familiar.next() else null
                    }
                } ?: break
            if (!allowed()) return Result.retry()
            if (downloads.offlineMixRevision() != revision) return Result.success()
            seen.add(song.id)
            // Pre-existing downloads may join the mix but never acquire mix ownership.
            val available =
                try {
                    song.id in saved || downloads.downloadRecommendation(song, revision, allowed)
                } catch (error: Exception) {
                    currentCoroutineContext().ensureActive()
                    Timber.w(error, "Offline mix download failed")
                    failures++
                    continue
                }
            if (!available) continue
            mix.add(song.id)
            if (old != null) retire(old) else persist()
            added++
        }
        if (!allowed()) return Result.retry()
        if (added == target || (failures == 0 && mix.isNotEmpty()) || (added > 0 && replacing)) return Result.success()
        return if (failures > 0 && runAttemptCount < 3) Result.retry() else Result.failure()
    }

    private fun SongItem.canRecommend(): Boolean = id.isNotBlank() && !isLocal && !isUploaded && !isPodcast && !isNonMusicalVideo

    internal data class Schedule(
        val enabled: Boolean,
        val hours: Int,
        val charging: Boolean,
    )

    companion object {
        internal const val WORK_NAME = "offline_mix"
        internal const val MANUAL = "offline_mix_manual"
        private val refreshLock = Mutex()

        internal fun discoveryCount(
            size: Int,
            percent: Int,
        ): Int = (size * percent + 50) / 100

        internal fun scheduleSettings(): Schedule =
            with(Settings.shared) {
                Schedule(autoDownloadOfflineMix, offlineMixIntervalHours, offlineMixChargingOnly)
            }

        private fun constraints(charging: Boolean) =
            Constraints
                .Builder()
                .setRequiredNetworkType(NetworkType.UNMETERED)
                .setRequiresCharging(charging)
                .setRequiresStorageNotLow(true)
                .build()

        internal fun refresh(context: Context) {
            val request =
                OneTimeWorkRequestBuilder<OfflineMixWorker>()
                    .addTag(MANUAL)
                    .setConstraints(constraints(Settings.shared.offlineMixChargingOnly))
                    .build()
            WorkManager.getInstance(context).enqueueUniqueWork(MANUAL, ExistingWorkPolicy.REPLACE, request)
        }

        internal fun schedule(
            context: Context,
            settings: Schedule,
        ) {
            val manager = WorkManager.getInstance(context)
            if (!settings.enabled) {
                manager.cancelUniqueWork(WORK_NAME)
                return
            }
            val request =
                PeriodicWorkRequestBuilder<OfflineMixWorker>(settings.hours.toLong(), TimeUnit.HOURS)
                    .setConstraints(constraints(settings.charging))
                    .build()
            manager.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.UPDATE, request)
        }
    }
}
