package com.metrolist.shared.listentogether

import com.metrolist.shared.listentogether.network.TrackInfo
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.MusicQueueSnapshot
import com.metrolist.shared.playback.remote.PlaybackStatus
import com.metrolist.shared.playback.remote.QueuePlayback
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import org.jetbrains.compose.resources.StringResource

enum class PlaybackReadiness {
    IDLE,
    BUFFERING,
    READY,
    FAILED,
}

interface ListenTogetherPlayback : QueuePlayback {
    val connected: StateFlow<Boolean>
    val currentSong: StateFlow<SongItem?>
    val playing: StateFlow<Boolean>

    // Desktop can request playback while the previous song is still selected.
    val actualPlaying: StateFlow<Boolean> get() = playing
    val positionMs: StateFlow<Long>
    val durationMs: StateFlow<Long>
    val volume: StateFlow<Float>
    val queue: StateFlow<List<SongItem>>
    val readiness: StateFlow<PlaybackReadiness>

    fun currentPositionMs(): Long = positionMs.value

    fun currentQueueTitle(): String?

    fun currentQueueIndex(): Int?

    fun currentQueueSnapshot(): MusicQueueSnapshot =
        MusicQueueSnapshot(
            displayedItems = queue.value,
            currentIndex =
                currentQueueIndex() ?: -1,
        )

    fun playbackSpeed(): Float

    val playbackSelectionGeneration: Long?

    fun playbackInstanceId(): Long? = null

    /**
     * Return the track selected after filtering. Readiness is reported separately.
     * Guests pass null for expectedSelection because a suggestion can reserve a selection without changing playback.
     * Report any selection reserved by this load so the caller can distinguish it from a newer local choice.
     */
    suspend fun playQueueFromRemote(
        songs: List<SongItem>,
        startIndex: Int = 0,
        title: String? = null,
        expectedSelection: Long? = playbackSelectionGeneration,
        onSelection: (Long) -> Unit = {},
    ): String?

    fun setQueueTitleFromRemote(title: String?)

    suspend fun replaceUpcomingQueueFromRemote(songs: List<SongItem>)

    suspend fun addToQueueFromRemote(song: SongItem)

    override suspend fun status(): PlaybackStatus =
        PlaybackStatus(
            actualPlaying.value,
            currentPositionMs(),
            durationMs.value,
            volume.value,
            readiness.value == PlaybackReadiness.BUFFERING,
        )
}

fun interface ListenTogetherTrackResolver {
    suspend fun resolve(track: TrackInfo): SongItem?
}

fun interface ListenTogetherLogger {
    fun log(
        level: ListenTogetherLogLevel,
        message: String,
    )
}

fun interface ListenTogetherPresentationText {
    fun text(key: ListenTogetherText): String
}

enum class ListenTogetherText {
    CONNECTION_FAILED,
    ROOM_CREATED,
    JOINED_ROOM,
    JOIN_REJECTED,
    KICKED,
    SERVER_ERROR,
    BLOCKED_BY_HOST,
    BUFFER_WAIT,
    HOST_CHANGED,
    USER_JOINED,
    USER_LEFT,
    RECONNECTED,
    SUGGESTION_RECEIVED,
    SUGGESTION_SUBMITTED,
    SUGGESTION_APPROVED,
    SUGGESTION_REJECTED,
    QUEUE_TOO_LARGE,
    TRACK_LOAD_FAILED,
    BECAME_HOST,
    SESSION_ENDED,
}

enum class ListenTogetherLogLevel { INFO, WARNING, ERROR, DEBUG }

data class ListenTogetherLogEntry(
    val timestamp: String,
    val level: ListenTogetherLogLevel,
    val message: String,
)

@Serializable
enum class ListenTogetherConnectionState { DISCONNECTED, CONNECTING, CONNECTED, RECONNECTING, ERROR }

@Serializable
enum class ListenTogetherRoomRole { HOST, GUEST, NONE }

@Serializable
data class ListenTogetherServerMetadata(
    val name: String,
    val operator: String,
)

data class ListenTogetherServer(
    val name: String?,
    val url: String,
    val location: StringResource,
    val operator: String?,
    val isCustom: Boolean = false,
)

data class ListenTogetherJoinRequest(
    val userId: String,
    val username: String,
)

data class ListenTogetherSuggestion(
    val id: String,
    val fromUserId: String,
    val fromUsername: String,
    val trackInfo: TrackInfo,
)

data class PendingListenTogetherQueue(
    val title: String,
    val songs: List<SongItem>,
)

sealed interface ListenTogetherEvent {
    data class SuggestionAutoApproved(
        val suggestion: ListenTogetherSuggestion,
    ) : ListenTogetherEvent

    data class Notice(
        val key: ListenTogetherText,
    ) : ListenTogetherEvent

    data class Failure(
        val key: ListenTogetherText,
        val reason: String? = null,
    ) : ListenTogetherEvent

    data class Reconnecting(
        val attempt: Int,
        val maxAttempts: Int,
    ) : ListenTogetherEvent
}
