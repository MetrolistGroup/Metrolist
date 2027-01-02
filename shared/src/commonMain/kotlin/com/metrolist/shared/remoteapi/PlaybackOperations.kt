/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.remoteapi

import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.model.RepeatMode
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playback.remote.RemotePlayer
import com.metrolist.shared.settings.BlockedContent
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import kotlin.math.roundToInt
import kotlin.time.Duration.Companion.minutes

/** Playback, its modes and the queue. */
internal class PlaybackOperations(
    private val database: MusicDatabase,
    private val repository: YouTubeRepository,
    private val playback: RemotePlayer,
    private val playlistSongs: suspend (playlistId: String) -> List<SongItem>,
) {
    val list =
        listOf(
            ApiOperation(
                name = "play",
                description = "Replace the queue and start playback, either with a library playlist or with a list of video IDs.",
                inputSchema =
                    objectSchema {
                        stringProperty("playlist_id", "Library playlist to play.")
                        videoIdsProperty("Video IDs to play in order, used when playlist_id is absent.")
                        booleanProperty("shuffle", "Shuffle the songs. Defaults to false.")
                    },
                effect = ApiEffect.CHANGES,
                handler = ::play,
            ),
            ApiOperation(
                name = "playback_control",
                description = "Control the current playback.",
                inputSchema =
                    objectSchema(required = listOf("action")) {
                        enumProperty("action", PlaybackAction.entries.map { it.id })
                    },
                effect = ApiEffect.CHANGES,
                handler = ::playbackControl,
            ),
            ApiOperation(
                name = "now_playing",
                description = "Get the current song, playback state, playback modes, sleep timer and queue length.",
                inputSchema = objectSchema {},
                effect = ApiEffect.READS,
                handler = { nowPlaying() },
            ),
            ApiOperation(
                name = "set_playback",
                description = "Seek in the current song or change volume, speed, shuffle or repeat. Pass only what should change.",
                inputSchema =
                    objectSchema {
                        integerProperty("position_seconds", "Position in the current song.")
                        integerProperty("volume", "0 to $MAX_VOLUME.")
                        objectProperty("speed") {
                            put("type", "number")
                            put("description", "${SPEEDS.start} to ${SPEEDS.endInclusive}.")
                        }
                        booleanProperty("shuffle", "Shuffle the queue.")
                        enumProperty("repeat", REPEAT_MODES)
                    },
                effect = ApiEffect.CHANGES,
                handler = ::setPlayback,
            ),
            ApiOperation(
                name = "set_sleep_timer",
                description = "Pause playback later. Pass minutes or after.",
                inputSchema =
                    objectSchema {
                        integerProperty("minutes", "1 to $MAX_SLEEP_MINUTES, or 0 to turn the timer off.")
                        enumProperty("after", SleepAfter.entries.map { it.id }, "Pause at the end of the current song or of the queue.")
                    },
                effect = ApiEffect.CHANGES,
                handler = ::setSleepTimer,
            ),
            ApiOperation(
                name = "start_radio",
                description = "Replace the queue with a radio of similar songs.",
                inputSchema = objectSchema { stringProperty("video_id", "Song to start from. Defaults to the current song.") },
                effect = ApiEffect.CHANGES,
                handler = ::startRadio,
            ),
            ApiOperation(
                name = "get_queue",
                description = "Get the queue. queue_index is the place of the current song. Other queue tools accept the entry IDs.",
                inputSchema = objectSchema { pageProperties(DEFAULT_QUEUE_PAGE, MAX_QUEUE_PAGE) },
                effect = ApiEffect.READS,
                handler = ::getQueue,
            ),
            ApiOperation(
                name = "add_to_queue",
                description = "Add songs to the queue without interrupting the current song.",
                inputSchema =
                    objectSchema(required = listOf("video_ids")) {
                        videoIdsProperty("Video IDs to add, in order.")
                        enumProperty(
                            "position",
                            QUEUE_POSITIONS,
                            "next plays them after the current song. end is the default and works like Add to queue in the app, " +
                                "which can place them before songs that were not added by hand.",
                        )
                    },
                effect = ApiEffect.CHANGES,
                handler = ::addToQueue,
            ),
            ApiOperation(
                name = "remove_from_queue",
                description = "Remove entries from the queue. Removing the current song skips it.",
                inputSchema =
                    objectSchema(required = listOf("entry_ids")) {
                        arrayProperty("entry_ids", "integer", "Entry IDs from get_queue.")
                    },
                effect = ApiEffect.CHANGES,
                handler = ::removeFromQueue,
            ),
            ApiOperation(
                name = "move_in_queue",
                description = "Move an entry to another place in the queue.",
                inputSchema =
                    objectSchema(required = listOf("entry_id", "index")) {
                        integerProperty("entry_id", "Entry ID from get_queue.")
                        integerProperty("index", "New index in the queue, starting at 0.")
                    },
                effect = ApiEffect.CHANGES,
                handler = ::moveInQueue,
            ),
            ApiOperation(
                name = "play_from_queue",
                description = "Jump to an entry of the queue and play it.",
                inputSchema =
                    objectSchema(required = listOf("entry_id")) {
                        integerProperty("entry_id", "Entry ID from get_queue.")
                    },
                effect = ApiEffect.CHANGES,
                handler = ::playFromQueue,
            ),
            ApiOperation(
                name = "clear_queue",
                description = "Remove every song except the current one from the queue.",
                inputSchema = objectSchema {},
                effect = ApiEffect.DELETES,
                handler = { clearQueue() },
            ),
        )

    private suspend fun play(arguments: JsonObject): JsonElement {
        val playlistId = arguments.string("playlist_id")
        val videoIds = arguments.videoIds()
        if (playlistId == null && videoIds.isEmpty()) throw ApiException("Pass playlist_id or video_ids.")

        val count =
            playback.play(shuffle = arguments.boolean("shuffle") == true) {
                if (playlistId != null) playlistSongs(playlistId) else database.songsForVideoIds(repository, videoIds)
            } ?: throw ApiException("Playback was changed before this request finished, so it was not applied.")
        if (count == 0) throw ApiException("There are no playable songs.")
        return buildJsonObject { put("queued_songs", count) }
    }

    private suspend fun playbackControl(arguments: JsonObject): JsonElement {
        val id = arguments.requireString("action")
        val action =
            PlaybackAction.entries.firstOrNull { it.id == id }
                ?: throw ApiException("Unknown action: $id")
        when (action) {
            PlaybackAction.PAUSE -> playback.setPlaying(false)
            PlaybackAction.RESUME -> playback.setPlaying(true)
            PlaybackAction.TOGGLE -> playback.toggle()
            PlaybackAction.NEXT -> playback.skipToNext()
            PlaybackAction.PREVIOUS -> playback.skipToPrevious()
        }
        return nowPlaying()
    }

    private suspend fun nowPlaying(): JsonElement {
        val state = playback.snapshot()
        val status = state.status
        val durationMs = status.durationMs
        return buildJsonObject {
            state.currentSong?.let { put("song", it.toJson()) }
            put("is_playing", status.playing)
            put("position_seconds", status.positionMs / 1000)
            if (durationMs > 0) put("duration_seconds", durationMs / 1000)
            put("queue_length", state.queue.entries.size)
            put("queue_index", state.queue.currentIndex)
            state.queueTitle?.let { put("queue_title", it) }
            put("shuffle", state.isShuffled)
            put("repeat", state.repeatMode.name.lowercase())
            put("speed", state.playbackSpeed)
            status.volume?.let { put("volume", (it * MAX_VOLUME).roundToInt()) }
            state.sleepTimerState.takeIf { it.isActive }?.let { timer ->
                putJsonObject("sleep_timer") {
                    if (timer.stopAfterCurrentSong) put("after", SleepAfter.CURRENT_SONG.id)
                    if (timer.stopAtEndOfPlaylist) put("after", SleepAfter.QUEUE.id)
                    timer.remainingMs?.let { put("remaining_seconds", it / 1000) }
                }
            }
        }
    }

    private suspend fun setPlayback(arguments: JsonObject): JsonElement {
        val position = arguments.checkedInt("position_seconds", 0..Int.MAX_VALUE)
        val volume = arguments.checkedInt("volume", 0..MAX_VOLUME)
        val speed = arguments.checkedDouble("speed", SPEEDS)
        val shuffle = arguments.checkedBoolean("shuffle")
        val repeat = arguments.checkedChoice("repeat", REPEAT_MODES)
        if (listOf(position, volume, speed, shuffle, repeat).all { it == null }) {
            throw ApiException("Pass at least one of position_seconds, volume, speed, shuffle and repeat.")
        }
        if (position != null) {
            val state = playback.snapshot()
            if (state.currentSong == null) throw ApiException(NOTHING_PLAYING)
            val durationMs = state.status.durationMs
            if (durationMs > 0 && position * 1000L > durationMs) {
                throw ApiException("position_seconds is past the end of the song, which has ${durationMs / 1000} seconds.")
            }
        }
        playback.configure(
            volume = volume?.div(MAX_VOLUME.toFloat()),
            speed = speed?.toFloat(),
            shuffle = shuffle,
            repeat = repeat?.let { RepeatMode.valueOf(it.uppercase()) },
            positionMs = position?.times(1000L),
        )
        return nowPlaying()
    }

    private suspend fun setSleepTimer(arguments: JsonObject): JsonElement {
        val minutes = arguments.checkedInt("minutes", 0..MAX_SLEEP_MINUTES)
        val after = arguments.checkedChoice("after", SleepAfter.entries.map { it.id })
        if ((minutes == null) == (after == null)) throw ApiException("Pass either minutes or after.")
        if (minutes != 0 && playback.snapshot().currentSong == null) throw ApiException(NOTHING_PLAYING)
        playback.setSleepTimer(minutes?.minutes?.inWholeMilliseconds, afterQueue = after == SleepAfter.QUEUE.id)
        return nowPlaying()
    }

    private suspend fun startRadio(arguments: JsonObject): JsonElement {
        val videoId = arguments.string("video_id")
        val song =
            if (videoId == null) {
                playback.snapshot().currentSong ?: throw ApiException(NOTHING_PLAYING)
            } else {
                database.songsForVideoIds(repository, listOf(videoId)).firstOrNull() ?: throw ApiException("No song with ID $videoId.")
            }
        if (song.isLocal) throw ApiException("YouTube Music has no radio for a local file.")
        if (BlockedContent.filterPlayableSongs(listOf(song)).isEmpty()) throw ApiException("This song is blocked or unavailable.")
        playback.startRadio(song)
        return buildJsonObject { put("radio_song", song.toJson()) }
    }

    private suspend fun getQueue(arguments: JsonObject): JsonElement {
        val page = arguments.page(DEFAULT_QUEUE_PAGE, MAX_QUEUE_PAGE)
        val queue = playback.queue()
        return buildJsonObject {
            put("queue_index", queue.currentIndex)
            putPage("entries", queue.entries, page) { entry ->
                buildJsonObject {
                    put("entry_id", entry.key)
                    putSong(entry.song)
                }
            }
        }
    }

    private suspend fun addToQueue(arguments: JsonObject): JsonElement {
        val videoIds = arguments.requireVideoIds()
        val position = arguments.checkedChoice("position", QUEUE_POSITIONS)
        val songs = BlockedContent.filterPlayableSongs(database.songsForVideoIds(repository, videoIds))
        if (songs.isEmpty()) throw ApiException("There are no playable songs.")
        playback.add(songs, next = position == QUEUE_POSITIONS.first())
        return buildJsonObject { put("queued_songs", songs.size) }
    }

    private suspend fun removeFromQueue(arguments: JsonObject): JsonElement {
        val ids =
            (arguments["entry_ids"] as? JsonArray)
                ?.map { (it as? JsonPrimitive)?.longOrNull ?: throw ApiException("entry_ids must be integers.") }
                ?.takeIf { it.isNotEmpty() }
                ?: throw ApiException("Pass entry_ids.")
        return queueResult(playback.remove(ids.toSet()))
    }

    private suspend fun moveInQueue(arguments: JsonObject): JsonElement {
        val index = arguments.checkedInt("index", 0..Int.MAX_VALUE) ?: throw ApiException("Missing required argument: index")
        return queueResult(playback.move(arguments.requireEntryId(), index))
    }

    private suspend fun playFromQueue(arguments: JsonObject): JsonElement = queueResult(playback.playEntry(arguments.requireEntryId()))

    private suspend fun clearQueue(): JsonElement = queueResult(playback.clearUpcomingAndHistory())

    private suspend fun queueResult(accepted: Boolean): JsonElement {
        if (!accepted) throw ApiException("The queue changed, the entry or index is invalid, or the queue is locked. Read get_queue again.")
        return nowPlaying()
    }

    private fun JsonObject.requireEntryId(): Long =
        (this["entry_id"] as? JsonPrimitive)?.longOrNull ?: throw ApiException("Pass entry_id from get_queue.")

    private enum class PlaybackAction(
        val id: String,
    ) {
        PAUSE("pause"),
        RESUME("resume"),
        TOGGLE("toggle"),
        NEXT("next"),
        PREVIOUS("previous"),
    }

    private enum class SleepAfter(
        val id: String,
    ) {
        CURRENT_SONG("current_song"),
        QUEUE("queue"),
    }

    private companion object {
        const val DEFAULT_QUEUE_PAGE = 100
        const val MAX_QUEUE_PAGE = 500
        const val MAX_SLEEP_MINUTES = 1439
        const val MAX_VOLUME = 100
        const val NOTHING_PLAYING = "No song is loaded. Use play first."
        val QUEUE_POSITIONS = listOf("next", "end")
        val REPEAT_MODES = RepeatMode.entries.map { it.name.lowercase() }
        val SPEEDS = 0.5..2.0
    }
}
