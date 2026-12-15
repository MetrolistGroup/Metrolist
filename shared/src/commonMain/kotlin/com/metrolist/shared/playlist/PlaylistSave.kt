package com.metrolist.shared.playlist

import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.api.YouTubeRepository.PlaybackTrackingSession
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.refreshStoredPlaylist
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.utils.redactDiagnosticText
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.getAndUpdate
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlin.time.Duration.Companion.seconds

data class PlaylistDestination(
    val id: String,
    val name: String,
    val local: Boolean,
)

enum class DuplicateChoice { Add, Skip, SkipAll }

private class Addition(
    val song: SongItem,
    val duplicate: Boolean,
) {
    var attempt: PlaylistAttempts.Attempt? = null
}

// Accessed under playlistAddMutex. A later write can make a missed occurrence look successful.
internal class PlaylistAttempts(
    private val account: String?,
    session: PlaybackTrackingSession,
) {
    class Attempt(
        val occurrence: Int,
    ) {
        var confirmed = false
    }

    private val fallbackSession = session.snapshot.takeIf { account == null }
    val uncertain = mutableMapOf<Pair<String, String>, Attempt>()

    fun matches(
        accountKey: String?,
        session: PlaybackTrackingSession,
    ): Boolean = account == accountKey && (account != null || fallbackSession == session.snapshot)
}

// Hold playlistAddMutex through the following write. A server-side copy can add any song.
internal suspend fun YouTubeRepository.reconcilePlaylistAttempts(
    session: PlaybackTrackingSession,
    remote: String,
    songIds: Set<String>?,
    knownCounts: Map<String, Int>? = null,
) {
    checkPlaylistSession(session)
    var counts = knownCounts
    for (notice in PlaylistSaves.notices.value) {
        val earlier = notice.attempts ?: continue
        if (earlier.uncertain.isEmpty() || !earlier.matches(playbackReportingAccountKey(session), session)) continue
        val entries = earlier.uncertain.entries.iterator()
        while (entries.hasNext()) {
            val (key, attempt) = entries.next()
            val (playlistId, songId) = key
            if (playlistId != remote || (songIds != null && songId !in songIds)) continue
            if (counts == null) {
                counts = playlistSongCounts(remote)
                checkPlaylistSession(session)
            }
            attempt.confirmed = (counts[songId] ?: 0) >= attempt.occurrence
            entries.remove()
        }
    }
}

private class DestinationSave(
    val destination: PlaylistDestination,
    val additions: List<Addition>,
) {
    var next = 0
    var added = 0
    var pending = false
    var refreshId: String? = null
}

internal class PlaylistSaveNotice(
    val name: String,
    val added: Int = 0,
    val pending: Boolean = false,
    val error: String? = null,
    val stopped: Boolean = false,
    val refreshOnly: Boolean = false,
    val progress: PlaylistSaveProgress? = null,
    val retry: ((PlaylistSaveNotice) -> Unit)? = null,
    val attempts: PlaylistAttempts? = null,
)

internal class PlaylistSaveProgress(
    val total: Int,
) {
    val completed = MutableStateFlow(0)
    val cancelled = MutableStateFlow(false)

    fun checkCancelled() {
        if (cancelled.value) throw CancellationException("Playlist save stopped")
    }
}

internal object PlaylistSaves {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val notices = MutableStateFlow<List<PlaylistSaveNotice>>(emptyList())
}

