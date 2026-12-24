package com.metrolist.shared.playback

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import com.metrolist.shared.api.isMixPlaylistId
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.recentVisibleHistory
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.isNonMusicalVideo
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.ui.playback.PlaybackController
import com.metrolist.shared.utils.Logger
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.mp.KoinPlatform
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

enum class VibeStatus { IDLE, LOADING, PLAYING, FAILED }

val SongItem.canStartVibe: Boolean
    get() = !isUnavailable && !isPodcast && !isLocal && !id.startsWith("local_")

/** Endless queues built from the listener's taste or from one song. */
object VibeStation {
    private const val TAG = "VibeStation"
    private const val BATCH_SIZE = 25
    private const val REFILL_THRESHOLD = 5
    private const val RECENT_HISTORY = 200
    private const val RECENT_SEEDS = 20
    private const val MAX_RADIO_PAGES = 4
    private val queueTimeout = 10.seconds
    private val minRetryDelay = 5.seconds
    private val maxRetryDelay = 5.minutes
    private val topSongsPeriod = 30.days

    private class Vibe(
        val seed: SongItem?,
        val title: String?,
    ) {
        private var queueKeys = emptySet<Long>()
        val isPlaying: Boolean get() = queueKeys.isNotEmpty()
        val usedIds = mutableSetOf<String>()
        var radioSeedId = seed?.id
        var continuation: String? = null
        var home: HomeSeeds? = null

        fun follow(queue: MusicQueueState) {
            queueKeys = queue.entries.mapTo(hashSetOf()) { it.key }
            queue.entries.mapTo(usedIds) { it.song.id }
        }

        // Edits keep most entries. Another queue keeps the playing one at most.
        fun matches(queue: MusicQueueState): Boolean {
            val size = queue.entries.size
            return size > 0 && size * 2 >= queueKeys.size &&
                queue.entries.count { it.key in queueKeys } * 2 >= minOf(size, queueKeys.size)
        }
    }

    private class HomeSeeds(
        val playlists: List<PlaylistItem>,
        val songIds: List<String>,
    )

    private val active = MutableStateFlow<Vibe?>(null)
    private val _personalStatus = MutableStateFlow(VibeStatus.IDLE)
    val personalStatus: StateFlow<VibeStatus> = _personalStatus.asStateFlow()

    fun startPersonal(title: String) {
        active.value = Vibe(seed = null, title = title)
    }

    fun startFrom(song: SongItem) {
        if (song.canStartVibe) active.value = Vibe(seed = song, title = null)
    }

    suspend fun attach(getController: () -> PlaybackController) {
        val controller by lazy(getController)
        active.collectLatest { vibe ->
            if (vibe == null) return@collectLatest
            var status = VibeStatus.IDLE
            if (!vibe.isPlaying) {
                _personalStatus.value = if (vibe.seed == null) VibeStatus.LOADING else VibeStatus.IDLE
                status = if (vibe.seed == null) playPersonal(vibe, controller) else playFrom(vibe.seed, vibe, controller)
            }
            if (vibe.isPlaying) {
                _personalStatus.value = if (vibe.seed == null) VibeStatus.PLAYING else VibeStatus.IDLE
                keepFilled(vibe, controller)
            }
            _personalStatus.value = status
            active.compareAndSet(vibe, null)
        }
    }

    private suspend fun playPersonal(
        vibe: Vibe,
        controller: PlaybackController,
    ): VibeStatus {
        val generation = controller.reserveExplicitPlaybackGeneration()
        val songs = nextSongs(vibe)
        if (controller.explicitPlaybackGeneration != generation) return VibeStatus.IDLE
        if (songs.isEmpty()) return VibeStatus.FAILED
        controller.playQueueAtGeneration(generation, songs, queueTitle = vibe.title)
        val songIds = songs.mapTo(hashSetOf(), SongItem::id)
        withTimeoutOrNull(queueTimeout) {
            controller.queueState.first { queue -> queue.entries.any() && queue.entries.all { it.song.id in songIds } }
        }?.let(vibe::follow)
        return VibeStatus.IDLE
    }

    private suspend fun playFrom(
        seed: SongItem,
        vibe: Vibe,
        controller: PlaybackController,
    ): VibeStatus {
        val previous = controller.queueState.first().entries
        controller.startRadio(seed)
        withTimeoutOrNull(queueTimeout) {
            controller.queueState.first { queue -> queue.entries != previous && queue.entries.any { it.song.id == seed.id } }
        }?.let(vibe::follow)
        return VibeStatus.IDLE
    }

    private suspend fun keepFilled(
        vibe: Vibe,
        controller: PlaybackController,
    ) {
        combine(controller.queueState, controller.stopsAtEndOfPlaylist, ::Pair)
            .distinctUntilChanged()
            // The replacing queue is emitted too, so it cancels a pending refill.
            .transformWhile {
                emit(it)
                vibe.matches(it.first)
            }.collectLatest { (queue, stopsAtEnd) ->
                if (!vibe.matches(queue)) return@collectLatest
                vibe.follow(queue)
                if (stopsAtEnd || queue.entries.lastIndex - queue.currentIndex >= REFILL_THRESHOLD) return@collectLatest
                // The player loads the first radio page itself.
                if (queue.entries.size == 1 && vibe.seed != null) delay(queueTimeout)
                var retryDelay = minRetryDelay
                while (true) {
                    val songs = nextSongs(vibe)
                    if (!vibe.matches(controller.queueState.first())) return@collectLatest
                    if (songs.isNotEmpty()) {
                        controller.addToQueueAtGeneration(controller.playbackReplacementGeneration, songs)
                        return@collectLatest
                    }
                    delay(retryDelay)
                    retryDelay = minOf(retryDelay * 2, maxRetryDelay)
                }
            }
    }

