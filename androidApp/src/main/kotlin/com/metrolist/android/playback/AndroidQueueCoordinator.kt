package com.metrolist.android.playback

import android.content.Context
import androidx.media3.common.Player
import com.metrolist.android.R
import com.metrolist.android.deviceconnect.AndroidDeviceConnect
import com.metrolist.android.listentogether.AndroidListenTogetherManager
import com.metrolist.android.models.PersistPlayerState
import com.metrolist.android.models.PersistRadioQueueChip
import com.metrolist.shared.api.PlaylistPage
import com.metrolist.shared.api.shouldLoadPlaylistPage
import com.metrolist.shared.cast.CastState
import com.metrolist.shared.cast.forQueueEntry
import com.metrolist.shared.deviceconnect.DcPlaybackAction
import com.metrolist.shared.deviceconnect.DcPlaybackCommand
import com.metrolist.shared.deviceconnect.DcRepeatMode
import com.metrolist.shared.model.QueuePlaylist
import com.metrolist.shared.model.RadioQueueChip
import com.metrolist.shared.model.RadioQueuePage
import com.metrolist.shared.model.RadioRecommendationHistory
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.buildRadioQueueRecommendations
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.model.isVideoSong
import com.metrolist.shared.model.selectRadioQueueChip
import com.metrolist.shared.playback.MusicQueue
import com.metrolist.shared.playback.MusicQueueSnapshot
import com.metrolist.shared.playback.PlaybackSeekSource
import com.metrolist.shared.playback.QUEUE_SOURCE_AUTO_MIX
import com.metrolist.shared.playback.QUEUE_SOURCE_RECOMMENDED
import com.metrolist.shared.playback.enqueueSongs
import com.metrolist.shared.playback.fromPlaylist
import com.metrolist.shared.playback.isAutoMixQueueSource
import com.metrolist.shared.playback.isRecommendationGeneratedQueueSource
import com.metrolist.shared.playback.isRecommendedQueueSource
import com.metrolist.shared.playback.notAlreadyPlayed
import com.metrolist.shared.playback.radioUpcoming
import com.metrolist.shared.playback.userQueuedIds
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import timber.log.Timber
import java.util.concurrent.atomic.AtomicInteger
import kotlin.time.Duration.Companion.milliseconds

