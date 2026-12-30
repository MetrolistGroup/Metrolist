package com.metrolist.shared.api

import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.InnerTubeHttpException
import com.metrolist.innertubex.bodyAsTextLimited
import com.metrolist.innertubex.models.PlaylistPrivacy
import com.metrolist.innertubex.models.YouTubeClient
import com.metrolist.innertubex.models.response.BrowseResponse
import com.metrolist.innertubex.models.response.CreatePlaylistResponse
import com.metrolist.shared.auth.isDelegationInstallationOf
import com.metrolist.shared.auth.isExpiredYouTubeSessionResponse
import com.metrolist.shared.auth.isVisitorPublicationOf
import com.metrolist.shared.model.PlaylistSharing
import com.metrolist.shared.model.isEditablePlaylistId
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.utils.PlaylistInvite
import com.metrolist.shared.utils.parsePlaylistInvite
import io.ktor.client.statement.HttpResponse
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.time.Duration.Companion.milliseconds

internal class PlaylistAddHttpException(
    val status: HttpStatusCode,
    val retryAfter: String?,
) : IllegalStateException("Add song failed with HTTP ${status.value}")

internal class YouTubePlaylistEdits(
    private val innerTube: InnerTube,
    private val recheckRejectedAuthentication: suspend (InnerTube.SessionSnapshot) -> Unit,
    private val playlistContainsSong: suspend (String, String) -> Boolean,
    private val onPlaylistNotFound: suspend (String) -> Unit = {},
    private val playlistMembership: YouTubePlaylistMembership,
) {
    private companion object {
        const val PLAYLIST_EDIT_THROTTLE_MS = 500L
        const val INVITE_ATTEMPTS = 5
        const val INVITE_RETRY_DELAY_MS = 4_000L
    }

    private val playlistEditMutex = Mutex()
    private var lastPlaylistEditAtMs = 0L

    private suspend fun currentEditSession(previous: InnerTube.SessionSnapshot): InnerTube.SessionSnapshot {
        currentCoroutineContext().ensureActive()
        val current = innerTube.sessionSnapshot()
        if (current != previous && !current.isDelegationInstallationOf(previous) && !current.isVisitorPublicationOf(previous)) {
            throw CancellationException("InnerTube session changed")
        }
        return current
    }

    internal suspend fun runQueuedPlaylistEdit(block: suspend () -> Unit) {
        playlistEditMutex.withLock {
            val elapsed =
                kotlin.time.Clock.System
                    .now()
                    .toEpochMilliseconds() - lastPlaylistEditAtMs
            if (elapsed in 0L until PLAYLIST_EDIT_THROTTLE_MS) {
                delay((PLAYLIST_EDIT_THROTTLE_MS - elapsed).milliseconds)
            }
            try {
                block()
            } finally {
                lastPlaylistEditAtMs =
                    kotlin.time.Clock.System
                        .now()
                        .toEpochMilliseconds()
            }
        }
    }

    internal suspend fun runSessionPlaylistEdit(
        playlistId: String,
        requireEditableId: Boolean = true,
        reconcileNotFound: Boolean = true,
        session: InnerTube.SessionSnapshot = innerTube.sessionSnapshot(),
        block: suspend (InnerTube, String, InnerTube.SessionSnapshot) -> Unit,
    ) {
        val requestTube = innerTube.createIsolatedSession(true)
        requestTube.replaceSession(
            session.cookie,
            session.visitorData,
            session.dataSyncId,
            session.authUser,
            session.useLoginForBrowse,
            session.delegatedSessionId,
        )
        try {
            require(innerTube.hasSapCookieAuth(session))
            val id = playlistId.removePrefix("VL")
            if (requireEditableId) require(id.isEditablePlaylistId())
            runQueuedPlaylistEdit {
                currentEditSession(session)
                try {
                    block(requestTube, id, session)
                } catch (error: CancellationException) {
                    throw error
                } catch (error: Exception) {
                    // The account was already checked, and signed out if YouTube confirmed the rejection.
                    if (error is YouTubeSessionExpiredException) throw error
                    currentEditSession(session)
                    if (reconcileNotFound && id.isEditablePlaylistId() &&
                        (error is PlaylistNotFoundException || (error is InnerTubeHttpException && error.status.value == 404))
                    ) {
                        onPlaylistNotFound(id)
                        throw PlaylistNotFoundException(id)
                    }
                    throw error
                }
                currentEditSession(session)
            }
        } finally {
            requestTube.close()
        }
    }

    fun canManagePlaylists(): Boolean = innerTube.hasSapCookieAuth()

    suspend fun setPlaylistSaved(
        playlistId: String,
        saved: Boolean,
    ): Result<Unit> =
        try {
            runSessionPlaylistEdit(playlistId, requireEditableId = false) { requestTube, id, _ ->
                val response =
                    if (saved) {
                        requestTube.likePlaylist(YouTubeClient.WEB_REMIX, id)
                    } else {
                        requestTube.unlikePlaylist(YouTubeClient.WEB_REMIX, id)
                    }
                check(response.status.isSuccess())
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    suspend fun createPlaylist(title: String): Result<String> =
        try {
            require(canManagePlaylists()) { "YouTube Music sign-in is required" }
            val normalizedTitle = title.trim()
            require(normalizedTitle.isNotEmpty()) { "Playlist name cannot be empty" }
            val response = innerTube.createPlaylist(YouTubeClient.WEB_REMIX, normalizedTitle)
            check(response.status.isSuccess()) { "Create playlist failed with HTTP ${response.status.value}" }
            Result.success(response.bodyLimited<CreatePlaylistResponse>(SMALL_RESPONSE_LIMIT).playlistId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    suspend fun renamePlaylist(
        playlistId: String,
        title: String,
        session: InnerTube.SessionSnapshot = innerTube.sessionSnapshot(),
    ): Result<Unit> =
        try {
            require(canManagePlaylists()) { "YouTube Music sign-in is required" }
            val normalizedTitle = title.trim()
            require(normalizedTitle.isNotEmpty()) { "Playlist name cannot be empty" }
            runSessionPlaylistEdit(playlistId, session = session) { requestTube, id, _ ->
                val response = requestTube.renamePlaylist(YouTubeClient.WEB_REMIX, id, normalizedTitle)
                if (response.status.value == 404) throw PlaylistNotFoundException(id)
                check(response.status.isSuccess()) { "Rename playlist failed with HTTP ${response.status.value}" }
                check(response.bodyLimited<JsonObject>(SMALL_RESPONSE_LIMIT)["status"]?.jsonPrimitive?.contentOrNull == "STATUS_SUCCEEDED")
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    suspend fun setPlaylistDescription(
        playlistId: String,
        description: String,
        session: InnerTube.SessionSnapshot = innerTube.sessionSnapshot(),
    ): Result<Unit> =
        try {
            require(canManagePlaylists()) { "YouTube Music sign-in is required" }
            val normalizedDescription = description.trim()
            runSessionPlaylistEdit(playlistId, session = session) { requestTube, id, _ ->
                val response = requestTube.setPlaylistDescription(YouTubeClient.WEB_REMIX, id, normalizedDescription)
                if (response.status.value == 404) throw PlaylistNotFoundException(id)
                check(response.status.isSuccess()) { "Set playlist description failed with HTTP ${response.status.value}" }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    suspend fun setPlaylistThumbnail(
        playlistId: String,
        image: ByteArray,
    ): Result<String?> =
        try {
            require(canManagePlaylists()) { "YouTube Music sign-in is required" }
            require(image.isNotEmpty()) { "Playlist cover image must not be empty" }
            var thumbnail: String? = null
            runSessionPlaylistEdit(playlistId, reconcileNotFound = false) { requestTube, id, _ ->
                val response = requestTube.setPlaylistThumbnail(YouTubeClient.WEB_REMIX, id, image)
                check(response.status.isSuccess()) { "Set playlist cover failed with HTTP ${response.status.value}" }
                thumbnail = parseEditPlaylistThumbnail(response.bodyAsTextLimited(FEED_RESPONSE_LIMIT))
            }
            Result.success(thumbnail)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    suspend fun removePlaylistThumbnail(playlistId: String): Result<String?> =
        try {
            require(canManagePlaylists()) { "YouTube Music sign-in is required" }
            var thumbnail: String? = null
            runSessionPlaylistEdit(playlistId, reconcileNotFound = false) { requestTube, id, _ ->
                val response = requestTube.removePlaylistThumbnail(YouTubeClient.WEB_REMIX, id)
                check(response.status.isSuccess()) { "Remove playlist cover failed with HTTP ${response.status.value}" }
                thumbnail =
                    parseEditPlaylistThumbnail(
                        response.bodyAsTextLimited(FEED_RESPONSE_LIMIT),
                        validateRemovalStatus = true,
                    )
            }
            Result.success(thumbnail)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    private fun parseEditPlaylistThumbnail(
        body: String,
        validateRemovalStatus: Boolean = false,
    ): String? {
        val root =
            try {
                Json.parseToJsonElement(body).jsonObject
            } catch (_: Exception) {
                return null
            }
        // Header-only edits can succeed, but an explicit rejection must not be treated as a missing image.
        if (validateRemovalStatus && "status" in root) {
            check(root["status"]?.jsonPrimitive?.contentOrNull == "STATUS_SUCCEEDED") { "Remove playlist cover was rejected" }
        }
        return try {
            val candidates =
                listOfNotNull(
                    root["newHeader"]?.jsonObject,
                    root["header"]?.jsonObject,
                    root,
                )
            candidates.firstNotNullOfOrNull(::largestThumbnailInTree)
        } catch (_: Exception) {
            null
        }
    }

    private fun largestThumbnailInTree(element: JsonObject): String? {
        var bestUrl: String? = null
        var bestWidth = -1

        fun visitThumbnails(thumbnails: JsonArray) {
            thumbnails.forEach { item ->
                val obj = item.jsonObject
                val url = obj["url"]?.jsonPrimitive?.contentOrNull ?: return@forEach
                val width = obj["width"]?.jsonPrimitive?.intOrNull ?: 0
                if (width >= bestWidth) {
                    bestWidth = width
                    bestUrl = url
                }
            }
        }

        fun visit(node: kotlinx.serialization.json.JsonElement) {
            when (node) {
                is JsonObject -> {
                    node["thumbnails"]?.jsonArray?.let(::visitThumbnails)
                    node.values.forEach(::visit)
                }

                is JsonArray -> {
                    node.forEach(::visit)
                }

                else -> {
                }
            }
        }
        visit(element)
        return bestUrl
    }

    suspend fun playlistSharing(playlistId: String): Result<PlaylistSharing> =
        try {
            val session = innerTube.sessionSnapshot()
            require(innerTube.hasSapCookieAuth(session)) { "YouTube Music sign-in is required" }
            val response = innerTube.browse(YouTubeClient.WEB_REMIX, browseId = playlistId.toPlaylistBrowseId(), setLogin = true)
            currentEditSession(session)
            check(response.status.isSuccess()) { "Load playlist sharing failed with HTTP ${response.status.value}" }
            val page = response.bodyLimited<JsonObject>(FEED_RESPONSE_LIMIT)
            Result.success(YouTubePlaylistParser.sharing(page))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    suspend fun makePlaylistUnlisted(playlistId: String): Result<Unit> =
        sharingEdit(playlistId, "Make playlist unlisted") { requestTube, id ->
            requestTube.setPlaylistPrivacy(YouTubeClient.WEB_REMIX, id, PlaylistPrivacy.UNLISTED)
        }.map { }

    /** Turns collaboration on if needed and returns a new invite link. */
    suspend fun createPlaylistInvite(playlistId: String): Result<String> {
        val session = innerTube.sessionSnapshot()
        var result = requestPlaylistInvite(playlistId, session)
        // YouTube refuses invites for a few seconds after a playlist is created or stops being private.
        repeat(INVITE_ATTEMPTS - 1) {
            if ((result.exceptionOrNull() as? InnerTubeHttpException)?.status != HttpStatusCode.BadRequest) return result
            delay(INVITE_RETRY_DELAY_MS.milliseconds)
            result = requestPlaylistInvite(playlistId, currentEditSession(session))
        }
        return result
    }

    private suspend fun requestPlaylistInvite(
        playlistId: String,
        session: InnerTube.SessionSnapshot,
    ): Result<String> =
        sharingEdit(playlistId, "Create playlist invite", session) { requestTube, id ->
            requestTube.createPlaylistCollaborationInvite(YouTubeClient.WEB_REMIX, id)
        }.mapCatching { body ->
            val link = body["collaborationInviteLink"]?.jsonPrimitive?.contentOrNull
            checkNotNull(link?.takeIf { parsePlaylistInvite(it) != null }) { "Playlist invite has no link" }
        }

    /** Turns collaboration off, which also removes the collaborators. */
    suspend fun stopPlaylistCollaboration(playlistId: String): Result<Unit> =
        sharingEdit(playlistId, "Stop playlist collaboration") { requestTube, id ->
            requestTube.stopPlaylistCollaboration(YouTubeClient.WEB_REMIX, id)
        }.map { }

    suspend fun joinPlaylistCollaboration(invite: PlaylistInvite): Result<Unit> =
        sharingEdit(invite.playlistId, "Join playlist") { requestTube, id ->
            requestTube.joinPlaylistCollaboration(YouTubeClient.WEB_REMIX, id, invite.token)
        }.map { }

    private suspend fun sharingEdit(
        playlistId: String,
        operation: String,
        session: InnerTube.SessionSnapshot = innerTube.sessionSnapshot(),
        request: suspend (InnerTube, String) -> HttpResponse,
    ): Result<JsonObject> =
        try {
            require(canManagePlaylists()) { "YouTube Music sign-in is required" }
            var body = JsonObject(emptyMap())
            runSessionPlaylistEdit(playlistId, reconcileNotFound = false, session = session) { requestTube, id, _ ->
                val response = request(requestTube, id)
                if (!response.status.isSuccess()) throw InnerTubeHttpException(operation, response.status)
                body = response.bodyLimited(SMALL_RESPONSE_LIMIT)
                val status = body["status"]?.jsonPrimitive?.contentOrNull
                if (status != "STATUS_SUCCEEDED") {
                    if (body.anyJsonText { it == "channelCreationFormEndpoint" }) throw PlaylistChannelRequiredException()
                    error("$operation failed with status ${status ?: "missing"}")
                }
            }
            Result.success(body)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    /** Removes a playlist from the account's library if it cannot be deleted, unless [ownedOnly] is set. */
    suspend fun deletePlaylist(
        playlistId: String,
        ownedOnly: Boolean = false,
        session: InnerTube.SessionSnapshot = innerTube.sessionSnapshot(),
    ): Result<Unit> =
        try {
            runSessionPlaylistEdit(
                playlistId,
                requireEditableId = false,
                reconcileNotFound = false,
                session = session,
            ) { requestTube, _, requestSession ->
                currentEditSession(requestSession)
                require(innerTube.hasSapCookieAuth(requestSession)) { "YouTube Music sign-in is required" }
                val ownershipResponse =
                    try {
                        requestTube.browse(
                            YouTubeClient.WEB_REMIX,
                            browseId = playlistId.toPlaylistBrowseId(),
                            setLogin = true,
                        )
                    } catch (e: InnerTubeHttpException) {
                        currentEditSession(requestSession)
                        if (
                            isExpiredYouTubeSessionResponse(
                                e.status.value,
                                hasAuthenticatedSession = true,
                            )
                        ) {
                            recheckRejectedAuthentication(currentEditSession(requestSession))
                            throw YouTubeSessionExpiredException()
                        }
                        if (e.status.value == 404) {
                            return@runSessionPlaylistEdit
                        }
                        throw e
                    }
                currentEditSession(requestSession)
                if (
                    isExpiredYouTubeSessionResponse(
                        ownershipResponse.status.value,
                        hasAuthenticatedSession = true,
                    )
                ) {
                    recheckRejectedAuthentication(currentEditSession(requestSession))
                    throw YouTubeSessionExpiredException()
                }
                if (ownershipResponse.status.value == 404) {
                    return@runSessionPlaylistEdit
                }
                check(ownershipResponse.status.isSuccess()) {
                    "Resolve playlist ownership failed with HTTP ${ownershipResponse.status.value}"
                }
                val ownershipBody = ownershipResponse.bodyAsTextLimited(FEED_RESPONSE_LIMIT)
                val _ = repositoryJson.decodeFromString<BrowseResponse>(ownershipBody)
                val owned =
                    ownershipBody.contains("deletePlaylistEndpoint") ||
                        ownershipBody.contains("musicPlaylistEditHeaderRenderer")
                if (ownedOnly && !owned) throw PlaylistRemovalFailedException()
                deleteRemotePlaylist(requestTube, owned, ownedOnly, playlistId, requestSession)
                currentEditSession(requestSession)
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    private suspend fun deleteRemotePlaylist(
        requestTube: InnerTube,
        owned: Boolean,
        ownedOnly: Boolean,
        playlistId: String,
        requestSession: InnerTube.SessionSnapshot,
    ) {
        suspend fun runEndpoint(isDelete: Boolean): HttpResponse =
            if (isDelete) {
                requestTube.deletePlaylist(YouTubeClient.WEB_REMIX, playlistId, requestTube.sessionSnapshot())
            } else {
                requestTube.unlikePlaylist(YouTubeClient.WEB_REMIX, playlistId, requestTube.sessionSnapshot())
            }

        fun failRemoval(
            isDelete: Boolean,
            status: Int,
        ): Nothing =
            if (isDelete) {
                error("Delete playlist failed with HTTP $status")
            } else {
                throw PlaylistRemovalFailedException()
            }

        var isDelete = owned
        repeat(2) { attempt ->
            currentEditSession(requestSession)
            val response =
                try {
                    runEndpoint(isDelete)
                } catch (e: InnerTubeHttpException) {
                    currentEditSession(requestSession)
                    if (
                        isExpiredYouTubeSessionResponse(
                            e.status.value,
                            hasAuthenticatedSession = true,
                        )
                    ) {
                        recheckRejectedAuthentication(currentEditSession(requestSession))
                        throw YouTubeSessionExpiredException()
                    }
                    if (e.status.value == 404) return
                    if (attempt == 0 && !ownedOnly && e.status.value in 400..499) {
                        isDelete = !isDelete
                        return@repeat
                    }
                    failRemoval(isDelete, e.status.value)
                }
            currentEditSession(requestSession)
            if (
                isExpiredYouTubeSessionResponse(
                    response.status.value,
                    hasAuthenticatedSession = true,
                )
            ) {
                recheckRejectedAuthentication(currentEditSession(requestSession))
                throw YouTubeSessionExpiredException()
            }
            if (response.status.value == 404) return
            if (response.status.isSuccess()) return
            if (attempt == 0 && !ownedOnly && response.status.value in 400..499) {
                isDelete = !isDelete
            } else {
                failRemoval(isDelete, response.status.value)
            }
        }
    }

    suspend fun addPlaylistToPlaylist(
        playlistId: String,
        sourcePlaylistId: String,
        session: InnerTube.SessionSnapshot,
    ): Result<Unit> =
        try {
            val destination = playlistId.removePrefix("VL")
            val source = sourcePlaylistId.removePrefix("VL")
            require(source.isNotBlank() && destination.isNotBlank() && source != destination)
            runSessionPlaylistEdit(destination, reconcileNotFound = false, session = session) { requestTube, id, _ ->
                val response = requestTube.addPlaylistToPlaylist(YouTubeClient.WEB_REMIX, id, source)
                check(response.status.isSuccess()) { "Copy playlist failed with HTTP ${response.status.value}" }
                check(response.bodyLimited<JsonObject>(SMALL_RESPONSE_LIMIT)["status"]?.jsonPrimitive?.contentOrNull == "STATUS_SUCCEEDED")
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    suspend fun addToPlaylist(
        playlistId: String,
        videoIds: List<String>,
        allowDuplicate: Boolean = true,
        session: InnerTube.SessionSnapshot = innerTube.sessionSnapshot(),
    ): Result<List<String>> =
        try {
            require(videoIds.size in 1..100)
            var setVideoIds = emptyList<String>()
            runSessionPlaylistEdit(playlistId, session = session) { requestTube, id, requestSession ->
                require(innerTube.hasSapCookieAuth(requestSession))
                currentEditSession(requestSession)
                val alreadyPresent = !allowDuplicate && playlistContainsSong(playlistId, videoIds.single())
                val current = currentEditSession(requestSession)
                if (alreadyPresent) throw PlaylistSongAlreadyPresentException()
                val before = playlistMembership.snapshot(current, id)
                val response = requestTube.addToPlaylist(YouTubeClient.WEB_REMIX, id, videoIds)
                if (response.status.value == 404) throw PlaylistNotFoundException(id)
                if (!response.status.isSuccess()) {
                    throw PlaylistAddHttpException(response.status, response.headers[HttpHeaders.RetryAfter])
                }
                val acknowledgement = response.bodyLimited<JsonObject>(SMALL_RESPONSE_LIMIT)
                val status = acknowledgement["status"]?.jsonPrimitive?.contentOrNull
                check(status == "STATUS_SUCCEEDED") { "Add song failed with status ${status ?: "missing"}" }
                setVideoIds =
                    (acknowledgement["playlistEditResults"] as? JsonArray).orEmpty().mapNotNull { result ->
                        val added = (result as? JsonObject)?.get("playlistEditVideoAddedResultData") as? JsonObject
                        (added?.get("setVideoId") as? JsonPrimitive)?.contentOrNull?.takeIf(String::isNotBlank)
                    }
                // A bare success is valid. Explicit but incomplete receipts need reconciliation before caching.
                if (videoIds.size > 1 && "playlistEditResults" in acknowledgement) {
                    check(setVideoIds.size == videoIds.size && setVideoIds.toSet().size == videoIds.size) {
                        "Incomplete playlist edit receipts"
                    }
                }
                playlistMembership.added(currentEditSession(requestSession), id, videoIds, before)
            }
            Result.success(setVideoIds)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    suspend fun movePlaylistSong(
        playlistId: String,
        setVideoId: String,
        successorSetVideoId: String?,
    ): Result<Unit> =
        try {
            runSessionPlaylistEdit(playlistId) { requestTube, id, _ ->
                val response = requestTube.movePlaylistSong(YouTubeClient.WEB_REMIX, id, setVideoId, successorSetVideoId)
                if (response.status.value == 404) throw PlaylistNotFoundException(id)
                if (!response.status.isSuccess()) {
                    val text = response.bodyAsTextLimited(1024)
                    Logger.e(
                        "PlaylistEdits",
                        "movePlaylistSong failed HTTP ${response.status.value} (playlist=$playlistId, set=$setVideoId, succ=$successorSetVideoId): $text",
                    )
                    error("Move song failed with HTTP ${response.status.value}: $text")
                }
                check(response.bodyLimited<JsonObject>(SMALL_RESPONSE_LIMIT)["status"]?.jsonPrimitive?.contentOrNull == "STATUS_SUCCEEDED")
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.e("PlaylistEdits", "movePlaylistSong exception", e)
            Result.failure(e)
        }

    suspend fun removePlaylistSong(
        playlistId: String,
        setVideoId: String,
        videoId: String,
    ): Result<Unit> =
        try {
            runSessionPlaylistEdit(playlistId) { requestTube, id, _ ->
                val response = requestTube.removePlaylistSong(YouTubeClient.WEB_REMIX, id, setVideoId, videoId)
                if (response.status.value == 404) throw PlaylistNotFoundException(id)
                check(response.status.isSuccess()) { "Remove song failed with HTTP ${response.status.value}" }
                check(response.bodyLimited<JsonObject>(SMALL_RESPONSE_LIMIT)["status"]?.jsonPrimitive?.contentOrNull == "STATUS_SUCCEEDED")
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    suspend fun removePlaylistSongs(
        playlistId: String,
        songs: List<Pair<String, String>>,
        session: InnerTube.SessionSnapshot = innerTube.sessionSnapshot(),
    ): Result<Unit> =
        try {
            if (songs.isEmpty()) return Result.success(Unit)
            runSessionPlaylistEdit(playlistId, session = session) { requestTube, id, _ ->
                val response = requestTube.removePlaylistSongs(YouTubeClient.WEB_REMIX, id, songs)
                if (response.status.value == 404) throw PlaylistNotFoundException(id)
                check(response.status.isSuccess()) { "Remove songs failed with HTTP ${response.status.value}" }
                check(response.bodyLimited<JsonObject>(SMALL_RESPONSE_LIMIT)["status"]?.jsonPrimitive?.contentOrNull == "STATUS_SUCCEEDED")
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }
}
