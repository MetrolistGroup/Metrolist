/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.scrobble

import androidx.compose.runtime.snapshotFlow
import com.metrolist.shared.api.ScrobbleApiException
import com.metrolist.shared.api.ScrobbleFailureDisposition
import com.metrolist.shared.api.lastfm.LastFM
import com.metrolist.shared.api.listenbrainz.ListenBrainz
import com.metrolist.shared.api.teal.TealFm
import com.metrolist.shared.deviceconnect.DcScrobbleSession
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.isLive
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalInnerTube
import com.metrolist.shared.state.SongMetadataState
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.utils.getCurrentTimeMillis
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.concurrent.Volatile
import kotlin.math.min
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.TimeSource

class ScrobbleManager internal constructor(
    private val scope: CoroutineScope,
    private val clock: () -> Long,
    startRetryLoop: Boolean,
    private val accountsOverride: ((Boolean) -> List<ScrobbleAccount>)? = null,
    private val submitOverride: (suspend (ScrobbleAccount, String, String, Long, String?, String?, Long?) -> Result<Unit>)? = null,
    private val nowPlayingOverride: (suspend (ScrobbleAccount, SongItem) -> Result<Unit>)? = null,
    private val monotonicClock: () -> Long = clock,
    private val persistenceDispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    constructor(scope: CoroutineScope) : this(
        scope,
        ::getCurrentTimeMillis,
        true,
        monotonicClock = { monotonicOrigin.elapsedNow().inWholeMilliseconds },
    )

    var minSongDuration: Int by Settings.shared::lastFmMinDuration
    var scrobbleDelayPercent: Float by Settings.shared::lastFmDelayPercent
    var scrobbleDelaySeconds: Int by Settings.shared::lastFmMaxDelay
    private var scrobbleJob: Job? = null
    private var totalPlayedMs = 0L
    private var lastUpdateMs: Long? = null
    private var currentSong: SongItem? = null
    private var isScrobbled = false

    private var hasInheritedScrobblePending = false
    private var isScrobbleInFlight = false
    private var songGeneration = 0L
    private var songStartedAtTimestamp = 0L

    // The title and artist last sent as now playing, so an edit during playback is sent again.
    private var reportedNowPlaying: Pair<String, String>? = null

    @Volatile private var reportingEnabled = true

    @Volatile private var reportingGeneration = 0L

    private val submissionMutex = Mutex()

    // Device Connect toggles reporting off the player's thread, so the toggle and the fading-out session take turns.
    private val fadingOutLock = SynchronizedObject()

    private val retryChanges = Channel<Unit>(Channel.CONFLATED)

    init {
        if (startRetryLoop) {
            var previousAccounts = currentAccounts() to currentAccounts(nowPlaying = true)
            scope.launch {
                combine(
                    snapshotFlow { currentAccounts() to currentAccounts(nowPlaying = true) },
                    ScrobbleSessions.lastFmAccount,
                    ScrobbleSessions.listenBrainzAccount,
                    ScrobbleSessions.sonosphereAccount,
                    ScrobbleSessions.tealAccount,
                ) { _, _, _, _, _ -> currentAccounts() to currentAccounts(nowPlaying = true) }.collect { accounts ->
                    if (accounts != previousAccounts) {
                        previousAccounts = accounts
                        retryChanges.trySend(Unit)
                        val song = currentSong
                        if (reportingEnabled && lastUpdateMs != null && song != null) {
                            updatePlayedTime()
                            if (!isScrobbled) {
                                updateNowPlaying(song)
                                startTicker()
                            }
                        }
                    }
                }
            }
            scope.launch {
                SongMetadataState.revision.collect {
                    val song = currentSong ?: return@collect
                    if (reportingEnabled && lastUpdateMs != null && nowPlayingChanged(song)) {
                        updatePlayedTime()
                        updateNowPlaying(song)
                    }
                }
            }
            val settings = Settings.shared
            scope.launch {
                snapshotFlow {
                    with(settings) {
                        listOf(
                            pendingScrobblesJson,
                            scrobblingEnabled,
                            lastFmUsername,
                            lastFmSession,
                            listenBrainzUsername,
                            listenBrainzToken,
                            lastFmEnabled,
                            lastFmActivityEnabled,
                            listenBrainzEnabled,
                            sonosphereUsername,
                            sonosphereToken,
                            sonosphereEnabled,
                            tealHandle,
                            tealAppPassword,
                            tealEnabled,
                        )
                    }
                }.collect { retryChanges.trySend(Unit) }
            }
            scope.launch {
                PendingScrobbleStore.changes.collect { retryChanges.trySend(Unit) }
            }
            scope.launch {
                PlaybackNetworkStateStore.state.collect { retryChanges.trySend(Unit) }
            }
            scope.launch {
                delay(5_000.milliseconds)
                while (isActive) {
                    val next =
                        try {
                            retryPendingScrobbles()
                            retryChanges.tryReceive()
                            val accounts = currentAccounts()
                            if (reportingEnabled && PlaybackNetworkStateStore.current.connected && accounts.isNotEmpty()) {
                                withContext(persistenceDispatcher) { PendingScrobbleStore.all() }
                                    .filter { pending ->
                                        accounts.any { it.provider == pending.provider && it.account == pending.account }
                                    }.minOfOrNull { (it.nextAttemptAtMs - clock()).takeIf { remaining -> remaining > 0L } ?: BASE_RETRY_MS }
                            } else {
                                null
                            }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            retryChanges.tryReceive()
                            BASE_RETRY_MS
                        }
                    if (next == null) retryChanges.receive() else withTimeoutOrNull(next) { retryChanges.receive() }
                }
            }
        }
    }

    fun session(): DcScrobbleSession? =
        currentSong?.let {
            DcScrobbleSession(
                songId = it.id,
                startedAtTimestamp = songStartedAtTimestamp,
                accumulatedPlayedMs = totalPlayedMs,
                completed = isScrobbled,
                pending = hasInheritedScrobblePending || isScrobbleInFlight,
            )
        }

    internal fun pauseAndGetSession(): DcScrobbleSession? {
        onSongPause()
        return session()
    }

    internal fun resumePlaybackSession(
        song: SongItem,
        session: DcScrobbleSession,
        playing: Boolean = true,
    ) {
        onSongStop()
        importSession(song, session)
        if (playing) {
            if (reportingEnabled && !isScrobbled) updateNowPlaying(song)
            onSongResume(song)
        }
    }

    fun setReportingEnabled(
        enabled: Boolean,
        song: SongItem?,
        playing: Boolean,
        session: DcScrobbleSession? = null,
    ) = synchronized(fadingOutLock) { applyReportingEnabled(enabled, song, playing, session) }

    private fun applyReportingEnabled(
        enabled: Boolean,
        song: SongItem?,
        playing: Boolean,
        session: DcScrobbleSession?,
    ) {
        if (!enabled ||
            !reportingEnabled
        ) {
            session?.takeIf { it.songId == song?.id }?.let { imported -> song?.let { importSession(it, imported) } }
        }
        if (reportingEnabled == enabled) return
        // A handoff transfers only the current song, so a fading-out song is settled while this device still reports.
        if (!enabled) finishFadingOutSession()

        reportingEnabled = enabled
        reportingGeneration++
        retryChanges.trySend(Unit)
        Logger.i(REPORTING_TAG, "reporting enabled=$enabled generation=$reportingGeneration imported=${session != null}")
        if (!enabled) {
            updatePlayedTime()
            lastUpdateMs = null
            scrobbleJob?.cancel()
            scrobbleJob = null
            return
        }

        // A handoff cannot distinguish sent from unsent pending work, so duplicate delivery remains possible.
        if (session != null) hasInheritedScrobblePending = false
        if (song != null && playing) {
            if (currentSong?.id != song.id) {
                onSongStart(song)
            } else {
                lastUpdateMs = monotonicClock()
                if (!isScrobbled) updateNowPlaying(song)
                startTicker()
            }
        }
    }

    private fun importSession(
        song: SongItem,
        session: DcScrobbleSession,
    ) {
        val samePlayback = currentSong?.id == session.songId && songStartedAtTimestamp == session.startedAtTimestamp
        if (!samePlayback) {
            scrobbleJob?.cancel()
            currentSong = song
            scrobbleJob = null
            songGeneration++
            isScrobbleInFlight = false
        }
        totalPlayedMs = session.accumulatedPlayedMs
        songStartedAtTimestamp = session.startedAtTimestamp
        isScrobbled = session.completed
        hasInheritedScrobblePending = session.pending && !isScrobbleInFlight
        lastUpdateMs = null
    }

    // The outgoing song's session while it fades out under the next song.
    private class FadingOutScrobble(
        val song: SongItem,
        val startedAtTimestamp: Long,
        var playedMs: Long,
        // The occurrence's generation, so an enqueue still running at detachment reports back here.
        val generation: Long,
        var settled: Boolean,
        var inFlight: Boolean,
        // The fading-out player's running total of audio played, read at detachment and before submission.
        val played: () -> Long,
    ) {
        private var lastPlayedMs = played()

        fun drainPlayed() {
            val totalMs = played()
            playedMs += (totalMs - lastPlayedMs).coerceAtLeast(0L)
            lastPlayedMs = maxOf(lastPlayedMs, totalMs)
        }
    }

    private var fadingOut: FadingOutScrobble? = null

    /**
     * Moves [songId]'s session aside while it fades out, so its remaining audible time can still count. The
     * session leaves the current slot, so starting the next song cannot stop and submit it a second time.
     * [playedMs] is the fading-out player's running total of audio played; only its later increase is added.
     */
    fun detachFadingOutSession(
        songId: String,
        playedMs: () -> Long,
    ) {
        synchronized(fadingOutLock) {
            val song = currentSong?.takeIf { it.id == songId } ?: return
            finishFadingOutSession()
            updatePlayedTime()
            if (reportingEnabled) checkScrobble()
            fadingOut =
                FadingOutScrobble(
                    song = song,
                    startedAtTimestamp = songStartedAtTimestamp,
                    playedMs = totalPlayedMs,
                    generation = songGeneration,
                    settled = isScrobbled || hasInheritedScrobblePending,
                    inFlight = isScrobbleInFlight,
                    played = playedMs,
                )
            songGeneration++
            scrobbleJob?.cancel()
            scrobbleJob = null
            currentSong = null
            lastUpdateMs = null
        }
    }

    /** Ends the detached session and scrobbles it if its time, including the fade-out, reaches the threshold. */
    fun finishFadingOutSession() {
        synchronized(fadingOutLock) {
            val tail = fadingOut ?: return
            // Read up to this moment, so a tail cut short by a handoff or pause keeps its last unsampled interval.
            tail.drainPlayed()
            fadingOut = null
            // An enqueue still running keeps its own result, as it would if the song had stopped normally.
            if (tail.inFlight) return
            scrobbleSessionIfThresholdReached(
                tail.song,
                DcScrobbleSession(
                    songId = tail.song.id,
                    startedAtTimestamp = tail.startedAtTimestamp,
                    accumulatedPlayedMs = tail.playedMs,
                    completed = tail.settled,
                    pending = false,
                ),
            )
        }
    }

    fun onSongStart(song: SongItem?) {
        if (song == null || currentSong?.id == song.id) return
        startPlaybackInstance(song)
    }

    fun onPlaybackInstanceStart(song: SongItem) {
        startPlaybackInstance(song)
    }

    private fun startPlaybackInstance(song: SongItem) {
        onSongStop()
        currentSong = song
        songGeneration++
        totalPlayedMs = 0L
        lastUpdateMs = monotonicClock()
        isScrobbled = false
        hasInheritedScrobblePending = false
        isScrobbleInFlight = false
        songStartedAtTimestamp = clock() / 1000
        if (reportingEnabled) {
            updateNowPlaying(song)
            startTicker()
        }
    }

    fun onSongResume(song: SongItem) {
        if (currentSong?.id != song.id) {
            onSongStart(song)
            return
        }
        updatePlayedTime()
        currentSong = if (song.isLive) song else song.copy(duration = song.duration?.takeIf { it > 0L } ?: currentSong?.duration)
        lastUpdateMs = monotonicClock()
        if (reportingEnabled) {
            // teal.fm statuses carry an absolute expiry, so a pause can outlast the one sent at the start.
            val resumed = currentSong ?: song
            updateNowPlaying(resumed, ScrobbleProvider.TEAL.takeUnless { nowPlayingChanged(resumed) })
            startTicker()
        }
    }

    fun onSongPause() {
        updatePlayedTime()
        lastUpdateMs = null
        if (reportingEnabled) checkScrobble()
        scrobbleJob?.cancel()
        scrobbleJob = null
    }

    fun onSongStop() {
        updatePlayedTime()
        if (reportingEnabled) checkScrobble()
        songGeneration++
        scrobbleJob?.cancel()
        scrobbleJob = null
        currentSong = null
        lastUpdateMs = null
    }

    private fun startTicker() {
        scrobbleJob?.cancel()
        scrobbleJob = null
        val song = currentSong ?: return
        val remainingMs = (scrobbleThresholdMs(song) ?: return) - totalPlayedMs
        if (currentAccounts().isEmpty()) return
        scrobbleJob =
            scope.launch {
                delay(remainingMs.coerceAtLeast(0L).milliseconds)
                updatePlayedTime()
                checkScrobble()
            }
    }

    private fun updatePlayedTime() {
        val previous = lastUpdateMs ?: return
        val now = monotonicClock()
        totalPlayedMs += (now - previous).coerceAtLeast(0L)
        lastUpdateMs = now
    }

    private fun checkScrobble() {
        val song = currentSong ?: return
        if (!reportingEnabled || isScrobbled) return
        val thresholdMs = scrobbleThresholdMs(song) ?: return
        if (totalPlayedMs >= thresholdMs) scrobbleSong(song)
    }

    private fun scrobbleThresholdMs(song: SongItem): Long? {
        if (song.isLive) return null
        val duration = song.duration?.takeIf { it > 0L && it >= minSongDuration } ?: return null
        return min(
            (duration * 1000 * scrobbleDelayPercent).toLong(),
            scrobbleDelaySeconds * 1000L,
        )
    }

    private fun scrobbleSong(song: SongItem) {
        val accounts = currentAccounts()
        if (!reportingEnabled || accounts.isEmpty() || isScrobbled || hasInheritedScrobblePending || isScrobbleInFlight) return
        isScrobbleInFlight = true
        val generation = songGeneration
        val timestamp = songStartedAtTimestamp
        launchScrobble(song, timestamp, "$timestamp:$generation:${clock()}", accounts) { completed ->
            synchronized(fadingOutLock) {
                if (generation == songGeneration) {
                    if (completed) isScrobbled = true
                    isScrobbleInFlight = false
                } else {
                    // A failed enqueue for a song now fading out stays eligible, so the tail can submit it again.
                    fadingOut?.takeIf { it.generation == generation }?.let { tail ->
                        if (completed) tail.settled = true
                        tail.inFlight = false
                    }
                }
            }
        }
    }

    internal fun scrobbleSessionIfThresholdReached(
        song: SongItem,
        session: DcScrobbleSession,
    ) {
        if (!reportingEnabled || session.songId != song.id || session.completed || session.pending) return
        if (session.accumulatedPlayedMs < (scrobbleThresholdMs(song) ?: return)) return
        val accounts = currentAccounts()
        if (accounts.isEmpty()) return
        val timestamp = session.startedAtTimestamp
        launchScrobble(song, timestamp, "$timestamp:${song.id}:${clock()}", accounts)
    }

    private fun SongItem.scrobbleArtist(): String =
        artists
            .firstOrNull()
            ?.name
            .orEmpty()

    private fun nowPlayingChanged(song: SongItem): Boolean =
        SongMetadataState.apply(song).let { it.title to it.scrobbleArtist() } != reportedNowPlaying

    private fun launchScrobble(
        playedSong: SongItem,
        timestamp: Long,
        submissionId: String,
        accounts: List<ScrobbleAccount>,
        onFinished: ((Boolean) -> Unit)? = null,
    ) {
        val reportingGeneration = reportingGeneration
        val song = SongMetadataState.apply(playedSong)
        val artist = song.scrobbleArtist()
        val track = song.title
        val album = song.album?.name
        val albumArtist = song.artists.firstOrNull()?.name
        val duration = song.duration

        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            var shouldMarkScrobbled = false
            var persisted = false
            try {
                val pending =
                    accounts.map { account ->
                        account to
                            PendingScrobble(
                                id = "${account.provider.name}:${account.account}:$submissionId",
                                provider = account.provider,
                                account = account.account,
                                track = track,
                                artist = artist,
                                album = album,
                                albumArtist = albumArtist,
                                duration = duration,
                                timestamp = timestamp,
                            )
                    }
                withContext(NonCancellable + persistenceDispatcher) {
                    ScrobbleSessions.enqueueIfCurrent(pending)
                }
                persisted = true
                submissionMutex.withLock {
                    pending.forEach { (account, entry) ->
                        if (!canReport(reportingGeneration)) return@withLock
                        val queued = withContext(persistenceDispatcher) { PendingScrobbleStore.get(entry.id) }
                        // Scrobbling or this service may be switched off while an earlier request runs; the play then stays queued.
                        if (queued != entry || account !in currentAccounts() || isHeldForExpiredSession(account)) return@forEach
                        Logger.i(REPORTING_TAG, "scrobble attempt provider=${account.provider} generation=$reportingGeneration")
                        val result = submit(account, artist, track, timestamp, album, albumArtist, duration)
                        Logger.i(
                            REPORTING_TAG,
                            "scrobble outcome=${if (result.isSuccess) "success" else "failure"} provider=${account.provider}",
                        )
                        withContext(NonCancellable + persistenceDispatcher) {
                            handleSubmissionResult(account, entry, result.exceptionOrNull())
                        }
                    }
                    shouldMarkScrobbled = true
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                shouldMarkScrobbled = persisted
            } finally {
                onFinished?.invoke(shouldMarkScrobbled)
            }
        }
    }

    private fun canReport(generation: Long): Boolean = reportingEnabled && generation == reportingGeneration

    private fun updateNowPlaying(
        playedSong: SongItem,
        onlyProvider: ScrobbleProvider? = null,
    ) {
        val song = SongMetadataState.apply(playedSong)
        val artist = song.scrobbleArtist()
        reportedNowPlaying = song.title to artist
        val reportingGeneration = reportingGeneration
        val generation = songGeneration
        val playedSeconds = totalPlayedMs / 1000
        currentAccounts(nowPlaying = true).filter { onlyProvider == null || it.provider == onlyProvider }.forEach { account ->
            scope.launch {
                if (!canReport(reportingGeneration)) return@launch
                Logger.i(REPORTING_TAG, "now-playing attempt provider=${account.provider} generation=$reportingGeneration")
                val result =
                    nowPlayingOverride?.invoke(account, song) ?: when (account.provider) {
                        ScrobbleProvider.LAST_FM -> {
                            LastFM.updateNowPlaying(
                                GlobalInnerTube.client,
                                artist,
                                song.title,
                                song.album?.name,
                                song.artists.firstOrNull()?.name,
                                song.duration,
                                account.credential,
                            )
                        }

                        ScrobbleProvider.LISTEN_BRAINZ -> {
                            ListenBrainz.updateNowPlaying(
                                GlobalInnerTube.client,
                                account.credential,
                                artist,
                                song.title,
                                song.album?.name,
                                song.duration,
                            )
                        }

                        ScrobbleProvider.SONOSPHERE -> {
                            ListenBrainz.updateNowPlaying(
                                GlobalInnerTube.client,
                                account.credential,
                                artist,
                                song.title,
                                song.album?.name,
                                song.duration,
                                ListenBrainz.SONOSPHERE_API_ROOT,
                            )
                        }

                        ScrobbleProvider.TEAL -> {
                            val session = account.tealSession ?: return@launch
                            TealFm.updateNowPlaying(
                                GlobalInnerTube.client,
                                session,
                                account.credential,
                                artist,
                                song.title,
                                song.album?.name,
                                song.duration,
                                song.duration?.minus(playedSeconds),
                                isCurrent = {
                                    canReport(reportingGeneration) &&
                                        generation == songGeneration &&
                                        account in currentAccounts(nowPlaying = true)
                                },
                            )
                        }
                    }
                Logger.i(
                    REPORTING_TAG,
                    "now-playing outcome=${if (result.isSuccess) "success" else "failure"} provider=${account.provider} generation=$reportingGeneration",
                )
                if (isExpiredLastFmSession(account, result.exceptionOrNull())) markLastFmSessionExpired(account)
            }
        }
    }

    private suspend fun submit(
        account: ScrobbleAccount,
        artist: String,
        track: String,
        timestamp: Long,
        album: String?,
        albumArtist: String?,
        duration: Long?,
    ): Result<Unit> =
        submitOverride?.invoke(account, artist, track, timestamp, album, albumArtist, duration) ?: when (account.provider) {
            ScrobbleProvider.LAST_FM -> {
                LastFM.scrobble(
                    GlobalInnerTube.client,
                    artist,
                    track,
                    timestamp,
                    album,
                    albumArtist,
                    duration,
                    account.credential,
                )
            }

            ScrobbleProvider.LISTEN_BRAINZ -> {
                ListenBrainz.scrobble(
                    GlobalInnerTube.client,
                    account.credential,
                    artist,
                    track,
                    timestamp,
                    album,
                    duration,
                )
            }

            ScrobbleProvider.SONOSPHERE -> {
                ListenBrainz.scrobble(
                    GlobalInnerTube.client,
                    account.credential,
                    artist,
                    track,
                    timestamp,
                    album,
                    duration,
                    ListenBrainz.SONOSPHERE_API_ROOT,
                )
            }

            ScrobbleProvider.TEAL -> {
                account.tealSession?.let { session ->
                    TealFm.scrobble(GlobalInnerTube.client, session, account.credential, artist, track, timestamp, album, duration)
                } ?: Result.failure<Unit>(ScrobbleApiException("teal.fm account is incomplete", ScrobbleFailureDisposition.AUTHENTICATION))
            }
        }

    private suspend fun handleSubmissionResult(
        account: ScrobbleAccount,
        pending: PendingScrobble,
        failure: Throwable?,
    ) {
        if (isExpiredLastFmSession(account, failure)) {
            markLastFmSessionExpired(account)
            return
        }
        val apiFailure = failure as? ScrobbleApiException
        if (failure == null || apiFailure?.disposition == ScrobbleFailureDisposition.AUTHENTICATION ||
            apiFailure?.disposition == ScrobbleFailureDisposition.PERMANENT
        ) {
            PendingScrobbleStore.remove(pending.id)
        } else {
            ScrobbleSessions.enqueueIfCurrent(
                account,
                pending.copy(attemptCount = 1, nextAttemptAtMs = nextAttemptAt(1, apiFailure?.retryAfterMs, pending.id.hashCode())),
            )
        }
    }

    private suspend fun retryPendingScrobbles() =
        withContext(persistenceDispatcher) {
            submissionMutex.withLock {
                if (!reportingEnabled || !PlaybackNetworkStateStore.current.connected || currentAccounts().isEmpty()) return@withLock
                val reportingGeneration = reportingGeneration
                val now = clock()
                val blockedProviders = mutableSetOf<ScrobbleProvider>()
                for (pending in PendingScrobbleStore.all()) {
                    if (pending.provider in blockedProviders || pending.nextAttemptAtMs > now) continue
                    val account = currentAccounts().firstOrNull { it.provider == pending.provider } ?: continue
                    if (account.account != pending.account || isHeldForExpiredSession(account)) continue
                    if (!canReport(reportingGeneration)) return@withLock
                    Logger.i(
                        REPORTING_TAG,
                        "retry attempt=${pending.attemptCount} provider=${pending.provider} generation=$reportingGeneration",
                    )
                    val result =
                        submit(
                            account,
                            pending.artist,
                            pending.track,
                            pending.timestamp,
                            pending.album,
                            pending.albumArtist,
                            pending.duration,
                        )
                    if (!canReport(reportingGeneration)) return@withLock
                    Logger.i(
                        REPORTING_TAG,
                        "retry outcome=${if (result.isSuccess) "success" else "failure"} attempt=${pending.attemptCount} " +
                            "provider=${pending.provider} generation=$reportingGeneration",
                    )
                    val failure = result.exceptionOrNull()
                    val apiFailure = failure as? ScrobbleApiException
                    when {
                        failure == null -> {
                            PendingScrobbleStore.remove(pending.id)
                            delay(1_000.milliseconds)
                        }

                        isExpiredLastFmSession(account, failure) -> {
                            markLastFmSessionExpired(account)
                            blockedProviders += pending.provider
                        }

                        apiFailure?.disposition == ScrobbleFailureDisposition.AUTHENTICATION -> {
                            PendingScrobbleStore.remove(pending.id)
                        }

                        apiFailure?.disposition == ScrobbleFailureDisposition.PERMANENT -> {
                            PendingScrobbleStore.remove(pending.id)
                        }

                        else -> {
                            val attempts = pending.attemptCount + 1
                            PendingScrobbleStore.replaceIfUnchanged(
                                pending,
                                pending.copy(
                                    attemptCount = attempts,
                                    nextAttemptAtMs = nextAttemptAt(attempts, apiFailure?.retryAfterMs, pending.id.hashCode()),
                                ),
                            )
                            blockedProviders += pending.provider
                        }
                    }
                }
            }
        }

    private fun currentAccounts(nowPlaying: Boolean = false): List<ScrobbleAccount> =
        accountsOverride?.invoke(nowPlaying) ?: buildList {
            if (!Settings.shared.scrobblingEnabled) return@buildList
            if (Settings.shared.lastFmEnabled &&
                Settings.shared.lastFmActivityEnabled &&
                (!nowPlaying || (Settings.shared.lastFmUseNowPlaying && !Settings.shared.lastFmSessionExpired))
            ) {
                ScrobbleSessions.current(ScrobbleProvider.LAST_FM)?.let(::add)
            }
            if (Settings.shared.listenBrainzEnabled && (!nowPlaying || Settings.shared.listenBrainzUseNowPlaying)) {
                ScrobbleSessions.current(ScrobbleProvider.LISTEN_BRAINZ)?.let(::add)
            }
            if (Settings.shared.sonosphereEnabled && (!nowPlaying || Settings.shared.sonosphereUseNowPlaying)) {
                ScrobbleSessions.current(ScrobbleProvider.SONOSPHERE)?.let(::add)
            }
            if (Settings.shared.tealEnabled && (!nowPlaying || Settings.shared.tealUseNowPlaying)) {
                ScrobbleSessions.current(ScrobbleProvider.TEAL)?.let(::add)
            }
        }

    private fun isHeldForExpiredSession(account: ScrobbleAccount): Boolean =
        account.provider == ScrobbleProvider.LAST_FM && Settings.shared.lastFmSessionExpired

    // Error 9 means the stored session no longer matches the API key; only signing in again fixes it.
    private fun isExpiredLastFmSession(
        account: ScrobbleAccount,
        failure: Throwable?,
    ): Boolean = account.provider == ScrobbleProvider.LAST_FM && (failure as? ScrobbleApiException)?.apiErrorCode == 9

    private fun markLastFmSessionExpired(account: ScrobbleAccount) = ScrobbleSessions.markLastFmSessionExpired(account)

    private fun nextAttemptAt(
        attempt: Int,
        retryAfterMs: Long?,
        seed: Int,
    ): Long {
        val exponent = (attempt - 1).coerceIn(0, 10)
        val backoff = (BASE_RETRY_MS * (1L shl exponent)).coerceAtMost(MAX_RETRY_MS)
        val jitter = (seed.toLong().and(0x7fffffffL) % 10_000L)
        return clock() + maxOf(backoff + jitter, retryAfterMs ?: 0L)
    }

    fun onPlayerStateChanged(
        isPlaying: Boolean,
        song: SongItem?,
        newPlayback: Boolean = false,
    ) {
        if (newPlayback && song != null && currentSong?.id == song.id) onSongStop()
        if (song == null) {
            onSongStop()
            return
        }
        if (isPlaying) {
            if (currentSong?.id != song.id) onSongStart(song) else onSongResume(song)
        } else {
            if (currentSong?.id == song.id) {
                currentSong = if (song.isLive) song else song.copy(duration = song.duration?.takeIf { it > 0L } ?: currentSong?.duration)
                onSongPause()
            } else {
                onSongStop()
            }
        }
    }

    private companion object {
        val monotonicOrigin = TimeSource.Monotonic.markNow()
        const val REPORTING_TAG = "ScrobbleReporting"
        const val BASE_RETRY_MS = 30_000L
        const val MAX_RETRY_MS = 6 * 60 * 60 * 1000L
    }
}