internal class AndroidQueueCoordinator(
    private val context: Context,
    private val player: AndroidPlaybackPlayer,
    private val scope: CoroutineScope,
    private val _repeatMode: MutableStateFlow<Int>,
    private val _shuffleModeEnabled: MutableStateFlow<Boolean>,
    private val onSave: () -> Unit,
    private val onSessionReset: () -> Unit,
    private val onVideoSelected: (SongItem) -> Unit = {},
    private val castState: () -> CastState = { CastState() },
    private val onRemotePlay: () -> Unit = {},
) {
    companion object {
        private const val TAG = "MusicService"
        private const val MAX_RADIO_CONTINUATION_PAGES = 10
        private const val MAX_RADIO_BOOTSTRAP_ATTEMPTS = 3
        private const val RADIO_BOOTSTRAP_RETRY_DELAY_MS = 1_000L
    }

    lateinit var transitions: AndroidQueueTransitions
    val repeatMode: StateFlow<Int> = _repeatMode.asStateFlow()
    private val _isQueueLoading = MutableStateFlow(false)
    val isQueueLoading: StateFlow<Boolean> = _isQueueLoading.asStateFlow()
    private val queueLoadingOperations = AtomicInteger()
    private val _isPlaybackLoading = MutableStateFlow(false)
    val isPlaybackLoading: StateFlow<Boolean> = _isPlaybackLoading.asStateFlow()
    private val playbackLoadingOperations = AtomicInteger()

    private val queueTitleState = MutableStateFlow<String?>(null)
    val queueTitle: StateFlow<String?> = queueTitleState.asStateFlow()

    private val queueChipsState = MutableStateFlow<List<RadioQueueChip>>(emptyList())
    val queueChips: StateFlow<List<RadioQueueChip>> = queueChipsState.asStateFlow()

    var recommendationSeedSongId: String? = null
        private set
    private var radioQueueContinuation: String? = null
    private var radioQueueContinuationClassic: Boolean = Settings.shared.classicRecommendations
    private var pendingRadioExtension: Pair<RadioQueuePage, Boolean>? = null
    private var radioQueueExplicitFeed = false
    private var radioQueuePlaylistId: String? = null
    private var radioQueueParams: String? = null
    private var isRadioQueue = false

    private val explicitRadioQueueState = MutableStateFlow(false)
    val explicitRadioQueue: StateFlow<Boolean> = explicitRadioQueueState.asStateFlow()
    private val queuedSongIds = linkedSetOf<String>()
    private val recommendationHistory = RadioRecommendationHistory()
    private val queueSessionLock = Any()

    @Volatile
    var isFiniteQueue = false
        private set
    private var recommendationRequestGeneration = 0L
    var recommendationBootstrapJob: Job? = null
        private set
    private var radioAfterCurrentJob: Job? = null
    private var radioQueueBaseline: List<String>? = null

    // Replacements that keep the queue session, so a fetch started before one cannot land after it.
    private var keptSessionReplacements = 0

    @Volatile private var pendingRadioBootstrapSeedId: String? = null
    private var autoLoadMoreJob: Job? = null

    /** The playlist this queue started from when it was played in the playlist's own order; see [isMixingTransition]. */
    var mixingOrigin: String?
        get() = player.mixingOrigin
        private set(value) {
            player.mixingOrigin = value
        }
    private val _playlistPage = MutableStateFlow<PlaylistPage?>(null)
    val playlistPageState = _playlistPage.asStateFlow()
    var playlistPage: PlaylistPage?
        get() = _playlistPage.value
        private set(value) {
            _playlistPage.value = value
        }
    private var playlistPageJob: Job? = null
    private var continuationPlaylist: QueuePlaylist? = null
    private var playlistSkipJob: Job? = null
    private var playlistSkipEntryKey: Long? = null
    private var lastAutoLoadedSongId: String? = null

    @Volatile
    var queueSessionId = 0L
        private set
    private val pendingRestorePosition = PendingQueueRestorePosition()
    private var remoteLoadGeneration = 0L

    @Volatile
    var recommendationLockedSessionId: Long? = null

    @Volatile
    private var radioSeedLockedSessionId: Long? = null
    val recommendationsLocked: Boolean get() = recommendationLockedSessionId == queueSessionId

    fun lockRecommendationsForSelectedSong() {
        synchronized(queueSessionLock) {
            recommendationLockedSessionId = queueSessionId
        }
    }

    fun lockRecommendationsForRadioSeed() {
        synchronized(queueSessionLock) {
            radioSeedLockedSessionId = queueSessionId
        }
    }

    fun applyRemoteRecommendationLock(locked: Boolean) {
        val wasLocked =
            synchronized(queueSessionLock) {
                val wasLocked = recommendationLockedSessionId == queueSessionId
                recommendationLockedSessionId = queueSessionId.takeIf { locked }
                wasLocked
            }
        if (wasLocked && !locked && !AndroidDeviceConnect.manager.remote.isFollowing) rearmAutoLoadMore()
    }

    fun rearmAutoLoadMore() {
        lastAutoLoadedSongId = null
        scheduleAutoLoadMore(currentAutoLoadMoreTrigger())
    }

    private fun currentAutoLoadMoreTrigger(sessionId: Long = queueSessionId): AutoLoadMoreTrigger {
        val currentIndex = player.currentMediaItemIndex.value
        val queue = player.songQueue.value
        return AutoLoadMoreTrigger(
            sessionId = sessionId,
            currentIndex = currentIndex,
            queueSize = queue.size,
            currentSongId = queue.getOrNull(currentIndex)?.id,
            shouldLoadMore =
                shouldAutoLoadMore(
                    currentIndex = currentIndex,
                    queue = queue,
                    autoLoadMore = Settings.shared.autoLoadMore,
                    repeatMode = repeatMode.value,
                ),
        )
    }

    fun releaseRadioSeedLock(
        sessionId: Long? = null,
        rearmAutoLoad: Boolean = true,
    ) {
        val releasedSessionId =
            synchronized(queueSessionLock) {
                val lockedSessionId = radioSeedLockedSessionId
                if (lockedSessionId != null && (sessionId == null || lockedSessionId == sessionId)) {
                    radioSeedLockedSessionId = null
                    lockedSessionId
                } else {
                    null
                }
            } ?: return
        onSave()
        if (!rearmAutoLoad || releasedSessionId != queueSessionId) return
        lastAutoLoadedSongId = null
        scheduleAutoLoadMore(currentAutoLoadMoreTrigger(releasedSessionId))
    }

    fun releaseRadioSeedLockKeepingSeed() {
        val lockedSessionId =
            synchronized(queueSessionLock) {
                val locked = radioSeedLockedSessionId
                if (locked == queueSessionId) {
                    recommendationSeedSongId?.let { seed ->
                        pendingRadioBootstrapSeedId = seed
                        isRadioQueue = true
                        explicitRadioQueueState.value = true
                        isFiniteQueue = false
                        _repeatMode.value = Player.REPEAT_MODE_OFF
                    }
                }
                locked
            }
        if (lockedSessionId != null) releaseRadioSeedLock(lockedSessionId)
    }

    fun clearPendingRadioBootstrapSeed() {
        synchronized(queueSessionLock) { pendingRadioBootstrapSeedId = null }
    }

    fun saveShuffleMode() {
        val queue = player.queueSnapshots.value
        if (queue.displayedItems.isNotEmpty()) Settings.shared.shuffleEnabled = queue.isShuffled
    }

    fun restoreShuffleMode() {
        _shuffleModeEnabled.value =
            restoredShuffleMode(Settings.shared.shuffleEnabled, Settings.shared.rememberShuffleAndRepeat)
    }

    fun buildPersistPlayerState(): PersistPlayerState? {
        if (!Settings.shared.persistentQueue) return null
        val queue = player.queueSnapshots.value
        if (queue.displayedItems.isEmpty()) return null
        val currentIndex = queue.currentIndex.coerceIn(queue.displayedItems.indices)
        val persistedQueue = queue.copy(currentIndex = currentIndex)
        val radioSeedPending = radioSeedLockedSessionId == queueSessionId

        val remote = castState().takeIf { it.isConnected }?.forQueueEntry(player.queueState.value)
        val playing = remote?.isPlaying ?: player.isPlaying.value
        return PersistPlayerState(
            playWhenReady = playing,
            currentMediaItemIndex = currentIndex,
            currentPosition = remote?.positionMs ?: player.getRealtimePositionMs(),
            queueSnapshot = persistedQueue,
            playbackState = if (playing) 3 else 1,
            repeatMode = if (radioSeedPending) Player.REPEAT_MODE_OFF else repeatMode.value,
            shuffleModeEnabled = persistedQueue.isShuffled,
            volume = 1.0f,
            queueTitle = queueTitleState.value,
            radioQueueSeedSongId = recommendationSeedSongId,
            radioQueueFinite = !radioSeedPending && isFiniteQueue,
            radioQueue = isRadioQueue || radioSeedPending,
            explicitRadioQueue = explicitRadioQueueState.value || radioSeedPending,
            radioQueueBootstrapPending = pendingRadioBootstrapSeedId != null || radioSeedPending,
            queueSessionId = queueSessionId.takeIf { isRadioQueue || radioSeedPending },
            radioQueueChips =
                queueChipsState.value.map { chip ->
                    PersistRadioQueueChip(chip.id, chip.title, chip.playlistId, chip.params, chip.isSelected)
                },
            radioQueueSelectedChipId =
                queueChipsState.value
                    .firstOrNull { it.isSelected }
                    ?.id,
            radioQueueContinuation = radioQueueContinuation,
            radioQueuePlaylistId = radioQueuePlaylistId,
            radioQueueParams = radioQueueParams,
            radioQueueExplicitFeed = radioQueueExplicitFeed,
            recommendationLocked = recommendationsLocked,
            mixingOrigin = mixingOrigin?.takeUnless { persistedQueue.isShuffled },
        )
    }

    fun restorePersistedQueue(
        state: PersistPlayerState,
        restoredQueue: MusicQueueSnapshot,
        expectedQueueSessionId: Long,
        restoreModes: Boolean,
    ): Boolean =
        synchronized(queueSessionLock) {
            if (queueSessionId != expectedQueueSessionId || player.songQueue.value.isNotEmpty()) return@synchronized false
            val restoredSongs = restoredQueue.displayedItems
            val restoredSeed =
                restoredQueue.originalItems.firstOrNull { !it.queueSourceTitle.isRecommendationGeneratedQueueSource() }
                    ?: restoredSongs.getOrNull(restoredQueue.currentIndex)
            val restoredMix = restoredQueue.originalItems.any { it.queueSourceTitle.isAutoMixQueueSource() }
            resetQueueSession(
                seedSongId = state.radioQueueSeedSongId ?: restoredSeed?.id,
                queueTitle =
                    state.queueTitle
                        ?: restoredSeed?.title?.takeIf { restoredMix }?.let { context.getString(R.string.song_mix_title, it) },
                finite = state.radioQueueFinite ?: !restoredMix,
                sessionId = state.queueSessionId,
            )
            // Restoring without remembered shuffle can retain a shuffled prefix in the new order.
            mixingOrigin = state.mixingOrigin?.takeUnless { state.queueSnapshot?.isShuffled ?: state.shuffleModeEnabled }
            val restoredPosition = state.currentPosition
            recommendationLockedSessionId = queueSessionId.takeIf { state.recommendationLocked }
            isRadioQueue = state.radioQueue || restoredMix
            explicitRadioQueueState.value = state.explicitRadioQueue ?: false
            if (
                state.radioQueueBootstrapPending &&
                recommendationSeedSongId != null &&
                restoredQueue.originalItems.none { it.queueSourceTitle.isRecommendationGeneratedQueueSource() }
            ) {
                pendingRadioBootstrapSeedId = recommendationSeedSongId
            }
            radioQueueContinuation = null
            // A persisted continuation's recommendations mode is not stored, so after a
            // restart its mode is unknown: discard it and let autoplay fetch a fresh page.
            radioQueuePlaylistId = state.radioQueuePlaylistId
            radioQueueParams = state.radioQueueParams
            radioQueueExplicitFeed = state.radioQueueExplicitFeed ?: (
                radioQueueParams != null ||
                    radioQueuePlaylistId?.let { it != "RDAMVM$recommendationSeedSongId" } == true
            )
            queueChipsState.value =
                state.radioQueueChips.map { chip ->
                    RadioQueueChip(
                        chip.id,
                        chip.title,
                        chip.playlistId,
                        chip.params,
                        state.radioQueueSelectedChipId?.let { it == chip.id } ?: chip.isSelected,
                    )
                }
            queuedSongIds.addAll(restoredSongs.map(SongItem::id))
            player.setQueue(
                songs = restoredSongs,
                startIndex = restoredQueue.currentIndex,
                startPlaying = false,
            )
            player.restoreQueue(restoredQueue)
            pendingRestorePosition.restore(currentQueueEntryKey(), restoredPosition)
            _shuffleModeEnabled.value = player.isShuffleEnabled
            _repeatMode.value = if (restoreModes) state.repeatMode else Player.REPEAT_MODE_OFF
            player.seekTo(restoredPosition, PlaybackSeekSource("queue_restore", mapOf("reason" to "saved_queue")))
            true
        }

    fun takeRestorePosition(requestedPositionMs: Long): Long = pendingRestorePosition.take(currentQueueEntryKey(), requestedPositionMs)

    private fun currentQueueEntryKey(): Long? = player.queueState.value.let { it.entries.getOrNull(it.currentIndex)?.key }

    fun setTitle(title: String?) {
        queueTitleState.value = title
    }

    fun resetQueueSession(
        seedSongId: String? = null,
        queueTitle: String? = null,
        finite: Boolean = false,
        sessionId: Long? = null,
    ) {
        if (sessionId == null) {
            pendingRestorePosition.clear()
            Settings.shared.pendingContinuePlayback = false
        }
        recommendationBootstrapJob?.cancel()
        recommendationBootstrapJob = null
        pendingRadioBootstrapSeedId = null
        playlistSkipJob?.cancel()
        playlistSkipJob = null
        playlistSkipEntryKey = null
        playlistPageJob?.cancel()
        playlistPageJob = null
        playlistPage = null
        mixingOrigin = null
        continuationPlaylist = null
        autoLoadMoreJob?.cancel()
        autoLoadMoreJob = null
        lastAutoLoadedSongId = null
        transitions.cancelAndroidCrossfade()
        transitions.cancelNextTrackPreload()
        transitions.cancelSongCache()
        queueSessionId = sessionId ?: (queueSessionId + 1)
        recommendationRequestGeneration++
        recommendationSeedSongId = seedSongId
        // Discord shows a radio queue's title, so clear the flag before another queue's title replaces it.
        explicitRadioQueueState.value = false
        queueTitleState.value = queueTitle
        queueChipsState.value = emptyList()
        isFiniteQueue = finite
        isRadioQueue = false
        radioQueueContinuation = null
        pendingRadioExtension = null
        radioQueueExplicitFeed = false
        radioQueuePlaylistId = null
        radioQueueParams = null
        queuedSongIds.clear()
        seedSongId?.let { queuedSongIds.add(it) }
        onSessionReset()
    }

    fun setExplicitRadioQueue(explicitRadio: Boolean) {
        synchronized(queueSessionLock) {
            isRadioQueue = explicitRadio
            explicitRadioQueueState.value = explicitRadio
        }
    }

    fun setFiniteQueue(finite: Boolean) {
        synchronized(queueSessionLock) {
            isFiniteQueue = finite
        }
    }

    fun synchronizeMediaSessionQueue(replacesQueue: Boolean) {
        val songs = player.songQueue.value
        synchronized(queueSessionLock) {
            if (replacesQueue || songs.isEmpty()) {
                resetQueueSession(
                    seedSongId = songs.getOrNull(player.currentMediaItemIndex.value)?.id,
                    finite = true,
                )
            }
            queuedSongIds.clear()
            queuedSongIds.addAll(songs.map(SongItem::id))
        }
        onSave()
    }

    fun replaceQueueSession(
        songs: List<SongItem>,
        startIndex: Int,
        queueTitle: String?,
        finite: Boolean,
        playlistPage: PlaylistPage? = null,
        radioQueue: Boolean = false,
        keepSession: Boolean = false,
        replacement: () -> Unit,
    ) {
        val seed = songs.getOrNull(startIndex) ?: return
        synchronized(queueSessionLock) {
            resetQueueSession(seed.id, queueTitle, finite, sessionId = queueSessionId.takeIf { keepSession })
            if (keepSession) {
                keptSessionReplacements++
                recommendationLockedSessionId = null
                radioSeedLockedSessionId = null
            }
            isRadioQueue = radioQueue
            explicitRadioQueueState.value = radioQueue
            this.playlistPage = playlistPage
            continuationPlaylist = seed.queuePlaylist
            queuedSongIds.addAll(songs.map(SongItem::id))
            replacement()
        }
        onSave()
    }

    fun playQueue(
        songs: List<SongItem>,
        startIndex: Int = 0,
        queueTitle: String? = null,
        finite: Boolean? = null,
        fromRemote: Boolean = false,
        shuffleModeEnabled: Boolean? = null,
        playlistPage: PlaylistPage? = null,
        songsOnly: Boolean = false,
        startPositionMs: Long = 0L,
        startPlaying: Boolean = true,
        startVideo: Boolean = false,
        radioQueue: Boolean = false,
        castAutoplay: Boolean? = null,
        mixingOrigin: String? = null,
    ) {
        val (playableSongs, adjustedStartIndex) =
            filteredQueueSelection(songs, startIndex, queueBlockFilter()) ?: return
        val shuffleEnabled =
            newQueueShuffleEnabled(
                requestedShuffle = shuffleModeEnabled,
                currentShuffle = if (player.songQueue.value.isEmpty()) _shuffleModeEnabled.value else player.isShuffleEnabled,
                persistentShuffle = Settings.shared.persistentShuffleAcrossQueues,
            )
        if (!fromRemote &&
            AndroidDeviceConnect.intercept(
                DcPlaybackCommand(
                    DcPlaybackAction.REPLACE_QUEUE,
                    songs = playableSongs,
                    index = adjustedStartIndex,
                    title = queueTitle,
                    finite = finite ?: true,
                    explicitRadioQueue = radioQueue,
                    enabled = shuffleEnabled,
                    preserveHistory = false,
                    positionMs = startPositionMs,
                ),
            )
        ) {
            return
        }
        replaceQueueSession(playableSongs, adjustedStartIndex, queueTitle, finite ?: true, playlistPage, radioQueue) {
            if (startVideo && !fromRemote) onVideoSelected(playableSongs[adjustedStartIndex])
            this.mixingOrigin = mixingOrigin
            player.setQueue(
                songs = playableSongs,
                startIndex = adjustedStartIndex,
                startPlaying = startPlaying,
                preparePlayback = true,
                startPositionMs = startPositionMs,
                recommendationsSongsOnly = songsOnly,
                castAutoplay = castAutoplay,
            )
            if (shuffleEnabled) player.toggleShuffle(preserveHistory = false)
            _shuffleModeEnabled.value = player.isShuffleEnabled
        }
    }

    suspend fun playQueueFromRemote(
        songs: List<SongItem>,
        startIndex: Int,
        title: String?,
        prepare: suspend (SongItem, () -> Boolean) -> Boolean,
    ): Boolean {
        val (playableSongs, adjustedStartIndex) =
            filteredQueueSelection(songs, startIndex, queueBlockFilter()) ?: return false
        val generation = ++remoteLoadGeneration
        val sessionId = queueSessionId
        val context = currentCoroutineContext()
        val isCurrent = { context.isActive && generation == remoteLoadGeneration && sessionId == queueSessionId }
        return withQueueLoading(isPlaybackLoading = true) {
            if (!prepare(playableSongs[adjustedStartIndex], isCurrent) || !isCurrent()) return@withQueueLoading false
            val shuffleEnabled =
                newQueueShuffleEnabled(
                    requestedShuffle = null,
                    currentShuffle = if (player.songQueue.value.isEmpty()) _shuffleModeEnabled.value else player.isShuffleEnabled,
                    persistentShuffle = Settings.shared.persistentShuffleAcrossQueues,
                )
            val preparedSongs = playableSongs.toMutableList()
            player.currentSong.value?.let {
                preparedSongs[adjustedStartIndex] = it
            }
            val preparedQueue =
                MusicQueue().apply {
                    setQueue(preparedSongs, adjustedStartIndex)
                    if (shuffleEnabled) toggleShuffle(preserveHistory = false, legacyShuffle = Settings.shared.useLegacyShuffle)
                }
            replaceQueueSession(preparedSongs, adjustedStartIndex, title, finite = true) {
                player.restoreQueue(preparedQueue.snapshot())
                _shuffleModeEnabled.value = player.isShuffleEnabled
            }
            true
        }
    }

    fun extendPlaylistBeforeSkip(resumePlayback: Boolean? = null): Boolean {
        if (!PlaybackNetworkStateStore.current.connected) return false
        if (playlistPage?.hasMore != true || player.currentMediaItemIndex.value < player.songQueue.value.lastIndex) return false
        val entryKey = player.queueState.value.let { it.entries.getOrNull(it.currentIndex)?.key }
        if (playlistSkipJob?.isActive == true && playlistSkipEntryKey == entryKey) return true
        playlistSkipJob?.cancel()
        playlistSkipEntryKey = entryKey
        val sessionId = queueSessionId
        schedulePlaylistPage()
        playlistSkipJob =
            scope.launch {
                playlistPageJob?.join()
                if (sessionId == queueSessionId &&
                    player.queueState.value.let { it.entries.getOrNull(it.currentIndex)?.key } == entryKey &&
                    player.currentMediaItemIndex.value < player.songQueue.value.lastIndex
                ) {
                    player.skipToNext(resumePlayback ?: player.wantsPlayback)
                }
            }
        return true
    }

    private fun appendPlaylistSongs(songs: List<SongItem>) {
        // Playlist pages load on their own, so they move the baseline unless the queue was already edited.
        val unedited = radioQueueBaseline == queuedByUser()
        player.appendPlaylistSongs(songs)
        if (unedited) radioQueueBaseline = queuedByUser()
        queuedSongIds.addAll(songs.map(SongItem::id))
        onSave()
    }

    fun schedulePlaylistPage() {
        if (!PlaybackNetworkStateStore.current.connected) return
        if (playlistPageJob?.isActive == true || playlistPage?.hasMore != true) return
        val sessionId = queueSessionId
        playlistPageJob =
            scope.launch {
                try {
                    do {
                        val previous = playlistPage ?: break
                        val next =
                            withContext(Dispatchers.IO) {
                                GlobalYouTubeRepository.instance.continuePlaylistPage(previous, applyContentFilters = false)
                            }
                        if (!PlaybackNetworkStateStore.current.connected || sessionId != queueSessionId ||
                            AndroidListenTogetherManager.isGuestPlaybackLocked ||
                            AndroidDeviceConnect.manager.remote.isFollowing
                        ) {
                            return@launch
                        }
                        playlistPage = next
                        val additions = playableQueueSongs(next.songs.drop(previous.songs.size))
                        appendPlaylistSongs(additions.fromPlaylist(continuationPlaylist))
                    } while (playlistPage?.hasMore == true &&
                        // Shuffle can only mix songs that are already loaded, so it loads the whole playlist.
                        (player.isShuffleEnabled || shouldLoadPlaylistPage(player.currentMediaItemIndex.value, player.songQueue.value.size))
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.tag(TAG).w("Playlist page failed type=%s", e::class.simpleName)
                }
            }
    }

    fun playMix(
        seed: SongItem,
        startPlaying: Boolean,
        remoteRepeatMode: DcRepeatMode? = null,
    ) {
        if (seed.isUnavailable || BlockedContent.isBlocked(seed) || SoundProof.matches(seed)) return
        val title = context.getString(R.string.song_mix_title, seed.title)
        val current = player.currentSong.value?.takeIf { it.id == seed.id }
        val remote =
            castState()
                .takeIf { it.isConnected && it.queueEntry != null }
                ?.forQueueEntry(player.queueState.value)
        if (AndroidDeviceConnect.intercept(
                DcPlaybackCommand(
                    DcPlaybackAction.REPLACE_QUEUE,
                    songs = listOf(seed),
                    index = 0,
                    title = title,
                    finite = false,
                    explicitRadioQueue = true,
                    positionMs = if (current != null) remote?.positionMs ?: player.getRealtimePositionMs() else 0L,
                    preserveCurrentTrack = true,
                    repeatMode = remoteRepeatMode,
                ),
            )
        ) {
            // REPLACE_QUEUE may force playing=true; make the requested state explicit.
            AndroidDeviceConnect.intercept(DcPlaybackCommand(if (startPlaying) DcPlaybackAction.PLAY else DcPlaybackAction.PAUSE))
            if (remoteRepeatMode != null) {
                AndroidDeviceConnect.intercept(DcPlaybackCommand(DcPlaybackAction.REPEAT, repeatMode = remoteRepeatMode))
            }
            return
        }
        val preserveCurrent = current != null && (remote != null || player.isReady) && !player.playbackTransitionPending.value
        if (preserveCurrent) {
            replaceQueueSession(listOf(requireNotNull(current)), 0, title, finite = false, radioQueue = true) {
                if (remote != null) {
                    val state = player.queueState.value
                    player.removeQueueItems(state.entries.indices.filterTo(mutableSetOf()) { it != state.currentIndex })
                    if (!Settings.shared.persistentShuffleAcrossQueues && player.isShuffleEnabled) player.toggleShuffle()
                    if (startPlaying && !remote.isPlaying) onRemotePlay()
                } else {
                    val queue = MusicQueue().apply { setQueue(listOf(current)) }
                    if (Settings.shared.persistentShuffleAcrossQueues &&
                        player.isShuffleEnabled
                    ) {
                        queue.toggleShuffle(legacyShuffle = Settings.shared.useLegacyShuffle)
                    }
                    player.restoreQueue(queue.snapshot())
                    if (startPlaying && !castState().isConnected && !player.wantsPlayback) player.resume()
                }
                _shuffleModeEnabled.value = player.isShuffleEnabled
            }
        } else {
            playQueue(
                songs = listOf(seed),
                queueTitle = title,
                finite = false,
                fromRemote = true,
                startPlaying = startPlaying,
                radioQueue = true,
            )
        }
        radioQueuePlaylistId = "RDAMVM${seed.id}"
        radioQueueParams = null
        bootstrapRecommendations(seed.id, allowRepeatMode = true)
        onSave()
    }

    fun startRadioAfterCurrent(seed: SongItem) {
        if (isSongBlocked(seed)) return
        val generation = PlaybackSelections.current
        val sessionId = queueSessionId
        radioQueueBaseline = queuedByUser()
        val occurrence = currentOccurrence()
        radioAfterCurrentJob?.cancel()
        radioAfterCurrentJob =
            scope.launch {
                val upcoming = withContext(Dispatchers.IO) { radioUpcoming(seed).songs }
                if (radioQueueBaseline == queuedByUser() && occurrence == currentOccurrence() &&
                    generation == PlaybackSelections.current && sessionId == queueSessionId
                ) {
                    queueRadioAfterCurrent(seed, upcoming)
                }
            }
    }

    // Not the entry key: applying a remote state numbers the entries again.
    private fun currentOccurrence(): Pair<Int, String?> =
        player.queueState.value.let {
            it.currentIndex to
                it.entries
                    .getOrNull(it.currentIndex)
                    ?.song
                    ?.id
        }

    private fun queuedByUser(): List<String> =
        player.queueState.value.entries
            .map { it.song }
            .userQueuedIds()

    private fun queueRadioAfterCurrent(
        seed: SongItem,
        upcoming: List<SongItem>,
    ) {
        if (AndroidListenTogetherManager.isGuestPlaybackLocked) return
        val state = player.queueState.value
        val current = state.entries.getOrNull(state.currentIndex)?.song ?: return
        val history = state.entries.take(state.currentIndex + 1).map { it.song }
        val songs = upcoming.notAlreadyPlayed(history).filterNot(::isSongBlocked)
        if (songs.isEmpty()) return
        val title = context.getString(R.string.song_mix_title, seed.title)
        if (AndroidDeviceConnect.intercept(
                DcPlaybackCommand(
                    DcPlaybackAction.REPLACE_QUEUE,
                    songs = history + songs,
                    index = state.currentIndex,
                    title = title,
                    finite = false,
                    preserveCurrentTrack = true,
                    // The target rejects this if it has moved on, instead of going back to the old song.
                    expectedTrackRevision = AndroidDeviceConnect.manager.remote.trackRevision,
                    radioSeedId = seed.id,
                ),
                expectedQueue = player.queueSnapshot(),
                // Queueing must not move playback to the default device.
                requireActiveSession = true,
            )
        ) {
            return
        }
        // The session stays, so a current song that is still loading is not dropped.
        replaceQueueSession(history + songs, history.size, title, finite = false, radioQueue = true, keepSession = true) {
            player.mixingOrigin = null
            player.replaceUpcomingQueue(songs)
        }
        radioQueuePlaylistId = "RDAMVM${seed.id}"
        radioQueueParams = null
        bootstrapRecommendations(seed.id, allowRepeatMode = true)
    }

    // A single song starts its own radio so repeat mode or the similar-songs setting cannot leave it alone in the queue.
    fun playSongRadio(
        song: SongItem,
        startPositionMs: Long,
        startPlaying: Boolean,
        startVideo: Boolean,
    ) {
        val previousSessionId = queueSessionId
        playQueue(
            songs = listOf(song),
            finite = false,
            startPositionMs = startPositionMs,
            startPlaying = startPlaying,
            startVideo = startVideo,
            radioQueue = true,
        )
        if (queueSessionId == previousSessionId) return
        radioQueuePlaylistId = "RDAMVM${song.id}"
        radioQueueParams = null
        bootstrapRecommendations(song.id, allowRepeatMode = true)
        onSave()
    }

    fun updatePendingRestorePosition(position: Long) {
        pendingRestorePosition.update(currentQueueEntryKey(), position)
    }

    fun bootstrapRecommendations(
        seedSongId: String,
        allowRepeatMode: Boolean = explicitRadioQueueState.value,
    ) {
        if (explicitRadioQueueState.value) pendingRadioBootstrapSeedId = seedSongId
        if (!PlaybackNetworkStateStore.current.connected) return
        if (!canBootstrapRecommendations()) return
        if (AndroidDeviceConnect.manager.remote.isFollowing || AndroidListenTogetherManager.isGuestPlaybackLocked) return
        val sessionId = queueSessionId
        val requestGeneration = ++recommendationRequestGeneration
        recommendationBootstrapJob?.cancel()
        recommendationBootstrapJob =
            scope
                .launch {
                    repeat(MAX_RADIO_BOOTSTRAP_ATTEMPTS) { attempt ->
                        val requestClassic = Settings.shared.classicRecommendations
                        try {
                            bootstrapRadioQueue(
                                loadPage = { continuation ->
                                    withQueueLoading {
                                        withContext(Dispatchers.IO) {
                                            if (continuation == null) {
                                                startCurrentRadioPage(seedSongId)
                                            } else {
                                                GlobalYouTubeRepository.instance.continueRadioQueue(continuation)
                                            }
                                        }
                                    }
                                },
                                isCurrent = {
                                    isCurrentRecommendationRequest(
                                        sessionId,
                                        requestGeneration,
                                        queueSessionId,
                                        recommendationRequestGeneration,
                                    ) && PlaybackNetworkStateStore.current.connected &&
                                        (allowRepeatMode || repeatMode.value == Player.REPEAT_MODE_OFF) &&
                                        canBootstrapRecommendations() &&
                                        !AndroidDeviceConnect.manager.remote.isFollowing &&
                                        !AndroidListenTogetherManager.isGuestPlaybackLocked
                                },
                                nextContinuation = { currentModeContinuation() },
                                applyPage = { page, initial ->
                                    applyMixPage(
                                        firstPage = page,
                                        expectedSessionId = sessionId,
                                        expectedRequestGeneration = requestGeneration,
                                        requestClassic = requestClassic,
                                        replaceGeneratedSongs = false,
                                        generatedQueueSourceTitle = if (initial) QUEUE_SOURCE_AUTO_MIX else QUEUE_SOURCE_RECOMMENDED,
                                        playlistId = radioQueuePlaylistId ?: "RDAMVM$seedSongId",
                                        params = radioQueueParams,
                                        allowRepeatMode = allowRepeatMode,
                                    )
                                },
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            Timber.tag(TAG).e("Failed to load Mix recommendations type=%s", e::class.simpleName)
                        }

                        if (!explicitRadioQueueState.value || pendingRadioBootstrapSeedId != seedSongId) return@launch
                        if (attempt == MAX_RADIO_BOOTSTRAP_ATTEMPTS - 1) return@launch

                        if (!PlaybackNetworkStateStore.current.connected ||
                            !canBootstrapRecommendations() ||
                            (!allowRepeatMode && repeatMode.value != Player.REPEAT_MODE_OFF) ||
                            AndroidDeviceConnect.manager.remote.isFollowing ||
                            AndroidListenTogetherManager.isGuestPlaybackLocked
                        ) {
                            return@launch
                        }

                        delay((RADIO_BOOTSTRAP_RETRY_DELAY_MS * (attempt + 1)).milliseconds)
                    }
                }
    }

    fun retryPendingRadioBootstrap() {
        val seed = pendingRadioBootstrapSeedId ?: return
        if (recommendationBootstrapJob?.isActive == true) return
        bootstrapRecommendations(seed)
    }

    // Continuations belong to the recommendations mode that fetched them.
    private suspend fun startCurrentRadioPage(seedSongId: String): RadioQueuePage =
        if (radioQueueExplicitFeed) {
            GlobalYouTubeRepository.instance.startRadioQueue(seedSongId, playlistId = radioQueuePlaylistId, params = radioQueueParams)
        } else {
            GlobalYouTubeRepository.instance.startRadioQueue(seedSongId)
        }

    private fun currentModeContinuation(): String? =
        radioQueueContinuation.takeIf {
            radioQueueExplicitFeed || radioQueueContinuationClassic == Settings.shared.classicRecommendations
        }

    private suspend fun freshRadioPage(
        page: RadioQueuePage,
        replaceGeneratedSongs: Boolean = false,
        isCurrent: () -> Boolean,
        requestClassic: Boolean = Settings.shared.classicRecommendations,
    ): RadioQueuePage? =
        recommendationHistory.select(
            firstPage = page,
            classic = requestClassic,
            filter = { songs ->
                val currentIndex = player.currentMediaItemIndex.value
                val retainedIds =
                    player.songQueue.value
                        .filterIndexed { index, song ->
                            !replaceGeneratedSongs || index == currentIndex || !song.queueSourceTitle.isRecommendationGeneratedQueueSource()
                        }.mapTo(mutableSetOf(), SongItem::id)
                songs.filter { song ->
                    song.id !in retainedIds && !isSongBlocked(song) &&
                        (!player.queueSnapshots.value.recommendationsSongsOnly || (!song.isVideoSong && !song.isPodcast))
                }
            },
            isCurrent = isCurrent,
            loadMore = { token ->
                withQueueLoading {
                    withContext(Dispatchers.IO) { GlobalYouTubeRepository.instance.continueRadioQueue(token) }
                }
            },
        )

    private fun canBootstrapRecommendations(): Boolean =
        recommendationLockedSessionId != queueSessionId &&
            radioSeedLockedSessionId != queueSessionId &&
            shouldBootstrapQueueRecommendations(isFiniteQueue, Settings.shared.autoLoadMore, playlistPage?.hasMore == true)

    fun selectQueueChip(chipId: String) {
        if (AndroidDeviceConnect.manager.remote.isFollowing || AndroidListenTogetherManager.isGuestPlaybackLocked) return
        val chip = queueChipsState.value.firstOrNull { it.id == chipId } ?: return
        if (chip.isSelected) return
        val currentSong = player.currentSong.value ?: return
        val sessionId = queueSessionId
        val requestGeneration = ++recommendationRequestGeneration
        val requestClassic = Settings.shared.classicRecommendations
        recommendationBootstrapJob?.cancel()
        recommendationBootstrapJob =
            scope.launch {
                try {
                    val page =
                        withQueueLoading {
                            withContext(Dispatchers.IO) {
                                GlobalYouTubeRepository.instance.startRadioQueue(
                                    videoId = recommendationSeedSongId ?: currentSong.id,
                                    playlistId = chip.playlistId,
                                    params = chip.params,
                                )
                            }
                        }
                    applyMixPage(
                        firstPage = page,
                        expectedSessionId = sessionId,
                        expectedRequestGeneration = requestGeneration,
                        requestClassic = requestClassic,
                        replaceGeneratedSongs = true,
                        generatedQueueSourceTitle = QUEUE_SOURCE_AUTO_MIX,
                        selectedChipId = chip.id,
                        playlistId = chip.playlistId,
                        params = chip.params,
                        allowRepeatMode = explicitRadioQueueState.value,
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.tag(TAG).e("Failed to switch Mix recommendations type=%s", e::class.simpleName)
                }
            }
    }

    private suspend fun applyMixPage(
        firstPage: RadioQueuePage,
        expectedSessionId: Long,
        expectedRequestGeneration: Long,
        requestClassic: Boolean,
        replaceGeneratedSongs: Boolean,
        generatedQueueSourceTitle: String = QUEUE_SOURCE_RECOMMENDED,
        selectedChipId: String? = null,
        playlistId: String? = null,
        params: String? = null,
        limit: Int? = null,
        allowRepeatMode: Boolean = false,
        shouldCommit: () -> Boolean = { true },
        acceptCandidate: (suspend (MusicQueueSnapshot) -> Boolean)? = null,
    ): Boolean {
        fun isCurrent() =
            shouldCommit() &&
                (selectedChipId != null || radioQueueExplicitFeed || requestClassic == Settings.shared.classicRecommendations) &&
                PlaybackNetworkStateStore.current.connected &&
                (allowRepeatMode || repeatMode.value == Player.REPEAT_MODE_OFF) &&
                !AndroidDeviceConnect.manager.remote.isFollowing &&
                !AndroidListenTogetherManager.isGuestPlaybackLocked &&
                isCurrentRecommendationRequest(
                    expectedSessionId,
                    expectedRequestGeneration,
                    queueSessionId,
                    recommendationRequestGeneration,
                ) && canBootstrapRecommendations()

        val page = freshRadioPage(firstPage, replaceGeneratedSongs, ::isCurrent, requestClassic) ?: return false

        val currentIndex = player.currentMediaItemIndex.value
        val currentQueue = player.songQueue.value
        val generatedIndices =
            if (replaceGeneratedSongs) {
                currentQueue.indices.filter { index ->
                    index != currentIndex && currentQueue[index].queueSourceTitle.isRecommendationGeneratedQueueSource()
                }
            } else {
                emptyList()
            }
        val generatedIndexSet = generatedIndices.toSet()
        val retainedIds =
            currentQueue
                .filterIndexed { index, _ -> index !in generatedIndexSet }
                .mapTo(linkedSetOf(), SongItem::id)
        val rawAdditions =
            buildRadioQueueRecommendations(
                songs = page.songs,
                queuedSongIds = retainedIds,
                generatedQueueSourceTitle = generatedQueueSourceTitle,
                isBlocked = ::isSongBlocked,
                songsOnly = player.queueSnapshots.value.recommendationsSongsOnly,
            )
        val additions = if (limit != null && limit > 0) rawAdditions.take(limit) else rawAdditions

        if (!isCurrent()) return false
        if (acceptCandidate != null) {
            // Keep the fetched page for retry without advancing its live continuation.
            pendingRadioExtension = page to requestClassic
            val current = player.queueSnapshot()
            val candidate =
                MusicQueue().apply {
                    restore(current)
                    generatedIndices.asReversed().forEach(::removeQueueItem)
                    enqueueSongs(
                        this,
                        additions,
                        playNext = false,
                        preventDuplicates = Settings.shared.preventDuplicateTracksInQueue,
                        beforeUpcoming = Settings.shared.addToQueueBeforeUpcoming,
                    )
                }
            if (!acceptCandidate(candidate.snapshot()) || !isCurrent() || player.queueSnapshots.value != current) return false
        }

        val chips = page.chips.ifEmpty { queueChipsState.value }
        pendingRadioExtension = null
        queueChipsState.value = selectedChipId?.let(chips::selectRadioQueueChip) ?: chips
        radioQueueContinuation = page.continuation
        radioQueueContinuationClassic = requestClassic
        if (selectedChipId != null) radioQueueExplicitFeed = true
        radioQueuePlaylistId = playlistId ?: radioQueuePlaylistId
        radioQueueParams = if (playlistId != null) params else radioQueueParams
        if (additions.isEmpty()) {
            onSave()
            return false
        }

        transitions.cancelNextTrackPreload()
        generatedIndices.asReversed().forEach(player::removeQueueItem)
        player.addToQueue(additions)
        recommendationHistory.remember(additions)
        queuedSongIds.clear()
        queuedSongIds.addAll(player.songQueue.value.map(SongItem::id))
        isFiniteQueue = false
        pendingRadioBootstrapSeedId = null
        onSave()

        return additions.isNotEmpty()
    }

    fun observeSoundProof(onQueueCleared: () -> Unit) {
        scope.launch {
            combine(
                SoundProof.artists,
                player.songQueue,
                AndroidListenTogetherManager.isGuestPlaybackLockedFlow,
                AndroidDeviceConnect.manager.remote.state
                    .map { it.sessionId != null }
                    .distinctUntilChanged(),
            ) { artists, songs, guest, remote ->
                if (artists.isEmpty() || guest || remote) emptyList() else songs
            }.collectLatest { songs ->
                if (songs.isEmpty()) return@collectLatest
                val artists = SoundProof.artists.value
                val removed =
                    withContext(Dispatchers.Default) {
                        songs.indices.filterTo(mutableSetOf()) { SoundProof.matches(songs[it], artists) }
                    }
                if (removed.isEmpty() || songs !== player.songQueue.value || artists !== SoundProof.artists.value ||
                    AndroidListenTogetherManager.isGuestPlaybackLocked || AndroidDeviceConnect.manager.remote.isActive
                ) {
                    return@collectLatest
                }
                val current = player.currentMediaItemIndex.value
                // A refresh can flag a track that is already queued for a gapless handoff or crossfade.
                if (current in removed || current + 1 in removed) {
                    transitions.cancelAndroidCrossfade()
                    transitions.cancelNextTrackPreload()
                }
                if (current in removed && (current + 1..songs.lastIndex).all { it in removed }) player.pause()
                player.removeQueueItems(removed)
                if (player.songQueue.value.isEmpty()) onQueueCleared() else onSave()
            }
        }
    }

    fun observeAutoLoadMore() {
        scope.launch {
            val followingFlow =
                combine(
                    AndroidDeviceConnect.manager.remote.state,
                    AndroidDeviceConnect.manager.state
                        .map { it.localDeviceId }
                        .distinctUntilChanged(),
                ) { remoteState, localId ->
                    remoteState.sessionId != null && remoteState.targetId != localId
                }.distinctUntilChanged()

            combine(repeatMode, player.songQueue, followingFlow) { mode, _, following ->
                mode to following
            }.collect { (mode, following) ->
                if (mode == Player.REPEAT_MODE_ALL && !following) {
                    autoLoadMoreJob?.cancel()
                    // Repeat All removes generated tracks; allow the same song to refill once repeat is off.
                    lastAutoLoadedSongId = null
                    if (!transitions.hasStartedMix) transitions.cancelNextTrackPreload()
                    if (!explicitRadioQueueState.value) {
                        recommendationBootstrapJob?.cancel()
                    }
                    generatedQueueIndicesToRemoveForRepeat(
                        player.songQueue.value,
                        player.currentMediaItemIndex.value,
                        preserveAutoMix = explicitRadioQueueState.value,
                    ).asReversed()
                        .forEach(player::removeQueueItem)
                    queuedSongIds.clear()
                    queuedSongIds.addAll(player.songQueue.value.map(SongItem::id))
                    onSave()
                }
            }
        }
        scope.launch {
            player.shuffleEnabled.collect { if (it) schedulePlaylistPage() }
        }
        scope.launch {
            combine(
                player.currentMediaItemIndex,
                player.songQueue,
                repeatMode,
            ) { currentIndex, queue, repeatMode ->
                AutoLoadMoreTrigger(
                    sessionId = queueSessionId,
                    currentIndex = currentIndex,
                    queueSize = queue.size,
                    currentSongId = queue.getOrNull(currentIndex)?.id,
                    shouldLoadMore =
                        shouldAutoLoadMore(
                            currentIndex = currentIndex,
                            queue = queue,
                            autoLoadMore = Settings.shared.autoLoadMore,
                            repeatMode = repeatMode,
                        ),
                )
            }.distinctUntilChanged()
                .collectLatest { trigger ->
                    if (playlistPage?.hasMore == true) {
                        if (shouldLoadPlaylistPage(trigger.currentIndex, trigger.queueSize)) schedulePlaylistPage()
                    } else if (trigger.shouldLoadMore && trigger.currentSongId != null) {
                        scheduleAutoLoadMore(trigger)
                    }
                }
        }
    }

    fun scheduleAutoLoadMore(trigger: AutoLoadMoreTrigger) {
        if (!PlaybackNetworkStateStore.current.connected) return
        if (!trigger.shouldLoadMore) return
        val currentSongId = trigger.currentSongId ?: return
        if (lastAutoLoadedSongId == currentSongId) return
        if (autoLoadMoreJob?.isActive == true) return
        val sessionId = trigger.sessionId
        if (sessionId != queueSessionId) return

        autoLoadMoreJob =
            scope.launch {
                try {
                    lastAutoLoadedSongId = currentSongId
                    performAutoLoadMore(sessionId, currentSongId)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.tag(TAG).e(e, "Failed to auto-load recommendations")
                }
            }
    }

    private suspend fun performAutoLoadMore(
        sessionId: Long,
        seedSongId: String?,
    ): Boolean {
        if (!PlaybackNetworkStateStore.current.connected) return false
        recommendationBootstrapJob?.join()
        if (!PlaybackNetworkStateStore.current.connected || sessionId != queueSessionId) return false
        if (!Settings.shared.autoLoadMore || repeatMode.value != Player.REPEAT_MODE_OFF) return false
        if (recommendationLockedSessionId == sessionId || radioSeedLockedSessionId == sessionId) return false

        val currentQueue = player.songQueue.value
        val currentIndex = player.currentMediaItemIndex.value
        if (currentIndex !in currentQueue.indices || hasUpcomingQueuedTracks(currentQueue, currentIndex)) {
            lastAutoLoadedSongId = null
            return false
        }

        val suggestedIndices =
            currentQueue.indices.filter { index ->
                index > currentIndex && currentQueue[index].queueSourceTitle.isRecommendedQueueSource()
            }

        if (suggestedIndices.isNotEmpty()) {
            val indicesToPromote = suggestedIndices.take(QUEUE_AUTO_LOAD_LIMIT)
            val updates =
                indicesToPromote.associateWith { index ->
                    currentQueue[index].copy(queueSourceTitle = QUEUE_SOURCE_AUTO_MIX)
                }
            player.updateQueueItems(updates)
            queuedSongIds.addAll(updates.values.map(SongItem::id))
            isFiniteQueue = false
            pendingRadioBootstrapSeedId = null
            onSave()

            val remainingSuggested = suggestedIndices.size - indicesToPromote.size
            if (remainingSuggested < 10) {
                fetchMoreSuggestions(sessionId, seedSongId ?: player.currentSong.value?.id)
            }
            return true
        }

        val seedId = seedSongId ?: player.currentSong.value?.id ?: recommendationSeedSongId ?: return false
        return fetchInitialOrMoreRecommendations(sessionId, seedId, promoteFirst = true)
    }

    private fun fetchMoreSuggestions(
        sessionId: Long,
        seedSongId: String?,
    ) {
        if (!PlaybackNetworkStateStore.current.connected) return
        val continuation = currentModeContinuation()
        val requestClassic = Settings.shared.classicRecommendations
        val seedId = seedSongId ?: recommendationSeedSongId ?: return
        scope.launch {
            try {
                val requestGeneration = ++recommendationRequestGeneration
                val page =
                    withQueueLoading {
                        withContext(Dispatchers.IO) {
                            if (continuation != null) {
                                GlobalYouTubeRepository.instance.continueRadioQueue(continuation)
                            } else {
                                GlobalYouTubeRepository.instance.startRadioQueue(seedId)
                            }
                        }
                    }
                applyMixPage(
                    firstPage = page,
                    expectedSessionId = sessionId,
                    expectedRequestGeneration = requestGeneration,
                    requestClassic = requestClassic,
                    replaceGeneratedSongs = false,
                    playlistId = radioQueuePlaylistId ?: "RDAMVM$seedId",
                    params = radioQueueParams,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.tag(TAG).w("Failed to fetch more suggestions type=%s", e::class.simpleName)
            }
        }
    }

    private suspend fun fetchInitialOrMoreRecommendations(
        sessionId: Long,
        seedSongId: String,
        promoteFirst: Boolean,
    ): Boolean {
        val continuation = currentModeContinuation()
        val requestClassic = Settings.shared.classicRecommendations
        val replacements = keptSessionReplacements

        var page: RadioQueuePage? = null
        if (continuation != null) {
            val seenContinuations = mutableSetOf<String>()
            var currentContinuation: String = continuation
            while (
                seenContinuations.size < MAX_RADIO_CONTINUATION_PAGES &&
                seenContinuations.add(currentContinuation) &&
                sessionId == queueSessionId
            ) {
                val token = currentContinuation
                val fetched =
                    try {
                        withQueueLoading {
                            withContext(Dispatchers.IO) {
                                GlobalYouTubeRepository.instance.continueRadioQueue(token)
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        null
                    }
                if (fetched != null && fetched.songs.isNotEmpty()) {
                    page = fetched
                    break
                }
                currentContinuation = fetched?.continuation ?: break
            }
        }

        if (page == null && sessionId == queueSessionId) {
            page =
                try {
                    withQueueLoading {
                        withContext(Dispatchers.IO) {
                            startCurrentRadioPage(seedSongId)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    null
                }
        }

        if (!PlaybackNetworkStateStore.current.connected || page == null || sessionId != queueSessionId ||
            replacements != keptSessionReplacements ||
            repeatMode.value != Player.REPEAT_MODE_OFF
        ) {
            return false
        }

        page = freshRadioPage(page, isCurrent = {
            (radioQueueExplicitFeed || requestClassic == Settings.shared.classicRecommendations) &&
                PlaybackNetworkStateStore.current.connected && sessionId == queueSessionId &&
                repeatMode.value == Player.REPEAT_MODE_OFF && canBootstrapRecommendations() &&
                replacements == keptSessionReplacements &&
                !AndroidDeviceConnect.manager.remote.isFollowing && !AndroidListenTogetherManager.isGuestPlaybackLocked
        }, requestClassic = requestClassic) ?: return false
        if (replacements != keptSessionReplacements) return false

        val currentQueue = player.songQueue.value
        val retainedIds = currentQueue.mapTo(linkedSetOf(), SongItem::id)
        val rawAdditions =
            buildRadioQueueRecommendations(
                songs = page.songs,
                queuedSongIds = retainedIds,
                generatedQueueSourceTitle = QUEUE_SOURCE_RECOMMENDED,
                isBlocked = ::isSongBlocked,
                songsOnly = player.queueSnapshots.value.recommendationsSongsOnly,
            )

        if (rawAdditions.isEmpty()) return false

        pendingRadioExtension = null
        radioQueueContinuation = page.continuation
        radioQueueContinuationClassic = requestClassic
        radioQueuePlaylistId = radioQueuePlaylistId ?: "RDAMVM$seedSongId"

        val (toQueue, toSuggest) =
            if (promoteFirst) {
                rawAdditions.take(QUEUE_AUTO_LOAD_LIMIT).map { it.copy(queueSourceTitle = QUEUE_SOURCE_AUTO_MIX) } to
                    rawAdditions.drop(QUEUE_AUTO_LOAD_LIMIT)
            } else {
                emptyList<SongItem>() to rawAdditions
            }

        transitions.cancelNextTrackPreload()
        player.addToQueue(toQueue + toSuggest)
        recommendationHistory.remember(rawAdditions)
        queuedSongIds.clear()
        queuedSongIds.addAll(player.songQueue.value.map(SongItem::id))
        isFiniteQueue = false
        pendingRadioBootstrapSeedId = null
        onSave()

        return true
    }

    fun tryStartPreloadedNextAtEof(completedPlaybackInstanceId: Long): Boolean {
        if (transitions.isCrossfading || AndroidDeviceConnect.manager.remote.isFollowing ||
            AndroidListenTogetherManager.isGuestPlaybackLocked
        ) {
            return false
        }
        if (
            repeatedQueueIndex(
                repeatMode = repeatMode.value,
                currentIndex = player.currentMediaItemIndex.value,
                lastIndex = player.songQueue.value.lastIndex,
                hasMore = playlistPage?.hasMore == true,
            ) != null
        ) {
            return false
        }
        return transitions.startPreloadedNextAtEof(completedPlaybackInstanceId)
    }

    suspend fun advanceQueueAfterCurrent(completedPlaybackInstanceId: Long? = null) {
        if (transitions.consumeCrossfadeCompletion(completedPlaybackInstanceId) || transitions.isCrossfading) return
        if (completedPlaybackInstanceId != null && completedPlaybackInstanceId != player.currentPlaybackInstanceId) return
        val remote = AndroidDeviceConnect.manager.remote
        if (remote.isActive) {
            // The session publishes a target's own track change, so a prepared track needs no reload through it.
            val consumed =
                !remote.isFollowing && completedPlaybackInstanceId != null &&
                    transitions.consumePreloadedNext(completedPlaybackInstanceId)
            if (!consumed) remote.playbackEnded()
            return
        }
        if (AndroidListenTogetherManager.isGuestPlaybackLocked) return
        repeatedQueueIndex(
            repeatMode = repeatMode.value,
            currentIndex = player.currentMediaItemIndex.value,
            lastIndex = player.songQueue.value.lastIndex,
            hasMore = playlistPage?.hasMore == true,
        )?.let { index ->
            transitions.cancelNextTrackPreload()
            player.skipToQueueItem(index)
            return
        }
        if (completedPlaybackInstanceId != null && transitions.consumePreloadedNext(completedPlaybackInstanceId)) return
        val sessionId = queueSessionId

        if (player.currentMediaItemIndex.value < player.songQueue.value.lastIndex) {
            player.skipToNext()
            return
        }

        if (playlistPage?.hasMore == true) {
            schedulePlaylistPage()
            playlistPageJob?.join()
            if (sessionId != queueSessionId) return
            if (player.currentMediaItemIndex.value < player.songQueue.value.lastIndex) {
                player.skipToNext()
                return
            }
        }

        repeatedQueueIndex(
            repeatMode.value,
            player.currentMediaItemIndex.value,
            player.songQueue.value.lastIndex,
            hasMore = playlistPage?.hasMore == true,
        )?.let { index ->
            player.skipToQueueItem(index)
            return
        }

        if (isFiniteQueue && !Settings.shared.autoLoadMore) {
            player.skipToNext()
            return
        }

        autoLoadMoreJob?.join()
        if (sessionId != queueSessionId) return
        if (player.currentMediaItemIndex.value < player.songQueue.value.lastIndex) {
            player.skipToNext()
            return
        }

        if (Settings.shared.autoLoadMore) {
            val loaded = performAutoLoadMore(sessionId, player.currentSong.value?.id)
            if (loaded && sessionId == queueSessionId && player.currentMediaItemIndex.value < player.songQueue.value.lastIndex) {
                player.skipToNext()
                return
            }
        }

        if (sessionId != queueSessionId) return
        player.skipToNext()
    }

    suspend fun extendRadioQueue(
        shouldCommit: () -> Boolean,
        acceptCandidate: suspend (MusicQueueSnapshot) -> Boolean,
    ): Boolean {
        if (!PlaybackNetworkStateStore.current.connected) return false
        val sessionId = queueSessionId

        fun isCurrent(): Boolean =
            PlaybackNetworkStateStore.current.connected && shouldCommit() && sessionId == queueSessionId && !isFiniteQueue &&
                !AndroidDeviceConnect.manager.remote.isFollowing && !AndroidListenTogetherManager.isGuestPlaybackLocked
        recommendationBootstrapJob?.join()
        if (!isCurrent()) return false
        if (player.currentMediaItemIndex.value < player.songQueue.value.lastIndex) return true
        if (!Settings.shared.autoLoadMore || repeatMode.value != Player.REPEAT_MODE_OFF) return false
        val requestGeneration = ++recommendationRequestGeneration
        val requestClassic = Settings.shared.classicRecommendations
        val seenContinuations = mutableSetOf<String>()
        var continuation = currentModeContinuation()
        while (isCurrent() && seenContinuations.size < MAX_RADIO_CONTINUATION_PAGES) {
            val nextContinuation = continuation
            if (nextContinuation != null && !seenContinuations.add(nextContinuation)) break
            val seedId = recommendationSeedSongId ?: player.currentSong.value?.id ?: return false
            val page =
                pendingRadioExtension?.takeIf { it.second == requestClassic }?.first
                    ?: withQueueLoading {
                        withContext(Dispatchers.IO) {
                            if (nextContinuation == null) {
                                GlobalYouTubeRepository.instance.startRadioQueue(seedId)
                            } else {
                                GlobalYouTubeRepository.instance.continueRadioQueue(nextContinuation)
                            }
                        }
                    }
            if (!isCurrent()) return false
            val appended =
                applyMixPage(
                    firstPage = page,
                    expectedSessionId = sessionId,
                    expectedRequestGeneration = requestGeneration,
                    requestClassic = requestClassic,
                    replaceGeneratedSongs = false,
                    playlistId = radioQueuePlaylistId ?: "RDAMVM$seedId",
                    params = radioQueueParams,
                    shouldCommit = ::isCurrent,
                    acceptCandidate = acceptCandidate,
                )
            if (appended) return player.currentMediaItemIndex.value < player.songQueue.value.lastIndex
            if (!isCurrent() || pendingRadioExtension != null) return false
            continuation = currentModeContinuation() ?: break
        }
        return false
    }

    // Only radio candidates pass through here, so feed filtering applies.
    private fun isSongBlocked(song: SongItem): Boolean = BlockedContent.isHiddenFromFeeds(song) || SoundProof.matches(song)

    suspend fun <T> withQueueLoading(
        isPlaybackLoading: Boolean = false,
        block: suspend () -> T,
    ): T {
        queueLoadingOperations.incrementAndGet()
        _isQueueLoading.value = true
        if (isPlaybackLoading) {
            playbackLoadingOperations.incrementAndGet()
            _isPlaybackLoading.value = true
        }
        return try {
            block()
        } finally {
            if (queueLoadingOperations.decrementAndGet() == 0) _isQueueLoading.value = false
            if (isPlaybackLoading && playbackLoadingOperations.decrementAndGet() == 0) {
                _isPlaybackLoading.value = false
            }
        }
    }
}
