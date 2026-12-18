package com.metrolist.shared.state

import com.metrolist.innertubex.models.YouTubeClient
import com.metrolist.shared.api.SMALL_RESPONSE_LIMIT
import com.metrolist.shared.api.YouTubeResponseParser.isLibraryFeedbackProcessed
import com.metrolist.shared.api.bodyLimited
import com.metrolist.shared.auth.YouTubeSyncState
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.syncRemoteLibraryItems
import com.metrolist.shared.db.withDatabaseTransaction
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playlist.LibraryBookmarkMutations
import com.metrolist.shared.playlist.LibraryBookmarkSnapshot
import com.metrolist.shared.youtube.logging.YtLogger
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlinx.serialization.json.JsonObject
import org.koin.mp.KoinPlatform
import kotlin.time.Clock

object SongLibraryState {
    private const val TAG = "SongLibraryState"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    private val inFlight = MutableStateFlow<Set<String>>(emptySet())

    fun canToggle(song: SongItem): Boolean = !song.isLocal && !song.isUploaded && song.podcastId == null

    fun isInLibrary(song: SongItem): Boolean = LibraryBookmarkMutations.choice("song:${song.id}") ?: SongMetadataState.isInLibrary(song)

    fun toggle(song: SongItem) {
        setInLibrary(song, !isInLibrary(song), LibraryBookmarkMutations.capture())
    }

    private fun setInLibrary(
        song: SongItem,
        saved: Boolean,
        snapshot: LibraryBookmarkSnapshot,
    ) {
        while (true) {
            val current = inFlight.value
            if (song.id in current) return
            if (inFlight.compareAndSet(current, current + song.id)) break
        }
        val innerTube = GlobalInnerTube.instance

        fun requireCurrentSession() {
            if (LibraryBookmarkMutations.capture().accountKey != snapshot.accountKey || innerTube.sessionSnapshot() != snapshot.session) {
                throw CancellationException("YouTube session changed")
            }
        }
        scope.launch {
            try {
                requireCurrentSession()
                val token =
                    if (innerTube.hasSapCookieAuth(snapshot.session)) {
                        GlobalYouTubeRepository.instance.getSongLibraryFeedbackToken(song.id, saved, snapshot.session)
                    } else {
                        null
                    }
                LibraryBookmarkMutations.withLock {
                    requireCurrentSession()
                    if (token != null) {
                        val response = innerTube.feedback(YouTubeClient.WEB_REMIX, listOf(token))
                        check(response.status.isSuccess()) { "Library feedback failed with HTTP ${response.status.value}" }
                        check(response.bodyLimited<JsonObject>(SMALL_RESPONSE_LIMIT).isLibraryFeedbackProcessed()) {
                            "YouTube did not process library feedback"
                        }
                    }
                    requireCurrentSession()
                    val database = KoinPlatform.getKoin().get<MusicDatabase>()
                    database.withDatabaseTransaction {
                        requireCurrentSession()
                        database.setSongInLibrary(song, saved, Clock.System.now().toLocalDateTime(TimeZone.UTC))
                        requireCurrentSession()
                    }
                    requireCurrentSession()
                    LibraryBookmarkMutations.record(snapshot.accountKey, "song:${song.id}", saved)
                    YouTubeSyncState.succeeded("song-library:${song.id}")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                YtLogger.e(TAG, "Could not update the library", e)
                if (innerTube.sessionSnapshot() == snapshot.session) {
                    YouTubeSyncState.failed("song-library:${song.id}") {
                        requireCurrentSession()
                        setInLibrary(song, saved, snapshot)
                    }
                }
            } finally {
                inFlight.update { it - song.id }
            }
        }
    }
}

internal suspend fun MusicDatabase.setSongInLibrary(
    song: SongItem,
    saved: Boolean,
    now: LocalDateTime,
) {
    if (saved) syncRemoteLibraryItems(listOf(song), now) else dao().inLibrary(song.id, null)
}
