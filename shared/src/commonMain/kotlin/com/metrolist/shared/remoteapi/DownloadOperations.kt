/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.remoteapi

import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.model.SongItem
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.math.roundToInt

enum class ApiDownloadState { DOWNLOADING, QUEUED, PAUSED, FAILED, DOWNLOADED }

class ApiDownload(
    val videoId: String,
    val title: String,
    val state: ApiDownloadState,
    val artists: String? = null,
    /** From 0 to 1, for a running download. */
    val progress: Float? = null,
)

/** The download manager of the platform. */
interface ApiDownloads {
    suspend fun list(): List<ApiDownload>

    /** Returns false when the platform refused to run downloads. */
    suspend fun start(songs: List<SongItem>): Boolean

    /** Retries the given failed downloads, or all of them. */
    suspend fun retryFailed(videoIds: Set<String>?)

    /** Drops the given unfinished downloads, or all of them. Finished ones stay. */
    suspend fun cancel(videoIds: Set<String>?)

    /** Deletes finished downloads and returns the ones that are gone. */
    suspend fun remove(videoIds: Set<String>): Set<String>
}

internal class DownloadOperations(
    private val database: MusicDatabase,
    private val repository: YouTubeRepository,
    private val downloads: ApiDownloads,
) {
    val list =
        listOf(
            ApiOperation(
                name = "list_downloads",
                description = "List the downloads with their state. Unfinished ones come first.",
                inputSchema =
                    objectSchema {
                        enumProperty("state", STATES, "Defaults to all.")
                        pageProperties(DEFAULT_PAGE, MAX_PAGE)
                    },
                effect = ApiEffect.READS,
                handler = ::listDownloads,
            ),
            ApiOperation(
                name = "download_songs",
                description = "Download songs for offline playback.",
                inputSchema = objectSchema(required = listOf("video_ids")) { videoIdsProperty("Video IDs.") },
                effect = ApiEffect.CHANGES,
                handler = ::downloadSongs,
            ),
            ApiOperation(
                name = "retry_downloads",
                description = "Retry failed downloads.",
                inputSchema = objectSchema { videoIdsProperty("Defaults to all failed downloads.") },
                effect = ApiEffect.CHANGES,
                handler = ::retryDownloads,
            ),
            ApiOperation(
                name = "cancel_downloads",
                description = "Cancel unfinished and failed downloads. Finished downloads stay.",
                inputSchema = objectSchema { videoIdsProperty("Defaults to all unfinished downloads.") },
                effect = ApiEffect.CHANGES,
                handler = ::cancelDownloads,
            ),
            ApiOperation(
                name = "remove_downloads",
                description = "Delete finished downloads from the device.",
                inputSchema = objectSchema(required = listOf("video_ids")) { videoIdsProperty("Video IDs from list_downloads.") },
                effect = ApiEffect.DELETES,
                handler = ::removeDownloads,
            ),
        )

    private suspend fun listDownloads(arguments: JsonObject): JsonElement {
        val state = arguments.checkedChoice("state", STATES)?.let { ApiDownloadState.valueOf(it.uppercase()) }
        val page = arguments.page(DEFAULT_PAGE, MAX_PAGE)
        val rows = downloads.list().filter { state == null || it.state == state }.sortedBy { it.state }
        return buildJsonObject {
            putPage("downloads", rows, page) { download ->
                buildJsonObject {
                    put("video_id", download.videoId)
                    // The platform learns the title of a new song when its download starts.
                    if (download.title.isNotBlank()) put("title", download.title)
                    download.artists?.let { put("artists", it) }
                    put("state", download.state.name.lowercase())
                    download.progress?.let { put("percent", (it * 100).roundToInt()) }
                }
            }
        }
    }

    private suspend fun downloadSongs(arguments: JsonObject): JsonElement {
        val videoIds = arguments.requireVideoIds().distinct()
        val present = downloads.list().filter { it.state != ApiDownloadState.FAILED }.mapTo(mutableSetOf()) { it.videoId }
        val wanted = videoIds.filterNot { it in present }
        val songs = database.songsForVideoIds(repository, wanted).filterNot { it.isLocal || it.isUnavailable }
        if (songs.isNotEmpty() && !downloads.start(songs)) {
            throw ApiException("The downloads could not start. Open Metrolist and try again.")
        }
        return buildJsonObject {
            put("queued_songs", songs.size)
            putIds("missing_video_ids", wanted - songs.mapTo(mutableSetOf()) { it.id })
        }
    }

    private suspend fun retryDownloads(arguments: JsonObject): JsonElement {
        val videoIds = arguments.optionalStrings("video_ids")
        val failed = matching(videoIds) { it == ApiDownloadState.FAILED }
        if (failed.isNotEmpty()) downloads.retryFailed(failed.takeIf { videoIds != null })
        return buildJsonObject { putIds("retried_video_ids", failed) }
    }

    private suspend fun cancelDownloads(arguments: JsonObject): JsonElement {
        val videoIds = arguments.optionalStrings("video_ids")
        val unfinished = matching(videoIds) { it != ApiDownloadState.DOWNLOADED }
        if (unfinished.isNotEmpty()) downloads.cancel(unfinished.takeIf { videoIds != null })
        return buildJsonObject { putIds("cancelled_video_ids", unfinished) }
    }

    private suspend fun removeDownloads(arguments: JsonObject): JsonElement {
        val videoIds = arguments.requireVideoIds().distinct()
        val finished = matching(videoIds) { it == ApiDownloadState.DOWNLOADED }
        val removed = if (finished.isEmpty()) emptySet() else downloads.remove(finished)
        return buildJsonObject {
            putIds("removed_video_ids", removed)
            putIds("failed_video_ids", finished - removed)
            putIds("missing_video_ids", videoIds - finished)
        }
    }

    /** The downloads in a wanted state, restricted to [videoIds] when given. */
    private suspend fun matching(
        videoIds: List<String>?,
        wanted: (ApiDownloadState) -> Boolean,
    ): Set<String> =
        downloads
            .list()
            .filter { wanted(it.state) && (videoIds == null || it.videoId in videoIds) }
            .mapTo(linkedSetOf()) { it.videoId }

    private companion object {
        const val DEFAULT_PAGE = 100
        const val MAX_PAGE = 500
        val STATES = ApiDownloadState.entries.map { it.name.lowercase() }
    }
}
