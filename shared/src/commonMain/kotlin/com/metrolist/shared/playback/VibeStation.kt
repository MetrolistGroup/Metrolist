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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.koin.mp.KoinPlatform
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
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
    private val topSongsPeriod = 30.days

    private class Vibe(
        val seed: SongItem?,
        val title: String?,
    ) {
        var queueIds = emptySet<String>()
        val usedIds = mutableSetOf<String>()
        var radioSeedId = seed?.id
        var continuation: String? = null
        var home: HomeSeeds? = null

        fun follow(queue: List<SongItem>) {
            queueIds = queue.mapTo(hashSetOf(), SongItem::id)
            usedIds += queueIds
        }

        // Edits keep most of the queue, a new selection replaces it.
        fun matches(queue: List<SongItem>): Boolean =
            queue.isNotEmpty() && queue.size * 2 >= queueIds.size &&
                queue.count { it.id in queueIds } * 2 >= minOf(queue.size, queueIds.size)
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

    suspend fun attach(controller: PlaybackController) {
        active.collectLatest { vibe ->
            if (vibe == null) return@collectLatest
            var status = VibeStatus.IDLE
            // A recreated controller picks up the running vibe.
            if (vibe.queueIds.isEmpty()) {
                _personalStatus.value = if (vibe.seed == null) VibeStatus.LOADING else VibeStatus.IDLE
                status = if (vibe.seed == null) playPersonal(vibe, controller) else playFrom(vibe.seed, vibe, controller)
            }
            if (vibe.queueIds.isNotEmpty()) {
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
            controller.presentationState.first { state -> state.queue.any() && state.queue.all { it.id in songIds } }
        }?.let { vibe.follow(it.queue) }
        return VibeStatus.IDLE
    }

    private suspend fun playFrom(
        seed: SongItem,
        vibe: Vibe,
        controller: PlaybackController,
    ): VibeStatus {
        val previous = controller.presentationState.first().queue
        controller.startRadio(seed)
        withTimeoutOrNull(queueTimeout) {
            controller.presentationState.first { state -> state.queue != previous && state.queue.any { it.id == seed.id } }
        }?.let { vibe.follow(it.queue) }
        return VibeStatus.IDLE
    }

    private suspend fun keepFilled(
        vibe: Vibe,
        controller: PlaybackController,
    ) {
        // The queue is empty while a recreated controller connects.
        var connecting = true
        controller.presentationState
            .map { it.queue to it.currentQueueIndex }
            .distinctUntilChanged()
            .conflate()
            .takeWhile { (queue, _) ->
                connecting = connecting && queue.isEmpty()
                connecting || vibe.matches(queue)
            }.collect { (queue, index) ->
                if (queue.isEmpty()) return@collect
                vibe.follow(queue)
                if (queue.lastIndex - index >= REFILL_THRESHOLD) return@collect
                // The player loads the first radio page itself.
                if (queue.size == 1 && vibe.seed != null) {
                    val loaded = withTimeoutOrNull(queueTimeout) { controller.presentationState.first { it.queue.size != 1 } }
                    if (loaded != null) return@collect
                }
                val songs = nextSongs(vibe)
                val current = controller.presentationState.first().queue
                if (!vibe.matches(current)) return@collect
                val queuedIds = current.mapTo(hashSetOf(), SongItem::id)
                val additions = songs.filterNot { it.id in queuedIds }
                if (additions.isNotEmpty()) controller.addToQueueAtGeneration(controller.playbackReplacementGeneration, additions)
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
        try {
            val items =
                GlobalYouTubeRepository.instance
                    .getHomePageData()
                    .sections
                    .flatMap { it.items }
            HomeSeeds(
                playlists = items.filterIsInstance<PlaylistItem>(),
                songIds = items.filterIsInstance<SongItem>().filter { it.canStartVibe }.map { it.id },
            )
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Logger.w(TAG, "Failed to load Home seeds (${error::class.simpleName})")
            null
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

    private suspend fun songsOrEmpty(load: suspend () -> List<SongItem>): List<SongItem> =
        try {
            load()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Logger.w(TAG, "Failed to load songs (${error::class.simpleName})")
            emptyList()
        }
}

@Composable
fun VibeHost(playbackController: PlaybackController) {
    LaunchedEffect(playbackController) { VibeStation.attach(playbackController) }
}