    private suspend fun nextSongs(vibe: Vibe): List<SongItem> =
        withContext(Dispatchers.Default) {
            val database = KoinPlatform.getKoin().get<MusicDatabase>()
            val recentIds = database.recentVisibleHistory(RECENT_HISTORY).map { it.songId }
            if (vibe.seed == null) personalSongs(vibe, database, recentIds) else radioSongs(vibe, vibe.seed, recentIds.toSet())
        }

    private suspend fun personalSongs(
        vibe: Vibe,
        database: MusicDatabase,
        recentIds: List<String>,
    ): List<SongItem> =
        coroutineScope {
            val repository = GlobalYouTubeRepository.instance
            val home = vibe.home ?: loadHomeSeeds()?.also { vibe.home = it }
            val since = (Clock.System.now() - topSongsPeriod).toEpochMilliseconds()
            val favoriteIds =
                SongLikeState.likedSongs.value
                    .filter { it.canStartVibe }
                    .map { it.id } +
                    database
                        .dao()
                        .mostPlayedSongs(since, limit = 50)
                        .first()
                        .map { it.id }
            val seedIds =
                (recentIds.take(RECENT_SEEDS).shuffled().take(1) + favoriteIds.shuffled().take(2))
                    .filterNot { it.startsWith("local_") }
                    .distinct()
                    .ifEmpty {
                        home
                            ?.songIds
                            .orEmpty()
                            .shuffled()
                            .take(3)
                    }
            val radios = seedIds.map { id -> async { songsOrEmpty { repository.startRadioQueue(id).songs } } }
            // Home has no personal mixes and sometimes no songs for new listeners.
            val playlists = home?.playlists.orEmpty().filter { seedIds.isEmpty() || it.id.isMixPlaylistId() }
            val mix =
                playlists.randomOrNull()?.let { playlist ->
                    async { songsOrEmpty { repository.startMixQueue(playlist.id, playlist.playEndpointParams).songs } }
                }
            val pages = (radios + listOfNotNull(mix)).awaitAll().map { it.shuffled() }
            val interleaved = (0 until (pages.maxOfOrNull { it.size } ?: 0)).flatMap { index -> pages.mapNotNull { it.getOrNull(index) } }
            selectSongs(vibe, interleaved, recentIds.toSet()).take(BATCH_SIZE)
        }

    private suspend fun loadHomeSeeds(): HomeSeeds? =
        loadOrNull {
            val items =
                GlobalYouTubeRepository.instance
                    .getHomePageData()
                    .sections
                    .flatMap { it.items }
            HomeSeeds(
                playlists = items.filterIsInstance<PlaylistItem>(),
                songIds = items.filterIsInstance<SongItem>().filter { it.canStartVibe }.map { it.id },
            )
        }

    private suspend fun radioSongs(
        vibe: Vibe,
        seed: SongItem,
        recentIds: Set<String>,
    ): List<SongItem> =
        songsOrEmpty {
            val repository = GlobalYouTubeRepository.instance
            repeat(MAX_RADIO_PAGES) {
                val page =
                    vibe.continuation?.let { repository.continueRadioQueue(it) }
                        ?: repository.startRadioQueue(vibe.radioSeedId ?: seed.id)
                vibe.continuation = page.continuation
                // An exhausted radio continues from the last song it returned.
                if (page.continuation == null) vibe.radioSeedId = page.songs.lastOrNull()?.id
                val songs = selectSongs(vibe, page.songs, recentIds)
                if (songs.isNotEmpty()) return@songsOrEmpty songs
            }
            emptyList()
        }

    private fun selectSongs(
        vibe: Vibe,
        songs: List<SongItem>,
        recentIds: Set<String>,
    ): List<SongItem> {
        val unused =
            songs
                .filter { it.id !in vibe.usedIds && it.canStartVibe && !it.isNonMusicalVideo && !BlockedContent.isHiddenFromFeeds(it) }
                .distinctBy(SongItem::id)
        return unused.filterNot { it.id in recentIds }.ifEmpty { unused }
    }

    private suspend fun songsOrEmpty(load: suspend () -> List<SongItem>): List<SongItem> = loadOrNull(load).orEmpty()

    private suspend fun <T> loadOrNull(load: suspend () -> T): T? =
        try {
            load()
        } catch (error: Exception) {
            // An account change cancels only the request.
            currentCoroutineContext().ensureActive()
            Logger.w(TAG, "Failed to load songs (${error::class.simpleName})")
            null
        }
}

@Composable
fun VibeHost(playbackController: PlaybackController) {
    LaunchedEffect(playbackController) { VibeStation.attach { playbackController } }
}
