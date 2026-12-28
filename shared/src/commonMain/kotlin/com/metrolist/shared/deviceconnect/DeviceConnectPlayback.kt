package com.metrolist.shared.deviceconnect

import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.MusicQueueSnapshot
import kotlinx.serialization.Serializable

@Serializable
enum class DcRepeatMode { OFF, ALL, ONE }

@Serializable
enum class DcPlaybackAction {
    PLAY,
    PAUSE,
    SEEK,
    NEXT,
    PREVIOUS,
    SELECT,
    REPLACE_QUEUE,
    ADD,
    PLAY_NEXT,
    REMOVE,
    MOVE,
    REORDER,
    CLEAR,
    SHUFFLE,
    REPEAT,
    SPEED,
    PITCH,
    VOLUME,
    RESTORE_QUEUE,
    REPLACE_CURRENT,
}

@Serializable
data class DcPlaybackCommand(
    val action: DcPlaybackAction,
    val songs: List<SongItem> = emptyList(),
    val index: Int = -1,
    val toIndex: Int = -1,
    val positionMs: Long = 0L,
    val enabled: Boolean? = null,
    val preserveHistory: Boolean = true,
    val repeatMode: DcRepeatMode? = null,
    val speed: Float = 1f,
    val pitch: Float? = null,
    val title: String? = null,
    val finite: Boolean = true,
    val indices: Set<Int> = emptySet(),
    val queue: MusicQueueSnapshot? = null,
    val expectedTrackRevision: Long? = null,
    /** The song the queue's radio starts from, when it is not the queue's first one. */
    val radioSeedId: String? = null,
    val order: List<Int> = emptyList(),
    val volume: Float? = null,
    val preserveCurrentTrack: Boolean = false,
    val explicitRadioQueue: Boolean = false,
    val startPlaying: Boolean? = null,
    val advanceCurrentToSuccessor: Boolean = false,
    val successorIndex: Int? = null,
    val recommendationsLocked: Boolean = false,
    val preventDuplicates: Boolean = false,
    val addBeforeUpcoming: Boolean = true,
    val songsOnly: Boolean = false,
    val promoteSuggestion: Boolean = false,
    val preservePlaying: Boolean = false,
)

@Serializable
data class DcScrobbleSession(
    val songId: String,
    val startedAtTimestamp: Long,
    val accumulatedPlayedMs: Long,
    val completed: Boolean,
    val pending: Boolean,
)

@Serializable
data class DcLocalPlaybackState(
    val queue: MusicQueueSnapshot = MusicQueueSnapshot(),
    val title: String? = null,
    val repeatMode: DcRepeatMode = DcRepeatMode.OFF,
    val playing: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val speed: Float = 1f,
    val pitch: Float? = null,
    val ready: Boolean = false,
    val finite: Boolean = true,
    val scrobbleSession: DcScrobbleSession? = null,
    val volume: Float = 1f,
    val explicitRadioQueue: Boolean = false,
    val radioSeedId: String? = null,
    val recommendationsLocked: Boolean = false,
    val canExtendQueue: Boolean = false,
    val playbackError: DcSyncError? = null,
)

/** The target device's playback at one instant; [playback] position is valid at [anchorTimeMs] on the target's clock. */
@Serializable
data class DcPlaybackSnapshot(
    val sessionId: String,
    val revision: Long,
    val queueRevision: Long,
    val trackRevision: Long,
    val playback: DcLocalPlaybackState,
    val anchorTimeMs: Long = 0L,
    val queueStateId: String = "",
)

@Serializable
enum class DcSyncError {
    CONFLICT,
    UNSHAREABLE_QUEUE,
    NOT_ALLOWED,
    STALE_QUEUE,
    UNAVAILABLE,
    TOO_LARGE,
    INVALID_MESSAGE,
}

data class DcSyncState(
    val sessionId: String? = null,
    val targetId: String? = null,
    val controllerIds: Set<String> = emptySet(),
    val playbackAvailable: Boolean = false,
    val error: DcSyncError? = null,
)

interface DeviceConnectPlaybackPort {
    fun onRemoteSelection() = Unit

    fun onExplicitRadioRequest() = Unit

    val canStartDefaultPlayback: Boolean get() = true

    val canExtendFiniteQueue: Boolean get() = false

    suspend fun snapshot(): DcLocalPlaybackState

    /** Throws when the selected track cannot be loaded. */
    suspend fun apply(
        snapshot: DcPlaybackSnapshot,
        positionMs: Long,
        shouldCommit: () -> Boolean,
    )

    /** Whether this target's settings let playback move on after [apply] failed with [error]. */
    suspend fun skipsFailedTrack(error: Throwable): Boolean = false

    suspend fun setControllerPlayback(
        playback: DcLocalPlaybackState?,
        provisional: Boolean = false,
    )

    suspend fun setPlaying(playing: Boolean)

    suspend fun seekTo(positionMs: Long)

    suspend fun setSpeed(speed: Float)

    suspend fun setVolume(volume: Float)

    suspend fun setAudioOutputEnabled(enabled: Boolean)

    /** Call [acceptCandidate] before consuming suggestions or changing the queue, then recheck [shouldCommit]. */
    suspend fun extendQueue(
        shouldCommit: () -> Boolean,
        acceptCandidate: (DcLocalPlaybackState) -> Boolean,
    ): DcLocalPlaybackState? = null

    suspend fun acknowledge(snapshot: DcPlaybackSnapshot) = Unit

    fun setExternalReportingEnabled(
        enabled: Boolean,
        session: DcScrobbleSession?,
    ) = Unit
}

@Serializable
enum class DcSyncMessageType {
    ATTACH,

    TRANSFER,

    PULL,
    STATE,
    UPDATE,
    COMMAND,

    RELEASE,
    ERROR,
}

@Serializable
data class DcSyncMessage(
    val type: DcSyncMessageType,
    val sessionId: String? = null,
    val snapshot: DcPlaybackSnapshot? = null,
    val command: DcPlaybackCommand? = null,
    val revision: Long = 0L,
    val queueRevision: Long = 0L,
    val trackRevision: Long = 0L,
    val index: Int = -1,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playing: Boolean = false,
    val speed: Float = 1f,
    val pitch: Float? = null,
    val repeatMode: DcRepeatMode = DcRepeatMode.OFF,
    val seek: Boolean = false,
    val ready: Boolean = true,
    val scrobbleSession: DcScrobbleSession? = null,
    val volume: Float = 1f,
    val auto: Boolean = false,
    val pause: Boolean = false,
    val error: DcSyncError? = null,
    val queueStateId: String = "",
    val canExtendQueue: Boolean = false,
    val playbackError: DcSyncError? = null,
    val selectionRevision: Long = 0L,
)