class PlaylistSave(
    private val database: MusicDatabase,
) {
    private val repository = GlobalYouTubeRepository.instance
    private val originalSession = repository.playbackTrackingSession()
    private val account = repository.playbackReportingAccountKey(originalSession)

    private fun saveSession(): PlaybackTrackingSession {
        if (account == null) return originalSession
        val current = repository.playbackTrackingSession()
        return if (repository.playbackReportingAccountKey(current) == account) current else originalSession
    }

    suspend fun prepare(
        destinations: List<PlaylistDestination>,
        songs: List<SongItem>,
        choose: suspend (SongItem, String) -> DuplicateChoice,
    ): () -> Unit {
        val jobs = mutableListOf<DestinationSave>()
        var skipAll = false
        val ids = songs.map { it.id }.distinct()
        for (destination in destinations.distinctBy { it.id }) {
            val entity = database.dao().findPlaylistEntity(destination.id)
            val cached =
                if (destination.local) null else repository.cachedPlaylistMembership(entity?.browseId ?: destination.id, saveSession())
            val known = cached?.ids.orEmpty().toMutableSet()
            if (entity != null) {
                if (cached?.complete != true || !PlaybackNetworkStateStore.current.connected) {
                    database.dao().playlistSongMembership(listOf(entity.id), ids).mapTo(known) { it.songId }
                } else {
                    known += pendingSongIds(entity.id)
                }
            }
            val additions = mutableListOf<Addition>()
            for (song in songs) {
                val duplicate = !known.add(song.id)
                if (duplicate) {
                    if (skipAll) continue
                    when (choose(song, destination.name)) {
                        DuplicateChoice.SkipAll -> {
                            skipAll = true
                            continue
                        }

                        DuplicateChoice.Skip -> {
                            continue
                        }

                        DuplicateChoice.Add -> {
                            Unit
                        }
                    }
                }
                additions += Addition(song, duplicate)
            }
            jobs += DestinationSave(destination, additions)
        }
        return { submit(jobs) }
    }

    private suspend fun pendingSongIds(playlistId: String): Set<String> {
        if (account == null) return emptySet()
        return database
            .dao()
            .pendingPlaylistAdds(account)
            .filter { it.playlistId == playlistId }
            .mapTo(mutableSetOf()) { it.songId }
    }

    private fun submit(
        jobs: List<DestinationSave>,
        retry: PlaylistSaveNotice? = null,
    ) {
        val session = saveSession()
        PlaylistSaves.scope.launch {
            val progress = PlaylistSaveProgress(jobs.sumOf { it.additions.size - it.next })
            val failed = mutableListOf<DestinationSave>()
            val attempts = retry?.attempts ?: PlaylistAttempts(account, session)
            val running = PlaylistSaveNotice(jobs.joinToString { it.destination.name }, progress = progress, attempts = attempts)
            // Keep uncertain writes visible until dismissal or the atomic handoff to Retry.
            if (retry == null) {
                PlaylistSaves.notices.update { it + running }
            } else {
                val previous = PlaylistSaves.notices.getAndUpdate { if (retry in it) it - retry + running else it }
                if (retry !in previous) return@launch
            }
            val errors = mutableListOf<String>()
            val notices = mutableListOf<PlaylistSaveNotice>()
            for (job in jobs) {
                try {
                    progress.checkCancelled()
                    job.refreshId?.let { id ->
                        repository.checkPlaylistSession(session)
                        database.refreshStoredPlaylist(repository, id)
                        job.refreshId = null
                    }
                    while (job.next < job.additions.size) {
                        val start = job.next
                        playlistAddMutex.withLock {
                            progress.checkCancelled()
                            saveChunk(job, progress, session, attempts)
                        }
                        progress.completed.value += job.next - start
                    }
                    notices += PlaylistSaveNotice(job.destination.name, job.added, job.pending)
                } catch (error: Exception) {
                    currentCoroutineContext().ensureActive()
                    failed += job
                    errors += redactDiagnosticText("${job.destination.name}: $error")
                }
            }
            if (failed.isNotEmpty()) {
                notices.add(
                    0,
                    PlaylistSaveNotice(
                        name = failed.joinToString { it.destination.name },
                        error = errors.joinToString("\n"),
                        stopped = progress.cancelled.value,
                        refreshOnly = failed.all { it.next == it.additions.size },
                        retry = { submit(failed, it) },
                        attempts = attempts,
                    ),
                )
            }
            PlaylistSaves.notices.update { it - running + notices }
        }
    }

    private suspend fun saveChunk(
        job: DestinationSave,
        progress: PlaylistSaveProgress,
        session: PlaybackTrackingSession,
        attempts: PlaylistAttempts,
    ) {
        val target = job.destination
        val dao = database.dao()
        val entity = dao.findPlaylistEntity(target.id)
        check(entity?.isEditable != false)
        val remote = remotePlaylistId(entity, target.id)
        check(target.local == (remote == null))
        if (remote == null) checkNotNull(entity) else check(repository.canManagePlaylists())
        val end = minOf(job.next + 100, job.additions.size)
        val chunk = job.additions.subList(job.next, end)
        val stored =
            entity
                ?.let {
                    dao.playlistSongMembership(listOf(it.id), chunk.map { it.song.id }).mapTo(mutableSetOf()) { it.songId }
                }.orEmpty()
        if (remote != null) repository.checkPlaylistSession(session)
        val offline = remote != null && !PlaybackNetworkStateStore.current.connected
        val pendingKey =
            if (offline) {
                checkNotNull(entity)
                checkNotNull(account)
            } else {
                null
            }
        val online = remote != null && !offline
        // Online, only unsent additions count as local membership. YouTube decides the rest.
        val pending = if (online && entity != null && stored.isNotEmpty()) pendingSongIds(entity.id) else emptySet()
        val known = if (online) pending else stored
        val counts = if (online) withTimeout(60.seconds) { repository.playlistSongCounts(checkNotNull(remote)) } else emptyMap()
        if (online) {
            repository.reconcilePlaylistAttempts(session, checkNotNull(remote), chunk.mapTo(mutableSetOf()) { it.song.id }, counts)
        }
        val requested = mutableMapOf<String, Addition>()
        var confirmed = 0
        val songs = mutableListOf<SongItem>()
        var processed = 0
        for (addition in chunk) {
            val id = addition.song.id
            val count = counts[id] ?: 0
            val awaitingSync = id in pending && count == 0
            // Verify uncertain writes online and wait for pending originals before sending repeats.
            if ((offline && addition.attempt != null) || (addition.duplicate && (offline || awaitingSync))) {
                check(processed > 0) { "Playlist edit requires online sync" }
                break
            }
            // Start the next request at the repeated ID so YouTube receives each copy in order.
            if (online && id in requested) break
            processed++
            if (addition.attempt?.confirmed == true) {
                confirmed++
                continue
            }
            if (!addition.duplicate && (id in known || count > 0)) continue
            if (online) requested[id] = addition
            songs += addition.song
        }
        if (songs.isEmpty() && confirmed == 0) {
            job.next += processed
            return
        }
        progress.checkCancelled()
        if (remote != null) repository.checkPlaylistSession(session)
        if (online) {
            if (requested.isNotEmpty()) {
                checkNotNull(remote)
                try {
                    withTimeout(60.seconds) {
                        repository.addPlaylistBatchLocked(remote, requested.keys.toList(), session = session).getOrThrow()
                    }
                } catch (error: Exception) {
                    for ((id, addition) in requested) {
                        val attempt = PlaylistAttempts.Attempt((counts[id] ?: 0) + 1)
                        addition.attempt = attempt
                        attempts.uncertain[remote to id] = attempt
                    }
                    throw error
                }
            }
            // YouTube has committed this chunk. A failed cache update must never resend it.
            job.next += processed
            job.added += songs.size + confirmed
            job.refreshId = entity?.id
        }
        var refreshed = false
        try {
            if (entity != null) {
                // Appending cannot restore missed writes in order or replace stale local rows.
                if (confirmed > 0 || (online && songs.any { it.id in stored && (counts[it.id] ?: 0) == 0 })) {
                    repository.checkPlaylistSession(session)
                    database.refreshStoredPlaylist(repository, entity.id)
                    refreshed = true
                } else {
                    appendPlaylistSongs(database, entity.id, songs, pendingKey)
                }
            }
            job.refreshId = null
            if (!online) {
                job.next += processed
                job.added += songs.size
                if (offline) job.pending = true
            }
        } finally {
            if (!refreshed) PlaylistChanges.notifyChanged(remote ?: target.id)
        }
    }
}
