package com.metrolist.shared.api

import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.InnerTubeHttpException
import com.metrolist.innertubex.bodyAsTextLimited
import com.metrolist.innertubex.extraction.PlaybackTrackingData
import com.metrolist.innertubex.models.AccountInfo
import com.metrolist.innertubex.models.YouTubeClient
import com.metrolist.innertubex.models.YouTubeDataPage
import com.metrolist.innertubex.models.response.AccountsListResponse
import com.metrolist.innertubex.models.response.BrowseResponse
import com.metrolist.innertubex.models.response.GetQueueResponse
import com.metrolist.innertubex.models.response.PlayerResponse
import com.metrolist.shared.api.YouTubeRadioParser.parsePlaylistPanelItem
import com.metrolist.shared.api.YouTubeRadioParser.parseRadioQueueResponse
import com.metrolist.shared.api.YouTubeRadioParser.parseRadioResponse
import com.metrolist.shared.api.YouTubeResponseParser.asArray
import com.metrolist.shared.api.YouTubeResponseParser.asObject
import com.metrolist.shared.api.YouTubeResponseParser.browseId
import com.metrolist.shared.api.YouTubeResponseParser.cleanSubscriberCount
import com.metrolist.shared.api.YouTubeResponseParser.feedbackToken
import com.metrolist.shared.api.YouTubeResponseParser.findAllObjects
import com.metrolist.shared.api.YouTubeResponseParser.findFirstObject
import com.metrolist.shared.api.YouTubeResponseParser.longValue
import com.metrolist.shared.api.YouTubeResponseParser.parseBrowseResponse
import com.metrolist.shared.api.YouTubeResponseParser.parseIntegerCount
import com.metrolist.shared.api.YouTubeResponseParser.parseItem
import com.metrolist.shared.api.YouTubeResponseParser.parseUploadedSongItems
import com.metrolist.shared.api.YouTubeResponseParser.parseUploadedSongRenderer
import com.metrolist.shared.api.YouTubeResponseParser.playlistSuggestionReloadToken
import com.metrolist.shared.api.YouTubeResponseParser.primitiveText
import com.metrolist.shared.api.YouTubeResponseParser.runText
import com.metrolist.shared.api.YouTubeResponseParser.secondarySectionList
import com.metrolist.shared.api.YouTubeResponseParser.sectionListRenderer
import com.metrolist.shared.api.YouTubeResponseParser.songLibraryFeedbackToken
import com.metrolist.shared.api.YouTubeResponseParser.textContent
import com.metrolist.shared.api.YouTubeResponseParser.uploadShelfObjects
import com.metrolist.shared.api.musicvideo.MusicVideoCounterpart
import com.metrolist.shared.api.musicvideo.parseAllMusicVideoCounterparts
import com.metrolist.shared.api.musicvideo.parseMusicVideoCounterpart
import com.metrolist.shared.auth.YouTubeSessionState
import com.metrolist.shared.auth.YouTubeSyncState
import com.metrolist.shared.auth.invalidateYouTubeSessionIfCurrent
import com.metrolist.shared.auth.isDelegationInstallationOf
import com.metrolist.shared.auth.isExpiredYouTubeSessionResponse
import com.metrolist.shared.auth.isVisitorPublicationOf
import com.metrolist.shared.auth.saveMusicMembership
import com.metrolist.shared.auth.sessionCookieSummary
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.OfflineSongAvailability
import com.metrolist.shared.db.cachedRemotePlaylistSections
import com.metrolist.shared.db.entities.ArtistEntity
import com.metrolist.shared.db.entities.toSongItem
import com.metrolist.shared.db.isAvailableOffline
import com.metrolist.shared.db.loadCachedAlbum
import com.metrolist.shared.db.loadOfflineAlbum
import com.metrolist.shared.db.loadOfflineArtist
import com.metrolist.shared.db.loadOfflinePlaylist
import com.metrolist.shared.db.refreshYouTubeHistory
import com.metrolist.shared.db.removeUnavailableRemotePlaylist
import com.metrolist.shared.db.searchOfflineMedia
import com.metrolist.shared.db.storeAlbumPage
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.albums
import com.metrolist.shared.generated.resources.artists
import com.metrolist.shared.generated.resources.playlists
import com.metrolist.shared.generated.resources.songs
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.AlbumPage
import com.metrolist.shared.model.AlbumTiny
import com.metrolist.shared.model.ArtistItem
import com.metrolist.shared.model.ArtistPageResult
import com.metrolist.shared.model.BrowsePageData
import com.metrolist.shared.model.EpisodeItem
import com.metrolist.shared.model.HomePageData
import com.metrolist.shared.model.HomeSection
import com.metrolist.shared.model.MUSIC_VIDEO_TYPE_LIVE
import com.metrolist.shared.model.MUSIC_VIDEO_TYPE_VIDEO
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.PlaylistSharing
import com.metrolist.shared.model.PodcastItem
import com.metrolist.shared.model.PodcastPage
import com.metrolist.shared.model.RadioQueuePage
import com.metrolist.shared.model.SearchContinuation
import com.metrolist.shared.model.SearchFilter
import com.metrolist.shared.model.SearchResultPage
import com.metrolist.shared.model.SearchSuggestions
import com.metrolist.shared.model.SearchSummary
import com.metrolist.shared.model.SearchSummaryPage
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.model.isEditablePlaylistId
import com.metrolist.shared.model.isLiveType
import com.metrolist.shared.model.isPodcast
import com.metrolist.shared.model.isVideoSong
import com.metrolist.shared.model.parseDisplayCount
import com.metrolist.shared.model.playableSongs
import com.metrolist.shared.model.playlistLibraryKey
import com.metrolist.shared.model.toSongItem
import com.metrolist.shared.playlist.LibraryBookmarkMutations
import com.metrolist.shared.playlist.LibraryDeletionTracker
import com.metrolist.shared.playlist.PlaylistChanges
import com.metrolist.shared.playlist.playlistAddMutex
import com.metrolist.shared.playlist.playlistMutation
import com.metrolist.shared.playlist.reconcilePlaylistAttempts
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.state.youTubeLanguage
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.utils.PlaylistInvite
import com.metrolist.shared.utils.isLowMemoryAndroidDevice
import com.metrolist.shared.viewmodels.LIBRARY_REFRESH_TTL_MILLIS
import com.metrolist.shared.youtube.logging.YtLogger
import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import io.ktor.client.plugins.ResponseException
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.isSuccess
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.cancel
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.serialization.decodeFromString
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.jetbrains.compose.resources.getString
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds

internal const val SMALL_RESPONSE_LIMIT = 2 * 1024 * 1024
internal const val PLAYER_NEXT_RESPONSE_LIMIT = 4 * 1024 * 1024
internal const val FEED_RESPONSE_LIMIT = 16 * 1024 * 1024
private const val PLAYLIST_EDITABILITY_CONCURRENCY = 6
private const val FEED_DECODE_CONCURRENCY = 2
private const val COUNTERPART_CACHE_TTL_MS = 30L * 24 * 60 * 60 * 1000

internal class YouTubeSessionExpiredException : Exception()

class PlaylistRemovalFailedException : Exception()

class PlaylistSongAlreadyPresentException : Exception()

private class MissingPlaylistContentsException : IllegalStateException("Missing playlist contents")

internal val repositoryJson =
    Json {
        ignoreUnknownKeys = true
        explicitNulls = false
    }

internal var responseDecodeDispatcher: CoroutineDispatcher = Dispatchers.Default

// InnerTube already holds the response bytes. Limit how many also hold the text and JSON tree at once.
private val feedDecodes = Semaphore(FEED_DECODE_CONCURRENCY)

// InnerTube buffers the entire page before the feed decode limit applies.
private val playlistLookups by lazy {
    Semaphore(if (isLowMemoryAndroidDevice) 1 else PLAYLIST_EDITABILITY_CONCURRENCY)
}

internal suspend inline fun <reified T> HttpResponse.bodyLimited(maxBytes: Int): T =
    if (maxBytes == FEED_RESPONSE_LIMIT) {
        feedDecodes.withPermit { decodeBody<T>(maxBytes) }
    } else {
        decodeBody<T>(maxBytes)
    }

private suspend inline fun <reified T> HttpResponse.decodeBody(maxBytes: Int): T {
    val text = bodyAsTextLimited(maxBytes)
    return withContext(responseDecodeDispatcher) {
        if (T::class == JsonObject::class) decodeYouTubeJson(text) as T else repositoryJson.decodeFromString(text)
    }
}

data class YouTubeHistoryEntry(
    val song: SongItem,
    val playedText: String,
    val feedbackToken: String?,
)

data class YouTubeHistoryResult(
    val entries: List<YouTubeHistoryEntry>,
    val complete: Boolean,
)

data class YouTubeSearchHistoryEntry(
    val query: String,
    val feedbackToken: String?,
)

data class SongPlayerInformation(
    val title: String? = null,
    val artist: String? = null,
    val thumbnail: String? = null,
    val durationSeconds: Long? = null,
    val viewCount: Long? = null,
    val musicVideoType: String? = null,
    val isLive: Boolean = false,
)

data class SongWatchInformation(
    val artist: String? = null,
    val subscriberCount: String? = null,
    val likeCount: Long? = null,
    val viewCount: Long? = null,
    val uploadDate: String? = null,
    val description: String? = null,
)

internal data class SongVoteBatchResult(
    val authenticated: Boolean,
    val succeededIds: List<String>,
)

data class UploadSongResult(
    val success: Boolean,
    val failure: UploadFailure? = null,
    val httpStatus: Int? = null,
)

enum class UploadFailure {
    SIGN_IN_REQUIRED,
    UNSUPPORTED_TYPE,
    EMPTY_FILE,
    TOO_LARGE,
    ALREADY_UPLOADED,
    HTTP,
    UNKNOWN,
}

data class LibraryItemsResult(
    val items: List<YTItem>,
    val complete: Boolean,
    val unresolvedPlaylistEditabilityIds: Set<String> = emptySet(),
    val uploadedSongs: List<SongItem>? = null,
)

fun Map<String, List<YTItem>>.playlistSongs(): List<SongItem> {
    val songs = playlistSongOccurrences()
    val playlist = get("header")?.filterIsInstance<PlaylistItem>()?.firstOrNull()
    if (playlist?.id?.isMixPlaylistId() == true) return songs.distinctBy { it.id }
    val seen = mutableSetOf<List<Any?>>()
    return songs.filter {
        if (it.playlistSetVideoId == null && it.playlistLocalMappingId == null && it.playlistAddedOrder == null) {
            true
        } else {
            seen.add(listOf(it.id, it.playlistSetVideoId, it.playlistLocalMappingId, it.playlistAddedOrder))
        }
    }
}

internal fun Map<String, List<YTItem>>.playlistSongOccurrences(): List<SongItem> {
    val namedTracks = (get("Tracks").orEmpty() + get("Continuation").orEmpty()).playableSongs()
    if (namedTracks.isNotEmpty()) return namedTracks

    return entries
        .filterNot { (section) ->
            section.equals("header", ignoreCase = true) || section.contains("suggest", ignoreCase = true)
        }.flatMap { (_, items) -> items.playableSongs() }
}

fun Map<String, List<YTItem>>.playlistSuggestions(): List<SongItem> {
    val playlistSongIds = playlistSongs().mapTo(mutableSetOf()) { it.id }
    return entries
        .asSequence()
        .filter { (title) -> title.contains("suggest", ignoreCase = true) }
        .flatMap { (_, items) -> items.asSequence().filterIsInstance<SongItem>() }
        .filterNot { it.id in playlistSongIds }
        .distinctBy { it.id }
        .toList()
}

private const val PLAYLIST_RECOMMENDATION_BATCH_SIZE = 6

fun playlistRecommendationBatch(
    candidates: List<SongItem>,
    playlistSongs: List<SongItem>,
    shownIds: Set<String> = emptySet(),
): List<SongItem> {
    val excluded = playlistSongs.mapTo(shownIds.toMutableSet()) { it.id }
    return candidates
        .asSequence()
        .filter { !it.isUnavailable && excluded.add(it.id) }
        .take(PLAYLIST_RECOMMENDATION_BATCH_SIZE)
        .toList()
}

internal fun podcastLikePlaylistId(podcastId: String): String = podcastId.removePrefix("VL").removePrefix("MPSP")

internal data class SearchContinuationShelf(
    val items: List<JsonObject>,
    val continuation: String?,
)

internal fun JsonObject.searchContinuationShelf(): SearchContinuationShelf? {
    val shelf =
        this["continuationContents"]
            ?.jsonObject
            ?.get("musicShelfContinuation")
            ?.jsonObject
            ?: return null
    val contents = shelf["contents"]?.jsonArray.orEmpty().map { it.jsonObject }
    val continuation = shelf.findContinuationToken()
    return SearchContinuationShelf(
        items = contents.filterNot { "continuationItemRenderer" in it },
        continuation = continuation,
    )
}

class YouTubeRepository(
    private val innerTube: InnerTube,
    private val databaseProvider: () -> MusicDatabase? = { null },
    private val offlineSongAvailabilityProvider: () -> OfflineSongAvailability? = { null },
    private val nowMs: () -> Long = { Clock.System.now().toEpochMilliseconds() },
) {
    companion object {
        private const val TAG = "YouTubeRepository"
        private const val UPLOAD_TRACKS_BROWSE_ID = "FEmusic_library_privately_owned_tracks"
        private const val MAX_UPLOAD_BYTES = 314_572_800L
        private const val HTTP_CONFLICT = 409
        private const val UPLOAD_PROCESSING_POLLS = 12
        private val UPLOAD_PROCESSING_POLL_INTERVAL = 10.seconds
        val SUPPORTED_UPLOAD_EXTENSIONS = setOf("mp3", "m4a", "wma", "flac", "ogg", "opus")
    }

    class PlaybackTrackingSession internal constructor(
        internal val snapshot: InnerTube.SessionSnapshot,
    ) {
        internal fun canReportTo(current: InnerTube.SessionSnapshot): Boolean =
            current == snapshot || current.isVisitorPublicationOf(snapshot)
    }

    private val playlistMembership = YouTubePlaylistMembership(nowMs)
    private val playlistEdits =
        YouTubePlaylistEdits(
            innerTube,
            { recheckRejectedAuthentication(it) },
            { playlistId, songId -> playlistContainsSong(playlistId, songId, allowOfflineFallback = false) },
            ::onPlaylistNotFound,
            playlistMembership,
        )

    private suspend fun onPlaylistNotFound(id: String) {
        playlistMembership.invalidate(innerTube.sessionSnapshot(), id)
        LibraryDeletionTracker.trackDeletedPlaylist(id)
        databaseProvider()?.removeUnavailableRemotePlaylist(id)
    }

    var lastAccountInfo: AccountInfo? = null

    fun setCookie(cookie: String?) {
        innerTube.cookie = cookie
    }

    suspend fun getAccountInfo(publishExpiredSessionNotice: Boolean = true): AccountInfo? {
        val requestSession = innerTube.sessionSnapshot()

        fun failed() {
            if (publishExpiredSessionNotice && innerTube.hasSapCookieAuth(requestSession) &&
                innerTube.sessionSnapshot() == requestSession
            ) {
                YouTubeSyncState.failed("account") { if (innerTube.sessionSnapshot() == requestSession) getAccountInfo() }
            }
        }
        return try {
            var menu = readAccountMenu(requestSession)
            if (menu.rejection != null) {
                delay(1.seconds)
                requireCurrentSession(requestSession)
                menu = readAccountMenu(requestSession)
            }
            menu.rejection?.let { reason ->
                expireSession(requestSession, reason, publishExpiredSessionNotice)
                return null
            }
            val raw =
                menu.body ?: run {
                    failed()
                    return null
                }
            val (info, membership) = withContext(responseDecodeDispatcher) { parseAccountInfoResponse(raw) to parseMusicMembership(raw) }
            if (innerTube.sessionSnapshot() != requestSession) throw CancellationException("YouTube session changed")
            if (info != null) {
                YtLogger.w(TAG, "Account menu membership=$membership")
                requestSession.saveMusicMembership(membership)
                lastAccountInfo = info
                if (publishExpiredSessionNotice) YouTubeSyncState.succeeded("account")
            } else {
                YtLogger.w(TAG, "getAccountInfo: active account details unavailable")
                failed()
            }
            info
        } catch (e: CancellationException) {
            if (canRetrySessionRead(requestSession)) return getAccountInfo(publishExpiredSessionNotice)
            throw e
        } catch (e: Exception) {
            YtLogger.e(TAG, "getAccountInfo failed type=${e::class.simpleName}")
            failed()
            null
        }
    }

    /** [rejection] says how YouTube refused the credentials; a null [body] without it means the check was inconclusive. */
    private class AccountMenu(
        val body: String?,
        val rejection: String?,
    )

    private suspend fun readAccountMenu(session: InnerTube.SessionSnapshot): AccountMenu {
        val response = innerTube.accountMenu(YouTubeClient.WEB_REMIX)
        requireCurrentSession(session)
        val status = response.status
        YtLogger.w(
            TAG,
            "Account menu status=${status.value} authUser=${session.authUser} " +
                "hasDataSyncId=${!session.dataSyncId.isNullOrBlank()}",
        )
        val authenticated = innerTube.hasSapCookieAuth(session)
        if (!status.isSuccess()) {
            response.bodyAsChannel().cancel()
            // A 403 can deny this request even when the account is still signed in.
            val rejected = isExpiredYouTubeSessionResponse(status.value, authenticated)
            return AccountMenu(body = null, rejection = "HTTP ${status.value}".takeIf { rejected })
        }
        val body = response.bodyAsTextLimited(SMALL_RESPONSE_LIMIT)
        val signedOut = authenticated && repositoryJson.parseToJsonElement(body).jsonObject.isYouTubeLoggedOut()
        return AccountMenu(body, rejection = "signed-out response".takeIf { signedOut })
    }

    suspend fun getAccountsList(publishExpiredSessionNotice: Boolean = true): List<AccountsListResponse.Account> {
        var status: Int? = null
        val requestSession = innerTube.sessionSnapshot()
        return try {
            // Use the www channel switcher, as the legacy app does; the Music host left testers with only the active account.
            val httpResponse = innerTube.accountsList(YouTubeClient.WEB)
            status = httpResponse.status.value
            val responseSession = requireVisitorCompatibleSession(requestSession)
            YtLogger.w(TAG, "Accounts list status=$status")
            if (!httpResponse.status.isSuccess()) {
                httpResponse.bodyAsChannel().cancel()
                if (isExpiredYouTubeSessionResponse(status, innerTube.hasSapCookieAuth(responseSession))) {
                    recheckRejectedAuthentication(responseSession, publishExpiredSessionNotice)
                }
                return emptyList()
            }
            val raw = httpResponse.bodyAsTextLimited(SMALL_RESPONSE_LIMIT)
            val accounts = withContext(responseDecodeDispatcher) { parseAccountsListResponse(raw) }
            requireVisitorCompatibleSession(requestSession)
            YtLogger.w(TAG, "Accounts list status=$status parsed=${accounts.size}")
            accounts
        } catch (e: CancellationException) {
            if (canRetrySessionRead(requestSession)) return getAccountsList(publishExpiredSessionNotice)
            throw e
        } catch (error: Exception) {
            YtLogger.e(TAG, "Accounts list failed status=$status type=${error::class.simpleName}")
            emptyList()
        }
    }

    private suspend fun requireVisitorCompatibleSession(requestSession: InnerTube.SessionSnapshot): InnerTube.SessionSnapshot {
        currentCoroutineContext().ensureActive()
        val current = innerTube.sessionSnapshot()
        if (current != requestSession &&
            !current.isVisitorPublicationOf(requestSession)
        ) {
            throw CancellationException("YouTube session changed")
        }
        return current
    }

    private fun requireCurrentSession(requestSession: InnerTube.SessionSnapshot) {
        if (innerTube.sessionSnapshot() != requestSession) throw CancellationException("YouTube session changed")
    }

    private suspend fun canRetrySessionRead(requestSession: InnerTube.SessionSnapshot): Boolean {
        currentCoroutineContext().ensureActive()
        val current = innerTube.sessionSnapshot()
        return current.isDelegationInstallationOf(requestSession) || current.isVisitorPublicationOf(requestSession)
    }

    private fun currentPageSession(previous: InnerTube.SessionSnapshot): InnerTube.SessionSnapshot {
        val current = innerTube.sessionSnapshot()
        if (current != previous && !current.isDelegationInstallationOf(previous) && !current.isVisitorPublicationOf(previous)) {
            throw CancellationException("YouTube session changed")
        }
        return current
    }

    private fun expireSession(
        session: InnerTube.SessionSnapshot,
        reason: String,
        publishExpiredSessionNotice: Boolean,
    ) {
        YtLogger.w(TAG, "YouTube refused the session twice reason=$reason ${session.cookie.orEmpty().sessionCookieSummary()}")
        if (!invalidateYouTubeSessionIfCurrent(innerTube, session)) return
        lastAccountInfo = null
        if (publishExpiredSessionNotice) {
            YtLogger.w(TAG, "YouTube session ended; prompting user for re-login")
            YouTubeSessionState.notifyExpiredSession()
        }
    }

    private suspend fun readAccountBrowse(
        session: InnerTube.SessionSnapshot,
        endpoint: String,
        continuation: Boolean = false,
        voteRevision: Long = SongLikeState.voteObservationRevision(),
        request: suspend () -> HttpResponse,
    ): BrowseResponse =
        withContext(responseDecodeDispatcher) {
            requireCurrentSession(session)
            val response =
                try {
                    request()
                } catch (error: InnerTubeHttpException) {
                    requireCurrentSession(session)
                    YtLogger.w(TAG, "Account browse endpoint=$endpoint continuation=$continuation status=${error.status.value}")
                    if (innerTube.hasSapCookieAuth(session) && error.status.value in setOf(401, 403)) getAccountInfo()
                    throw error
                }
            requireCurrentSession(session)
            YtLogger.w(
                TAG,
                "Account browse endpoint=$endpoint continuation=$continuation status=${response.status.value} " +
                    "authenticated=${innerTube.hasSapCookieAuth(session)} authUser=${session.authUser} " +
                    "hasDataSyncId=${!session.dataSyncId.isNullOrBlank()} hl=${session.locale.hl} gl=${session.locale.gl}",
            )
            if (innerTube.hasSapCookieAuth(session) && response.status.value in setOf(401, 403)) {
                getAccountInfo()
                throw IllegalStateException("Account browse rejected: $endpoint HTTP ${response.status.value}")
            }
            check(response.status.isSuccess()) { "Account browse failed: $endpoint HTTP ${response.status.value}" }
            try {
                val raw = response.bodyLimited<JsonObject>(FEED_RESPONSE_LIMIT)
                requireCurrentSession(session)
                if (innerTube.hasSapCookieAuth(session) && raw.isYouTubeLoggedOut()) {
                    recheckRejectedAuthentication(session)
                    throw YouTubeSessionExpiredException()
                }
                if (innerTube.hasSapCookieAuth(session)) reconcileSongVotes(raw, voteRevision)
                repositoryJson.decodeFromJsonElement<BrowseResponse>(raw)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                YtLogger.e(
                    TAG,
                    "Account browse endpoint=$endpoint continuation=$continuation " +
                        "decode failed type=${error::class.simpleName}",
                )
                throw error
            }
        }

    // Only the account menu decides that a session is over. One endpoint can answer 401 while the account still works.
    private suspend fun recheckRejectedAuthentication(
        session: InnerTube.SessionSnapshot,
        publishExpiredSessionNotice: Boolean = true,
    ) {
        requireCurrentSession(session)
        getAccountInfo(publishExpiredSessionNotice)
    }

    private val browseOperations = YouTubeBrowseOperations(innerTube) { recheckRejectedAuthentication(it) }

    suspend fun getHomePageData(
        params: String? = null,
        browseId: String = "FEmusic_home",
        setLogin: Boolean = innerTube.useLoginForBrowse,
    ): HomePageData = browseOperations.getHomePageData(params, browseId, setLogin)

    internal fun browseUsesLogin(browseId: String?): Boolean =
        innerTube.useLoginForBrowse || browseId?.startsWith("FEmusic_library") == true ||
            browseId?.startsWith("FEmusic_moods_and_genres") == true || browseId == "VLSE" || browseId == "VLRDPN"

    suspend fun getBrowsePageData(
        browseId: String,
        params: String? = null,
        title: String? = null,
        loadAllPages: Boolean = true,
        hideAiLabeled: Boolean = true,
    ): BrowsePageData = browseOperations.getBrowsePageData(browseId, params, title, loadAllPages, hideAiLabeled)

    suspend fun getHomeSectionsContinuation(
        token: String,
        isPersonal: Boolean = false,
        loadAllPages: Boolean = true,
        visitorData: String? = null,
        hideAiLabeled: Boolean = true,
    ): Pair<List<HomeSection>, String?> =
        browseOperations.getHomeSectionsContinuation(token, isPersonal, loadAllPages, visitorData, hideAiLabeled)

    suspend fun getBrowseShelfContinuation(
        token: String,
        setLogin: Boolean = innerTube.useLoginForBrowse,
        visitorData: String? = null,
    ): YouTubeDataPage<YTItem> = browseOperations.getBrowseShelfContinuation(token, setLogin, visitorData)

    suspend fun getCompleteLibraryItemsResult(force: Boolean = true): LibraryItemsResult {
        val requestSession = innerTube.sessionSnapshot()
        if (!innerTube.hasSapCookieAuth(requestSession)) return LibraryItemsResult(emptyList(), complete = true)
        val results =
            coroutineScope {
                listOf(
                    UPLOAD_TRACKS_BROWSE_ID,
                    "FEmusic_liked_videos",
                    "FEmusic_liked_albums",
                    "FEmusic_library_corpus_artists",
                    "FEmusic_liked_playlists",
                ).map { browseId ->
                    async {
                        try {
                            Result.success(
                                if (browseId == "FEmusic_liked_playlists") {
                                    getPlaylistLibraryResult(requestSession)
                                } else if (browseId == UPLOAD_TRACKS_BROWSE_ID) {
                                    LibraryItemsResult(
                                        getLibraryUploadSongsResult(limit = null, force = force).getOrThrow(),
                                        complete = true,
                                    )
                                } else {
                                    getAllBrowseItems(browseId, requestSession = requestSession, includeRecommendations = false).let {
                                        LibraryItemsResult(it.items, it.complete)
                                    }
                                },
                            )
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            YtLogger.e(TAG, "Library sync endpoint=$browseId failed type=${e::class.simpleName}")
                            Result.failure(e)
                        }
                    }
                }.awaitAll()
            }
        requireCurrentSession(requestSession)
        val unresolvedPlaylistEditabilityIds =
            results.flatMap { it.getOrNull()?.unresolvedPlaylistEditabilityIds.orEmpty() }.toMutableSet()
        val resolvedPlaylists =
            results
                .last()
                .getOrNull()
                ?.items
                .orEmpty()
                .associateBy { it.id }
        val items =
            results.flatMap { it.getOrNull()?.items.orEmpty() }.distinctBy { it.id }.map { item ->
                resolvedPlaylists[item.id] ?: if (item is PlaylistItem && item.isUserPlaylist()) {
                    item
                        .withResolvedEditability(requestSession)
                        .also {
                            if (!it.resolved) unresolvedPlaylistEditabilityIds += item.id
                        }.playlist
                } else {
                    item
                }
            }
        requireCurrentSession(requestSession)
        val uploadedSongs =
            results
                .first()
                .getOrNull()
                ?.items
                ?.filterIsInstance<SongItem>()
        val uploadedIds = uploadedSongs?.mapTo(mutableSetOf()) { it.id }
        return LibraryItemsResult(
            items = items.filterNot { it is SongItem && it.isUploaded && uploadedIds != null && it.id !in uploadedIds },
            complete = results.all { it.getOrNull()?.complete == true },
            unresolvedPlaylistEditabilityIds = unresolvedPlaylistEditabilityIds,
            uploadedSongs = uploadedSongs,
        )
    }

    private suspend fun getAllBrowseItems(
        browseId: String,
        params: String? = null,
        requestSession: InnerTube.SessionSnapshot = innerTube.sessionSnapshot(),
        includeRecommendations: Boolean = true,
        missingContentsIsEmpty: Boolean = false,
    ): PaginationResult<YTItem> {
        val voteRevision = SongLikeState.voteObservationRevision()
        requireCurrentSession(requestSession)
        val firstResponse =
            readAccountBrowse(requestSession, browseId, voteRevision = voteRevision) {
                innerTube.browse(YouTubeClient.WEB_REMIX, browseId = browseId, params = params, setLogin = true)
            }
        if (firstResponse.contents == null && missingContentsIsEmpty) return PaginationResult(emptyList(), complete = true)
        check(firstResponse.contents != null) { "Missing library contents: $browseId" }
        val first = parseBrowseResponse(firstResponse, includeRecommendations = includeRecommendations)
        requireCurrentSession(requestSession)
        return collectPages(
            initial = ParsedPage(first.sections.values.flatten(), first.continuation, first.continuationAmbiguous),
            maxRequests = Int.MAX_VALUE,
        ) { continuation ->
            val continuationRevision = SongLikeState.voteObservationRevision()
            requireCurrentSession(requestSession)
            val nextResponse =
                readBrowseContinuation {
                    readAccountBrowse(requestSession, browseId, continuation = true, voteRevision = continuationRevision) {
                        innerTube.browse(YouTubeClient.WEB_REMIX, continuation = continuation, setLogin = true)
                    }
                }
            val next = parseBrowseResponse(nextResponse, includeRecommendations = includeRecommendations)
            requireCurrentSession(requestSession)
            ParsedPage(next.sections.values.flatten(), next.continuation, next.continuationAmbiguous)
        }
    }

    suspend fun getLibraryUploadSongs(limit: Int? = 100): List<SongItem> = getLibraryUploadSongsResult(limit).getOrDefault(emptyList())

    private class UploadRefresh(
        val session: InnerTube.SessionSnapshot,
        val completion: CompletableDeferred<Result<List<SongItem>>> = CompletableDeferred(),
        var completedAt: Long? = null,
    )

    private val uploadRefreshLock = SynchronizedObject()
    private var uploadRefresh: UploadRefresh? = null

    private fun invalidateUploadedSongs() = synchronized(uploadRefreshLock) { uploadRefresh = null }

    suspend fun getLibraryUploadSongsResult(
        limit: Int? = 100,
        force: Boolean = true,
    ): Result<List<SongItem>> {
        if (limit != null) return loadLibraryUploadSongs(limit)
        val session = innerTube.sessionSnapshot()
        while (true) {
            currentCoroutineContext().ensureActive()
            requireCurrentSession(session)
            val (refresh, ownsRefresh) =
                synchronized(uploadRefreshLock) {
                    val active = uploadRefresh?.takeIf { it.session == session }
                    val age = active?.completedAt?.let { nowMs() - it }
                    if (active != null && (age == null || (!force && age in 0 until LIBRARY_REFRESH_TTL_MILLIS))) {
                        active to false
                    } else {
                        UploadRefresh(session).also { uploadRefresh = it } to true
                    }
                }
            if (!ownsRefresh) {
                try {
                    return refresh.completion.await().also { requireCurrentSession(session) }
                } catch (e: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    requireCurrentSession(session)
                    continue
                }
            }
            try {
                val result = loadLibraryUploadSongs(limit = null)
                requireCurrentSession(session)
                currentCoroutineContext().ensureActive()
                synchronized(uploadRefreshLock) {
                    if (uploadRefresh !== refresh) throw CancellationException("Uploads changed during refresh")
                    if (result.isSuccess) refresh.completedAt = nowMs() else uploadRefresh = null
                }
                refresh.completion.complete(result)
                return result
            } finally {
                if (!refresh.completion.isCompleted) {
                    synchronized(uploadRefreshLock) {
                        if (uploadRefresh === refresh) uploadRefresh = null
                    }
                    refresh.completion.cancel()
                }
            }
        }
    }

    private suspend fun loadLibraryUploadSongs(limit: Int?): Result<List<SongItem>> =
        try {
            if (limit == 0) return Result.success(emptyList())
            val requestSession = innerTube.sessionSnapshot()
            check(innerTube.hasSapCookieAuth(requestSession)) { "Upload browse requires authentication" }

            suspend fun browseUploads(continuation: String? = null): BrowseResponse {
                requireCurrentSession(requestSession)
                return readAccountBrowse(requestSession, UPLOAD_TRACKS_BROWSE_ID, continuation != null) {
                    innerTube.browse(
                        YouTubeClient.WEB_REMIX,
                        browseId = UPLOAD_TRACKS_BROWSE_ID.takeIf { continuation == null },
                        continuation = continuation,
                        setLogin = true,
                    )
                }.also { requireCurrentSession(requestSession) }
            }
            val songs = mutableListOf<SongItem>()
            val response = browseUploads()
            check(response.contents != null) { "Missing upload library contents" }
            val shelves = response.uploadShelfObjects()
            shelves.forEach { shelf ->
                songs += parseUploadedSongItems(shelf["contents"].asArray())
            }
            if (songs.isEmpty()) {
                val roots =
                    listOfNotNull(
                        response.contents?.singleColumnBrowseResultsRenderer,
                        response.contents?.twoColumnBrowseResultsRenderer,
                        response.contents?.sectionListRenderer,
                    )
                roots.forEach { root ->
                    root.findAllObjects("musicResponsiveListItemRenderer").forEach { renderer ->
                        parseUploadedSongRenderer(renderer)?.let(songs::add)
                    }
                }
            }

            fun uploadContinuation(page: BrowseResponse): String? {
                val tokens =
                    page.uploadShelfObjects().flatMap { it.findContinuationTokens() }.toSet() +
                        parseBrowseResponse(page).continuationBranches.map { it.token }
                check(tokens.size <= 1) { "Ambiguous upload continuations" }
                return tokens.singleOrNull()
            }
            var continuation = uploadContinuation(response)
            val seen = mutableSetOf<String>()
            while (continuation != null && (limit == null || songs.size < limit)) {
                check(seen.add(continuation)) { "Upload continuation cycle" }
                val continuationResponse = readBrowseContinuation { browseUploads(continuation) }
                val continuationShelves = continuationResponse.uploadShelfObjects()
                check(continuationShelves.isNotEmpty()) { "Missing upload continuation shelf" }
                continuationShelves.forEach { shelf ->
                    songs += parseUploadedSongItems(shelf["contents"].asArray())
                }
                continuation = uploadContinuation(continuationResponse)
            }

            val distinctSongs = songs.distinctBy { it.id }
            Result.success(if (limit == null) distinctSongs else distinctSongs.take(limit))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            YtLogger.e(TAG, "getLibraryUploadSongs failed type=${e::class.simpleName ?: "unknown"}")
            Result.failure(e)
        }

    internal suspend fun awaitProcessedUpload(
        knownIds: Set<String>,
        requireAccount: () -> Unit,
        onUpdate: suspend (List<SongItem>) -> Unit,
    ) {
        repeat(UPLOAD_PROCESSING_POLLS) {
            delay(UPLOAD_PROCESSING_POLL_INTERVAL)
            requireAccount()
            val songs =
                try {
                    getLibraryUploadSongsResult(limit = null).getOrNull() ?: return@repeat
                } catch (_: CancellationException) {
                    // A later upload can invalidate this cache read without cancelling the queue.
                    currentCoroutineContext().ensureActive()
                    requireAccount()
                    return@repeat
                }
            requireAccount()
            if (songs.any { it.id !in knownIds }) onUpdate(songs)
        }
    }

    private suspend fun offlineArtist(channelId: String): ArtistPageResult =
        databaseProvider()
            ?.loadOfflineArtist(channelId, offlineSongAvailabilityProvider()?.songIds())
            ?.let(BlockedContent::filterArtistPage) ?: ArtistPageResult(emptyMap())

    suspend fun getArtist(channelId: String): ArtistPageResult {
        val requestSession = innerTube.sessionSnapshot()
        if (!PlaybackNetworkStateStore.current.connected || ArtistEntity.isUnlinkedId(channelId)) return offlineArtist(channelId)
        var failureStage = "artist_browse"
        var httpStatus: Int? = null
        return try {
            val response = innerTube.browse(YouTubeClient.WEB_REMIX, browseId = channelId, setLogin = true)
            httpStatus = response.status.value
            failureStage = "artist_response"
            YouTubeArtistParser
                .parseArtist(response.bodyLimited<BrowseResponse>(FEED_RESPONSE_LIMIT), channelId)
                .also { requireVisitorCompatibleSession(requestSession) }
        } catch (e: CancellationException) {
            if (canRetrySessionRead(requestSession)) return getArtist(channelId)
            throw e
        } catch (error: Exception) {
            YtLogger.e(TAG, "getArtist failed type=${error::class.simpleName ?: "unknown"}")
            PlaybackEventLog.error(
                kind = PlaybackEventKind.NETWORK,
                message = "Artist page request or response handling failed.",
                details =
                    mapOf(
                        "failureStage" to failureStage,
                        "httpStatus" to ((error as? InnerTubeHttpException)?.status?.value ?: httpStatus)?.toString().orEmpty(),
                    ),
                error = error,
            )
            offlineArtist(channelId).takeIf { it.sections.isNotEmpty() } ?: throw error
        }
    }

    suspend fun getArtistSongs(
        channelId: String,
        page: ArtistPageResult? = null,
        onFailure: suspend () -> Unit = {},
    ): List<SongItem> =
        try {
            val artistPage = page ?: getArtist(channelId)
            if (ArtistEntity.isUnlinkedId(channelId)) {
                // These pages list stored songs only, including the videos that loadArtistSongs drops.
                artistPage.sections.values
                    .flatten()
                    .filterIsInstance<SongItem>()
            } else {
                loadArtistSongs(artistPage) { browseId, params ->
                    val result = getAllBrowseItems(browseId, params)
                    check(result.complete) { "Artist songs pagination ended before the final page" }
                    result.items
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            onFailure()
            emptyList()
        }

    suspend fun getPlaylist(
        playlistId: String,
        applyContentFilters: Boolean = true,
        allowOfflineFallback: Boolean = true,
        useLocalCache: Boolean = false,
    ): Map<String, List<YTItem>> =
        getPlaylistResult(playlistId, applyContentFilters, allowOfflineFallback, useLocalCache).getOrDefault(emptyMap())

    suspend fun getPlaylistResult(
        playlistId: String,
        applyContentFilters: Boolean = true,
        allowOfflineFallback: Boolean = true,
        useLocalCache: Boolean = false,
    ): Result<Map<String, List<YTItem>>> =
        try {
            val initial = getPlaylistPageData(playlistId, applyContentFilters, useLocalCache)
            check(!initial.isOffline || allowOfflineFallback) { "Playlist is only available offline" }
            Result.success(completePlaylistPage(initial, applyContentFilters).sections)
        } catch (e: CancellationException) {
            throw e
        } catch (error: Exception) {
            YtLogger.e(TAG, "getPlaylist failed type=${error::class.simpleName ?: "unknown"}")
            Result.failure(error)
        }

    suspend fun getPlaylistPageData(
        playlistId: String,
        applyContentFilters: Boolean = true,
        useLocalCache: Boolean = false,
        removeUnavailablePlaylistOnNotFound: Boolean = true,
    ): PlaylistPage {
        val id = playlistId.toPlaylistBrowseId()
        val voteRevision = SongLikeState.voteObservationRevision()
        val requestSession = innerTube.sessionSnapshot()
        val membershipSnapshot = if (applyContentFilters) null else playlistMembership.snapshot(requestSession, playlistId)
        if (!PlaybackNetworkStateStore.current.connected) {
            databaseProvider()
                ?.loadOfflinePlaylist(playlistId, offlineSongAvailabilityProvider()?.songIds(), fallBackToAllSongs = true)
                ?.let { sections ->
                    return PlaylistPage(
                        if (applyContentFilters) BlockedContent.filterItemSections(sections) else sections,
                        emptyList(),
                        emptySet(),
                        requestSession,
                        isOffline = true,
                    )
                }
        }
        return try {
            requireCurrentSession(requestSession)
            if (useLocalCache && PlaybackNetworkStateStore.current.connected) {
                databaseProvider()
                    ?.cachedRemotePlaylistSections(playlistId)
                    ?.let { sections ->
                        requireCurrentSession(requestSession)
                        return PlaylistPage(
                            if (applyContentFilters) BlockedContent.filterItemSections(sections) else sections,
                            emptyList(),
                            emptySet(),
                            requestSession,
                            isOffline = false,
                        )
                    }
            }
            val httpResponse =
                innerTube
                    .browse(
                        YouTubeClient.WEB_REMIX,
                        browseId = id,
                        setLogin = true,
                    )
            requireCurrentSession(requestSession)
            if (!httpResponse.status.isSuccess()) Logger.w(TAG, "Playlist browse failed browseId=$id HTTP ${httpResponse.status.value}")
            if (httpResponse.status.value == 404 && innerTube.hasSapCookieAuth(requestSession) && playlistId.isEditablePlaylistId()) {
                throw PlaylistNotFoundException(playlistId)
            }
            check(httpResponse.status.isSuccess()) { "Playlist browse failed with HTTP ${httpResponse.status.value}" }
            val response =
                httpResponse.browseResponseWithVotes(
                    innerTube,
                    requestSession,
                    voteRevision,
                    onAuthenticationRejected = { recheckRejectedAuthentication(it) },
                )
            val parsed = parseBrowseResponse(response, classifyPlaylistSuggestions = true)
            val hasHeader = YouTubePlaylistParser.hasPlaylistHeader(response)
            if (!hasHeader && parsed.sections.isEmpty() && parsed.continuationBranches.isEmpty()) {
                throw MissingPlaylistContentsException()
            }
            val sections = YouTubePlaylistParser.parsePlaylistSections(response, parsed, playlistId)

            requireCurrentSession(requestSession)
            PlaylistPage(
                if (applyContentFilters) BlockedContent.filterItemSections(sections) else sections,
                parsed.continuationBranches.toList(),
                emptySet(),
                requestSession,
                membershipSnapshot = membershipSnapshot,
                hasPlaylistHeader = hasHeader,
            )
        } catch (e: CancellationException) {
            if (canRetrySessionRead(requestSession)) {
                return getPlaylistPageData(playlistId, applyContentFilters, useLocalCache, removeUnavailablePlaylistOnNotFound)
            }
            throw e
        } catch (e: Exception) {
            requireCurrentSession(requestSession)
            // An album may still have the full track list in its browse shelf.
            if (e is MissingPlaylistContentsException) throw e
            if (innerTube.hasSapCookieAuth(requestSession) && playlistId.isEditablePlaylistId() &&
                (e is PlaylistNotFoundException || (e is InnerTubeHttpException && e.status.value == 404))
            ) {
                // A background cache revalidation should not retire a still-listed playlist or its unsent edits.
                if (removeUnavailablePlaylistOnNotFound) {
                    onPlaylistNotFound(playlistId)
                } else {
                    playlistMembership.invalidate(requestSession, playlistId)
                }
                throw PlaylistNotFoundException(playlistId)
            }
            Logger.w(TAG, "Playlist browse failed browseId=$id type=${e::class.simpleName}")
            val sections =
                databaseProvider()?.loadOfflinePlaylist(playlistId, offlineSongAvailabilityProvider()?.songIds())
                    ?: throw e
            PlaylistPage(
                if (applyContentFilters) BlockedContent.filterItemSections(sections) else sections,
                emptyList(),
                emptySet(),
                requestSession,
                isOffline = true,
            )
        }
    }

    class PlaylistSuggestions internal constructor(
        val songs: List<SongItem>,
        internal val reloadToken: String?,
        internal val session: InnerTube.SessionSnapshot,
        internal val browseId: String,
    ) {
        val canReload: Boolean get() = reloadToken != null
    }

    suspend fun getPlaylistSuggestions(
        playlistId: String,
        previous: PlaylistSuggestions? = null,
    ): PlaylistSuggestions? {
        val session = previous?.session?.let(::currentPageSession) ?: innerTube.sessionSnapshot()
        return try {
            val browseId = playlistId.toPlaylistBrowseId()
            requireCurrentSession(session)
            if (previous != null && previous.browseId != browseId) return null

            suspend fun browse(token: String? = null) =
                readAccountBrowse(session, browseId, continuation = token != null) {
                    innerTube.browse(YouTubeClient.WEB_REMIX, browseId = browseId, continuation = token, setLogin = true)
                }

            fun JsonObject.isSuggestionShelf(): Boolean =
                playlistSuggestionReloadToken() != null ||
                    this["title"].asObject().runText()?.contains("suggest", ignoreCase = true) == true

            fun BrowseResponse.suggestionShelf(knownBranch: Boolean): JsonObject? {
                val continuation = continuationContents ?: return null
                val shelves =
                    listOfNotNull(continuation.musicShelfContinuation) +
                        continuation.sectionListContinuation.findAllObjects("musicShelfRenderer")
                return shelves.firstOrNull { it.isSuggestionShelf() }
                    ?: shelves.singleOrNull()?.takeIf { knownBranch && it["title"].asObject().runText().isNullOrBlank() }
            }

            val shelf =
                if (previous == null) {
                    val initial = browse()
                    val secondary =
                        initial.contents
                            ?.twoColumnBrowseResultsRenderer
                            ?.get("secondaryContents")
                            .asObject()
                            ?.get("sectionListRenderer")
                            .asObject()
                    val branch =
                        parseBrowseResponse(initial, classifyPlaylistSuggestions = true).continuationBranches.firstOrNull {
                            it.sectionTitle?.contains("suggest", ignoreCase = true) == true
                        }
                    val sectionList = secondary ?: initial.sectionListRenderer()
                    val token = branch?.token ?: sectionList?.get("continuations").findContinuationToken()
                    val inlineShelf =
                        sectionList
                            .findAllObjects("musicShelfRenderer")
                            .firstOrNull { it.isSuggestionShelf() && !(it["contents"] ?: it["items"]).asArray().isNullOrEmpty() }
                    inlineShelf ?: token?.let { browse(it).suggestionShelf(knownBranch = branch != null) }
                } else {
                    browse(previous.reloadToken ?: return null).suggestionShelf(knownBranch = true)
                } ?: return null
            val songs = (shelf["contents"] ?: shelf["items"]).asArray().orEmpty().mapNotNull { parseItem(it.asObject()) as? SongItem }
            val reloadToken = shelf.playlistSuggestionReloadToken()
            requireCurrentSession(session)
            PlaylistSuggestions(BlockedContent.filterSongs(songs, BlockedContent.feedSnapshot()), reloadToken, session, browseId)
        } catch (error: CancellationException) {
            if (!canRetrySessionRead(session)) throw error
            getPlaylistSuggestions(playlistId, previous)
        }
    }

    suspend fun completePlaylistPage(
        initial: PlaylistPage,
        applyContentFilters: Boolean = true,
    ): PlaylistPage {
        if (!initial.hasMore) return initial.also { rememberPlaylistMembership(it, applyContentFilters) }
        if (initial.isEndlessMix) {
            requireCurrentSession(initial.session)
            return initial.copy(pending = emptyList())
        }
        val sections = linkedMapOf<String, MutableList<YTItem>>()
        var last = initial
        playlistPages(initial, applyContentFilters).collect { page ->
            page.sections.forEach { (title, items) -> sections.getOrPut(title) { mutableListOf() }.addAll(items) }
            last = page
        }
        val collected = sections.mapValues { it.value.toList() }
        return last
            .copy(sections = if (applyContentFilters) BlockedContent.filterItemSections(collected) else collected)
            .withAlbumMetadata()
            .also { page ->
                rememberPlaylistMembership(page, applyContentFilters)
                page.album?.let { databaseProvider()?.storeAlbumPage(AlbumPage(it, page.songs, playlistPage = page)) }
            }
    }

    fun playlistPages(
        initial: PlaylistPage,
        applyContentFilters: Boolean = true,
    ): Flow<PlaylistPage> =
        flow {
            var page = initial
            emit(page)
            while (page.hasMore) {
                page = loadPlaylistPage(page, applyContentFilters)
                emit(page)
            }
        }

    fun getPlaylistPages(
        playlistId: String,
        applyContentFilters: Boolean = true,
    ): Flow<PlaylistPage> =
        flow {
            emitAll(playlistPages(getPlaylistPageData(playlistId, applyContentFilters), applyContentFilters))
        }

    suspend fun getPlaylistPlaybackPage(playlistId: String): PlaylistPage {
        var page = getPlaylistPageData(playlistId, applyContentFilters = false)
        while (page.songs.isEmpty() && page.hasMore) {
            page = continuePlaylistPage(page, applyContentFilters = false)
        }
        return page
    }

    suspend fun continuePlaylistPage(
        page: PlaylistPage,
        applyContentFilters: Boolean = true,
    ): PlaylistPage {
        if (!page.hasMore) return page
        val delta = loadPlaylistPage(page, applyContentFilters)
        val sections = page.sections.toMutableMap()
        delta.sections.forEach { (title, items) -> sections[title] = sections[title].orEmpty() + items }
        return delta
            .copy(sections = if (applyContentFilters) BlockedContent.filterItemSections(sections) else sections)
            .withAlbumMetadata()
            .also { next ->
                next.album?.let { album ->
                    val newIds = delta.songs.mapTo(mutableSetOf()) { it.id }
                    databaseProvider()?.storeAlbumPage(
                        AlbumPage(album, next.songs, playlistPage = next),
                        incrementalSongs = next.songs.filter { it.id in newIds },
                    )
                }
            }
    }

    private suspend fun loadPlaylistPage(
        page: PlaylistPage,
        applyContentFilters: Boolean,
    ): PlaylistPage {
        val session = currentPageSession(page.session)
        val requestPage = if (session == page.session) page else page.copy(session = session, membershipSnapshot = null)
        return try {
            val delta =
                page.continuation.mutex.withLock {
                    requireCurrentSession(session)
                    page.continuation.delta?.takeIf { it.session == session }
                        ?: loadUnfilteredPlaylistPage(requestPage).also { page.continuation.delta = it }
                }
            if (applyContentFilters) delta.copy(sections = BlockedContent.filterItemSections(delta.sections)) else delta
        } catch (error: CancellationException) {
            if (!canRetrySessionRead(session)) throw error
            loadPlaylistPage(page, applyContentFilters)
        }
    }

    private suspend fun requestPlaylistContinuation(
        page: PlaylistPage,
        branch: ContinuationBranch,
    ): BrowseResponse {
        val voteRevision = SongLikeState.voteObservationRevision()
        requireCurrentSession(page.session)
        val response =
            try {
                innerTube.browse(
                    YouTubeClient.WEB_REMIX,
                    continuation = branch.token,
                    setLogin = true,
                    requestVisitorData = branch.visitorData,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w(TAG, "Playlist continuation failed type=${e::class.simpleName}")
                throw e
            }
        requireCurrentSession(page.session)
        if (!response.status.isSuccess()) Logger.w(TAG, "Playlist continuation failed HTTP ${response.status.value}")
        check(response.status.isSuccess()) { "Playlist continuation failed with HTTP ${response.status.value}" }
        return response.browseResponseWithVotes(
            innerTube,
            page.session,
            voteRevision,
            onAuthenticationRejected = { recheckRejectedAuthentication(it) },
        )
    }

    private suspend fun loadUnfilteredPlaylistPage(page: PlaylistPage): PlaylistPage {
        val branch = page.pending.firstOrNull() ?: return page
        // Section list cursors load related content after the tracks. YouTube answers with only metadata when there is none.
        val response =
            if (branch.fromSectionList) {
                requestPlaylistContinuation(page, branch)
            } else {
                readBrowseContinuation { requestPlaylistContinuation(page, branch) }
            }
        val parsed = parseBrowseResponse(response, classifyPlaylistSuggestions = true)
        val sections = linkedMapOf<String, MutableList<YTItem>>()
        parsed.sections.forEach { (title, items) ->
            val inheritedTitle = if (title == "Continuation") branch.sectionTitle ?: title else title
            sections.getOrPut(inheritedTitle) { mutableListOf() }.addAll(items)
        }
        val seen = page.seen + branch.token
        check(parsed.continuationBranches.none { it.token in seen }) { "Playlist continuation cycle" }
        val pending =
            (
                page.pending.drop(1) +
                    parsed.continuationBranches.map {
                        it.copy(
                            sectionTitle = it.sectionTitle ?: branch.sectionTitle,
                            fromSectionList = it.fromSectionList || branch.fromSectionList,
                            visitorData = it.visitorData ?: branch.visitorData,
                        )
                    }
            ).distinctBy { it.token }.filterNot { it.token in seen }
        requireCurrentSession(page.session)
        return page.copy(
            sections = sections,
            pending = pending,
            seen = seen,
            continuation = PlaylistContinuation(),
        )
    }

    internal fun cachedPlaylistMembership(
        playlistId: String,
        session: PlaybackTrackingSession,
    ): PlaylistMembership? = playlistMembership.cached(currentPageSession(session.snapshot), playlistId)

    internal fun cachedPlaylistMembership(playlistId: String): PlaylistMembership? =
        playlistMembership.cached(innerTube.sessionSnapshot(), playlistId)

    // Online only: a removal needs YouTube's current item IDs.
    internal suspend fun onlinePlaylistMembership(
        playlistId: String,
        videoId: String,
    ): PlaylistMembership = loadPlaylistMembership(playlistId, videoId, allowOfflineFallback = false)

    internal fun invalidatePlaylistMembership(playlistId: String) = playlistMembership.invalidate(innerTube.sessionSnapshot(), playlistId)

    internal fun checkPlaylistSession(session: PlaybackTrackingSession) {
        currentPageSession(session.snapshot)
    }

    internal suspend fun playlistSongCounts(playlistId: String): Map<String, Int> =
        loadPlaylistMembership(playlistId, null, allowOfflineFallback = false).counts

    suspend fun playlistSongIds(
        playlistId: String,
        allowOfflineFallback: Boolean = true,
        refresh: Boolean = false,
    ): Set<String> {
        if (refresh) playlistMembership.invalidate(innerTube.sessionSnapshot(), playlistId)
        return loadPlaylistMembership(playlistId, null, allowOfflineFallback).ids
    }

    suspend fun playlistContainsSong(
        playlistId: String,
        videoId: String,
        allowOfflineFallback: Boolean = true,
    ): Boolean = videoId in loadPlaylistMembership(playlistId, videoId, allowOfflineFallback).ids

    /**
     * Whether the playlist holds every song, from a fresh online read. Null when it doesn't and the read had no playlist
     * header, since such a page (an alert, say) proves nothing.
     */
    suspend fun confirmedPlaylistMembership(
        playlistId: String,
        videoIds: Collection<String>,
    ): Boolean? {
        playlistMembership.invalidate(innerTube.sessionSnapshot(), playlistId)
        val membership = loadPlaylistMembership(playlistId, videoIds.singleOrNull(), allowOfflineFallback = false)
        return if (membership.ids.containsAll(videoIds)) true else false.takeIf { membership.online }
    }

    private fun rememberPlaylistMembership(
        page: PlaylistPage,
        applyContentFilters: Boolean,
    ) {
        val snapshot = page.membershipSnapshot ?: return
        if (applyContentFilters || page.isOffline || page.hasMore || !page.hasPlaylistHeader) return
        playlistMembership.remember(snapshot, page.songs.toPlaylistMembership(complete = true, online = true))
    }

    private suspend fun loadPlaylistMembership(
        playlistId: String,
        videoId: String?,
        allowOfflineFallback: Boolean,
    ): PlaylistMembership {
        val session = innerTube.sessionSnapshot()
        return try {
            val membership =
                playlistMembership.get(session, playlistId, videoId) {
                    val initial = getPlaylistPageData(playlistId, applyContentFilters = false)
                    val hasHeader = initial.sections["header"]?.firstOrNull() is PlaylistItem
                    check(videoId != null || hasHeader) { "Playlist is unavailable" }
                    check(!initial.isOffline || allowOfflineFallback) { "Playlist is only available offline" }
                    val namedSongs = mutableListOf<SongItem>()
                    val fallbackSongs = mutableListOf<SongItem>()
                    var complete = false
                    playlistPages(initial, applyContentFilters = false).firstOrNull { page ->
                        val named = page.sections.filterKeys { it == "Tracks" || it == "Continuation" }.playlistSongs()
                        namedSongs += named
                        if (namedSongs.isEmpty()) fallbackSongs += page.songs
                        complete = !page.hasMore
                        videoId != null && namedSongs.ifEmpty { fallbackSongs }.any { it.id == videoId }
                    }
                    requireCurrentSession(session)
                    namedSongs.ifEmpty { fallbackSongs }.toPlaylistMembership(
                        complete,
                        online = !initial.isOffline && initial.hasPlaylistHeader,
                    )
                }
            requireCurrentSession(session)
            membership
        } catch (error: CancellationException) {
            if (!canRetrySessionRead(session)) throw error
            loadPlaylistMembership(playlistId, videoId, allowOfflineFallback)
        }
    }

    private val podcastCacheLock = SynchronizedObject()
    private val podcastFirstPages = linkedMapOf<Pair<InnerTube.SessionSnapshot, String>, Pair<Long, PodcastPage>>()

    fun podcastPageLoader(podcastId: String): (PodcastPage?) -> Flow<PodcastPage> {
        var session = innerTube.sessionSnapshot()
        return { initial ->
            flow {
                session = currentPageSession(session)
                getPodcastPages(podcastId, initialPage = initial).collect { page ->
                    currentCoroutineContext().ensureActive()
                    session = currentPageSession(session)
                    emit(page)
                }
            }
        }
    }

    private suspend fun HttpResponse.podcastResponse(session: InnerTube.SessionSnapshot): BrowseResponse {
        val raw = withContext(responseDecodeDispatcher) { bodyLimited<JsonObject>(FEED_RESPONSE_LIMIT) }
        if (innerTube.hasSapCookieAuth(session) && raw.isYouTubeLoggedOut()) {
            recheckRejectedAuthentication(currentPageSession(session))
            throw YouTubeSessionExpiredException()
        }
        return withContext(responseDecodeDispatcher) { repositoryJson.decodeFromJsonElement<BrowseResponse>(raw) }
    }

    fun getPodcastPages(
        podcastId: String,
        savedEpisodes: List<EpisodeItem> = emptyList(),
        initialPage: PodcastPage? = null,
    ): Flow<PodcastPage> =
        flow {
            var session = innerTube.sessionSnapshot()
            var emitted = false

            suspend fun continuation(token: String): BrowseResponse {
                session = currentPageSession(session)
                val requestSession = session
                return try {
                    val next = innerTube.browse(YouTubeClient.WEB_REMIX, continuation = token, setLogin = true)
                    check(next.status.isSuccess()) { "Podcast continuation failed with HTTP ${next.status.value}" }
                    next.podcastResponse(session).also { session = currentPageSession(session) }
                } catch (error: CancellationException) {
                    if (!canRetrySessionRead(requestSession)) throw error
                    continuation(token)
                }
            }

            try {
                require(initialPage == null || initialPage.podcast.id == podcastId)
                val key = session to podcastId
                val now = Clock.System.now().toEpochMilliseconds()
                val cached =
                    synchronized(podcastCacheLock) {
                        podcastFirstPages.entries.removeAll { it.key.first != session || now - it.value.first >= 5 * 60_000L }
                        podcastFirstPages[key]?.second
                    }
                val first =
                    initialPage ?: cached ?: run {
                        val response = innerTube.browse(YouTubeClient.WEB_REMIX, browseId = podcastId, setLogin = true)
                        check(response.status.isSuccess()) { "Podcast browse failed with HTTP ${response.status.value}" }
                        val body = response.podcastResponse(session)
                        val parsed =
                            withContext(responseDecodeDispatcher) {
                                YouTubePodcastParser.parsePodcast(body, podcastId, emptyList())
                            }
                        session = currentPageSession(session)
                        if (parsed == null) throw PodcastUnavailableException(signedOut = !innerTube.hasSapCookieAuth(session))
                        synchronized(podcastCacheLock) {
                            podcastFirstPages[session to podcastId] = now to parsed
                            while (podcastFirstPages.size > 8) podcastFirstPages.remove(podcastFirstPages.keys.first())
                        }
                        parsed
                    }
                val savedById = savedEpisodes.associateBy { it.id }
                val decorated =
                    first.copy(
                        episodes =
                            first.episodes.map { episode ->
                                savedById[episode.id]?.let { episode.copy(saved = true, playlistSetVideoId = it.playlistSetVideoId) }
                                    ?: episode
                            },
                    )
                session = currentPageSession(session)
                YouTubePodcastParser
                    .pages(decorated, savedEpisodes, ::continuation)
                    .collect { page ->
                        currentCoroutineContext().ensureActive()
                        session = currentPageSession(session)
                        emitted = true
                        emit(page)
                    }
            } catch (error: CancellationException) {
                if (emitted || !canRetrySessionRead(session)) throw error
                emitAll(getPodcastPages(podcastId, savedEpisodes, initialPage))
            }
        }

    suspend fun getLatestPodcastEpisode(podcastId: String): EpisodeItem? =
        getPodcastPages(podcastId)
            .firstOrNull { it.episodes.isNotEmpty() }
            ?.episodes
            ?.firstOrNull()

    suspend fun getPodcast(
        podcastId: String,
        initialPage: PodcastPage? = null,
    ): PodcastPage? {
        val session = innerTube.sessionSnapshot()
        return try {
            val savedEpisodes = getSavedEpisodes(limit = null)
            requireCurrentSession(session)
            val episodes = mutableListOf<EpisodeItem>()
            var last: PodcastPage? = null
            try {
                getPodcastPages(podcastId, savedEpisodes, initialPage).collect { page ->
                    episodes.addAll(page.episodes)
                    last = page
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (last == null) throw e
            }
            last?.copy(episodes = episodes.toList())
        } catch (e: CancellationException) {
            if (initialPage == null && canRetrySessionRead(session)) return getPodcast(podcastId)
            throw e
        } catch (e: PodcastUnavailableException) {
            throw e
        } catch (e: Exception) {
            YtLogger.e(TAG, "getPodcast failed type=${e::class.simpleName ?: "unknown"}")
            null
        }
    }

    suspend fun getLibraryPodcasts(limit: Int? = 100): List<PodcastItem> =
        try {
            if (!innerTube.hasSapCookieAuth() || limit == 0) return emptyList()
            val page =
                getBrowseItems("FEmusic_library_non_music_audio_list")
                    .filterIsInstance<PodcastItem>()
                    .distinctBy { it.id }
            if (limit == null) page else page.take(limit)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }

    suspend fun getLibraryPodcastsForSync(): List<PodcastItem> {
        require(innerTube.hasSapCookieAuth()) { "YouTube Music sign-in is required" }
        val result = getAllBrowseItems("FEmusic_library_non_music_audio_list", includeRecommendations = false)
        check(result.complete) { "Podcast library pagination ended before the final page" }
        return result.items
            .filterIsInstance<PodcastItem>()
            .distinctBy { it.id }
    }

    suspend fun getSavedEpisodes(limit: Int? = 100): List<EpisodeItem> =
        try {
            val items =
                getPlaylist("SE")
                    .playlistSongs()
                    .map { it.toEpisodeItem().copy(saved = true) }
                    .distinctBy { it.id }
            if (limit == null) items else items.take(limit)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }

    suspend fun getSavedEpisodesForSync(): List<EpisodeItem> {
        require(innerTube.hasSapCookieAuth()) { "YouTube Music sign-in is required" }
        // YouTube omits contents for an empty Episodes for later list.
        val result = getAllBrowseItems("VLSE", includeRecommendations = false, missingContentsIsEmpty = true)
        check(result.complete) { "Saved episode pagination ended before the final page" }
        return result.items
            .mapNotNull { item ->
                when (item) {
                    is EpisodeItem -> item.copy(saved = true)
                    is SongItem -> item.toEpisodeItem().copy(saved = true)
                    else -> null
                }
            }.distinctBy { it.id }
    }

    suspend fun setPodcastSaved(
        podcastId: String,
        saved: Boolean,
    ): Boolean =
        try {
            // Podcast browse IDs use MPSP as an alias; like endpoints require the underlying PL playlist ID.
            val playlistId = podcastLikePlaylistId(podcastId)
            val response =
                if (saved) {
                    innerTube.likePlaylist(YouTubeClient.WEB_REMIX, playlistId)
                } else {
                    innerTube.unlikePlaylist(YouTubeClient.WEB_REMIX, playlistId)
                }
            check(response.status.isSuccess()) { "Podcast save failed with HTTP ${response.status.value}" }
            synchronized(podcastCacheLock) { podcastFirstPages.keys.removeAll { it.second == podcastId } }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            YtLogger.e(TAG, "setPodcastSaved failed type=${e::class.simpleName ?: "unknown"}")
            false
        }

    suspend fun markEpisodePlayed(
        feedbackToken: String,
        podcastId: String? = null,
    ): Result<Unit> =
        try {
            val token =
                feedbackToken.takeIf { it.isNotBlank() } ?: return Result.failure(IllegalArgumentException("Missing episode played token"))
            val response = innerTube.feedback(YouTubeClient.WEB_REMIX, listOf(token))
            check(response.status.isSuccess()) { "Episode played update failed with HTTP ${response.status.value}" }
            synchronized(podcastCacheLock) {
                if (!podcastId.isNullOrBlank()) {
                    podcastFirstPages.keys.removeAll { it.second == podcastId }
                } else {
                    podcastFirstPages.clear()
                }
            }
            Result.success(Unit)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    suspend fun setEpisodeSaved(
        episodeId: String,
        saved: Boolean,
        playlistSetVideoId: String? = null,
    ): Result<Unit> = setEpisodeSavedWithToken(episodeId, saved, playlistSetVideoId).map { }

    suspend fun setEpisodeSavedWithToken(
        episodeId: String,
        saved: Boolean,
        playlistSetVideoId: String? = null,
    ): Result<String?> =
        try {
            val videoId = episodeId.removePrefix("MPED")
            var addedToken: String? = null
            playlistEdits.runSessionPlaylistEdit("SE", requireEditableId = false) { requestTube, id, _ ->
                val response =
                    if (saved) {
                        requestTube.addToPlaylist(YouTubeClient.WEB_REMIX, id, videoId)
                    } else {
                        val setVideoId =
                            playlistSetVideoId
                                ?: YouTubeRepository(requestTube)
                                    .getPlaylistPages(id, applyContentFilters = false)
                                    .firstOrNull { page -> page.songs.any { it.id == videoId && it.playlistSetVideoId != null } }
                                    ?.songs
                                    ?.firstOrNull { it.id == videoId && it.playlistSetVideoId != null }
                                    ?.playlistSetVideoId
                                ?: error("Saved episode entry was not found")
                        requestTube.removePlaylistSong(YouTubeClient.WEB_REMIX, id, setVideoId, videoId)
                    }
                check(response.status.isSuccess()) { "Episode library update failed with HTTP ${response.status.value}" }
                val acknowledgement = response.bodyLimited<JsonObject>(SMALL_RESPONSE_LIMIT)
                check(acknowledgement["status"]?.jsonPrimitive?.contentOrNull == "STATUS_SUCCEEDED") {
                    "Episode library update was rejected"
                }
                if (saved) {
                    addedToken =
                        try {
                            acknowledgement["playlistEditResults"]
                                ?.jsonArray
                                ?.firstNotNullOfOrNull { result ->
                                    result.jsonObject["playlistEditVideoAddedResultData"]
                                        ?.jsonObject
                                        ?.get("setVideoId")
                                        ?.jsonPrimitive
                                        ?.contentOrNull
                                }
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            null
                        }
                }
            }
            Result.success(addedToken)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Result.failure(e)
        }

    suspend fun getBrowseItems(
        browseId: String,
        params: String? = null,
    ): List<YTItem> =
        try {
            val result = getAllBrowseItems(browseId, params)
            check(result.complete) { "Browse pagination ended before the final page" }
            result.items
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }

    fun getAlbumPages(
        albumId: String,
        loadAllPages: Boolean = true,
        applyContentFilters: Boolean = true,
    ): Flow<AlbumPage> =
        flow {
            var session = innerTube.sessionSnapshot()
            val cached =
                withContext(Dispatchers.Default) {
                    if (PlaybackNetworkStateStore.current.connected) databaseProvider()?.loadCachedAlbum(albumId) else null
                }
            session = currentPageSession(session)
            if (cached != null) emit(if (applyContentFilters) BlockedContent.filterAlbumPage(cached) else cached)
            val refreshed =
                withContext(Dispatchers.Default) {
                    loadAlbum(
                        albumId,
                        loadAllPages = loadAllPages || cached != null,
                        applyContentFilters = applyContentFilters,
                        allowOfflineFallback = cached == null,
                        requestSession = session,
                    )
                }
            currentPageSession(session)
            emit(refreshed ?: throw IllegalStateException())
        }

    suspend fun getAlbumYear(albumId: String): Int? {
        val requestSession = innerTube.sessionSnapshot()
        currentPageSession(requestSession)
        if (!PlaybackNetworkStateStore.current.connected) return null
        return try {
            val response =
                readAccountBrowse(requestSession, albumId) {
                    innerTube.browse(YouTubeClient.WEB_REMIX, browseId = albumId, setLogin = true)
                }
            requireCurrentSession(requestSession)
            YouTubeAlbumParser
                .parseAlbumHeader(response, albumId)
                ?.item
                ?.year
                ?.trim()
                ?.toIntOrNull()
        } catch (error: CancellationException) {
            if (canRetrySessionRead(requestSession)) return getAlbumYear(albumId)
            throw error
        } catch (_: Exception) {
            null
        }
    }

    suspend fun getAlbum(
        albumId: String,
        loadAllPages: Boolean = true,
        applyContentFilters: Boolean = true,
    ): AlbumPage? = loadAlbum(albumId, loadAllPages, applyContentFilters, allowOfflineFallback = true, innerTube.sessionSnapshot())

    private suspend fun loadAlbum(
        albumId: String,
        loadAllPages: Boolean,
        applyContentFilters: Boolean,
        allowOfflineFallback: Boolean,
        requestSession: InnerTube.SessionSnapshot,
    ): AlbumPage? {
        val database = databaseProvider()

        suspend fun loadLocal(requireComplete: Boolean = false): AlbumPage? {
            currentPageSession(requestSession)
            check(allowOfflineFallback || requireComplete)
            return database
                ?.loadOfflineAlbum(albumId, offlineSongAvailabilityProvider()?.songIds(), requireComplete)
                ?.let { if (applyContentFilters) BlockedContent.filterAlbumPage(it) else it }
        }
        currentPageSession(requestSession)
        if (!PlaybackNetworkStateStore.current.connected) return loadLocal()
        loadLocal(requireComplete = true)?.let { return it }
        var stage = "browse"
        return try {
            val response =
                readAccountBrowse(requestSession, albumId) {
                    innerTube.browse(YouTubeClient.WEB_REMIX, browseId = albumId, setLogin = true)
                }
            stage = "header"
            val albumHeader = YouTubeAlbumParser.parseAlbumHeader(response, albumId)
            if (albumHeader == null) {
                YtLogger.w(TAG, "Album browse id=$albumId stage=$stage missing album header")
                return loadLocal()
            }
            val albumItem = albumHeader.item

            val secondaryContents =
                response
                    .secondarySectionList()
                    ?.get("contents")
                    ?.jsonArray ?: JsonArray(emptyList())

            requireCurrentSession(requestSession)
            stage = "tracks"
            val playlistTracks =
                if (albumId.startsWith("FEmusic_library_privately_owned_release")) {
                    val parsed = parseBrowseResponse(response)
                    PlaylistPage(
                        sections =
                            mapOf("Tracks" to response.uploadShelfObjects().flatMap { parseUploadedSongItems(it["contents"].asArray()) }),
                        pending = parsed.continuationBranches.map { it.copy(sectionTitle = "Tracks", fromSectionList = false) },
                        seen = emptySet(),
                        session = requestSession,
                        album = albumItem,
                    )
                } else {
                    try {
                        getPlaylistPlaybackPage(albumItem.playlistId ?: return loadLocal()).copy(album = albumItem)
                    } catch (error: MissingPlaylistContentsException) {
                        val songs = secondaryContents.albumShelfSongs().ifEmpty { throw error }
                        PlaylistPage(mapOf("songs" to songs), emptyList(), emptySet(), requestSession, albumItem)
                    }
                }
            // A failed playlist request falls back to downloaded tracks; storing them would replace the full album.
            if (playlistTracks.isOffline) return loadLocal()
            // An album's playlist comes back empty when the account cannot play most of it; the browse shelf still lists every track.
            val shelfSongs =
                if (playlistTracks.songs.isEmpty() && !playlistTracks.hasMore) secondaryContents.albumShelfSongs() else emptyList()
            val initialTracks =
                if (shelfSongs.isEmpty()) playlistTracks else playlistTracks.copy(sections = mapOf("songs" to shelfSongs))
            if (initialTracks.songs.isEmpty() && !initialTracks.hasMore) {
                loadLocal()?.let { return it }
            }
            val tracks =
                (
                    if (loadAllPages) {
                        completePlaylistPage(
                            initialTracks,
                            applyContentFilters = false,
                        )
                    } else {
                        initialTracks
                    }
                ).withAlbumMetadata()

            val (otherVersions, artistAlbums) = YouTubeAlbumParser.parseAlbumRecommendations(secondaryContents)

            val page =
                AlbumPage(
                    album = albumItem,
                    songs = tracks.songs,
                    playlistPage = tracks,
                    otherVersions = otherVersions,
                    artistAlbums = artistAlbums,
                    description = albumHeader.description,
                )
            requireCurrentSession(requestSession)
            database?.storeAlbumPage(page, hasHeaderMetadata = true)
            if (applyContentFilters) BlockedContent.filterAlbumPage(page) else page
        } catch (e: CancellationException) {
            if (canRetrySessionRead(requestSession)) {
                return loadAlbum(albumId, loadAllPages, applyContentFilters, allowOfflineFallback, innerTube.sessionSnapshot())
            }
            throw e
        } catch (error: Exception) {
            requireCurrentSession(requestSession)
            YtLogger.e(TAG, "Album browse id=$albumId stage=$stage failed type=${error::class.simpleName}")
            if (!allowOfflineFallback) throw error
            loadLocal()
        }
    }

    suspend fun getAlbumPlaybackPage(albumId: String): PlaylistPage? {
        val page = getAlbum(albumId, loadAllPages = false) ?: return null
        return page.playlistPage ?: PlaylistPage(
            sections = mapOf("header" to listOf(page.album), "songs" to page.songs),
            pending = emptyList(),
            seen = emptySet(),
            session = innerTube.sessionSnapshot(),
            album = page.album,
        )
    }

    private fun JsonArray.albumShelfSongs(): List<SongItem> =
        firstNotNullOfOrNull { it.jsonObject["musicShelfRenderer"] ?: it.jsonObject["musicPlaylistShelfRenderer"] }
            ?.jsonObject
            ?.get("contents")
            ?.jsonArray
            ?.mapNotNull { parseItem(it.jsonObject["musicResponsiveListItemRenderer"]?.jsonObject) as? SongItem }
            .orEmpty()

    suspend fun getAlbumVideoPage(albumId: String): AlbumPage? {
        val requestSession = innerTube.sessionSnapshot()
        return try {
            val response =
                innerTube
                    .browse(
                        YouTubeClient.WEB_REMIX,
                        browseId = albumId,
                        setLogin = true,
                    ).bodyLimited<BrowseResponse>(FEED_RESPONSE_LIMIT)

            val secondaryContents =
                response
                    .secondarySectionList()
                    ?.get("contents")
                    ?.jsonArray ?: JsonArray(emptyList())

            requireVisitorCompatibleSession(requestSession)
            val directSongs = secondaryContents.albumShelfSongs()
            if (directSongs.isEmpty()) return null

            AlbumPage(
                album = AlbumItem(id = albumId, title = "", thumbnail = null, artists = emptyList()),
                songs = directSongs,
            )
        } catch (e: CancellationException) {
            if (canRetrySessionRead(requestSession)) return getAlbumVideoPage(albumId)
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private val searchOperations = YouTubeSearchOperations(innerTube, ::resolveSongAlbum)

    private suspend fun <T> readSearch(
        authenticated: Boolean,
        block: suspend () -> T,
    ): T {
        if (!authenticated) return block()
        val session = innerTube.sessionSnapshot()
        return try {
            block().also { requireVisitorCompatibleSession(session) }
        } catch (error: CancellationException) {
            if (!canRetrySessionRead(session)) throw error
            readSearch(authenticated, block)
        }
    }

    suspend fun search(
        query: String,
        recordSearchHistory: Boolean = false,
    ): List<YTItem> {
        if (!PlaybackNetworkStateStore.current.connected) return searchOffline(query)
        return readSearch(recordSearchHistory) { searchOperations.search(query, recordSearchHistory) } ?: searchOffline(query)
    }

    private suspend fun searchOffline(query: String): List<YTItem> {
        val database = databaseProvider() ?: return emptyList()
        return BlockedContent.filterItems(
            database.searchOfflineMedia(
                query,
                offlineSongAvailabilityProvider()?.songIds(),
            ),
        )
    }

    suspend fun getSearchSummary(
        query: String,
        recordSearchHistory: Boolean = false,
    ): SearchSummaryPage {
        val wasConnected = PlaybackNetworkStateStore.current.connected
        val remote =
            if (wasConnected) {
                readSearch(recordSearchHistory) { searchOperations.getSearchSummary(query, recordSearchHistory) }
            } else {
                null
            }
        if (remote != null && !remote.onlineSearchFailed) return remote
        val local = searchOffline(query)
        return SearchSummaryPage(
            listOf(
                SearchSummary(getString(Res.string.songs), local.filterIsInstance<SongItem>()),
                SearchSummary(getString(Res.string.albums), local.filterIsInstance<AlbumItem>()),
                SearchSummary(getString(Res.string.artists), local.filterIsInstance<ArtistItem>()),
                SearchSummary(getString(Res.string.playlists), local.filterIsInstance<PlaylistItem>()),
            ).filter { it.items.isNotEmpty() },
            onlineSearchFailed = wasConnected,
            onlineSearchError = remote?.onlineSearchError,
        )
    }

    suspend fun getSearchSuggestions(query: String): SearchSuggestions? = searchOperations.getSearchSuggestions(query)

    internal val sessionFlow get() = innerTube.sessionFlow

    internal fun sessionSnapshot(): InnerTube.SessionSnapshot = innerTube.sessionSnapshot()

    suspend fun getSearchHistory(): List<YouTubeSearchHistoryEntry>? = getSearchHistory(innerTube.sessionSnapshot())

    internal suspend fun getSearchHistory(session: InnerTube.SessionSnapshot): List<YouTubeSearchHistoryEntry>? =
        withSearchHistorySession(session) { it.getSearchHistory() }

    suspend fun removeSearchHistoryItems(feedbackTokens: List<String>) =
        removeSearchHistoryItems(feedbackTokens, innerTube.sessionSnapshot())

    internal suspend fun removeSearchHistoryItems(
        feedbackTokens: List<String>,
        session: InnerTube.SessionSnapshot,
    ) = withSearchHistorySession(session) { it.removeSearchHistoryItems(feedbackTokens) }

    private suspend fun <T> withSearchHistorySession(
        session: InnerTube.SessionSnapshot,
        block: suspend (YouTubeSearchOperations) -> T,
    ): T {
        searchOperations.awaitPendingHistoryWrites()
        requireCurrentSession(session)
        return withIsolatedSession(session) { block(YouTubeSearchOperations(it)).also { requireCurrentSession(session) } }
    }

    private suspend fun <T> withIsolatedSession(
        session: InnerTube.SessionSnapshot,
        block: suspend (InnerTube) -> T,
    ): T {
        val requestTube = innerTube.createIsolatedSession(true)
        try {
            requestTube.replaceSession(
                session.cookie,
                session.visitorData,
                session.dataSyncId,
                session.authUser,
                session.useLoginForBrowse,
                session.delegatedSessionId,
            )
            return block(requestTube)
        } finally {
            requestTube.close()
        }
    }

    suspend fun clearSearchHistory(
        initialFeedbackTokens: List<String>,
        onProgress: (Int) -> Unit = {},
    ) = searchOperations.clearSearchHistory(initialFeedbackTokens, onProgress)

    suspend fun searchFiltered(
        query: String,
        filter: SearchFilter,
        continuation: SearchContinuation? = null,
        recordSearchHistory: Boolean = false,
        allowOfflineFallback: Boolean = true,
        applyContentFilters: Boolean = true,
    ): SearchResultPage {
        check(allowOfflineFallback || PlaybackNetworkStateStore.current.connected) { "Network unavailable for track resolution" }
        val wasConnected = PlaybackNetworkStateStore.current.connected
        val remote =
            if (wasConnected) {
                readSearch(recordSearchHistory) {
                    searchOperations.searchFiltered(
                        query,
                        filter,
                        continuation,
                        recordSearchHistory,
                        throwOnFailure = !allowOfflineFallback,
                        applyContentFilters = applyContentFilters,
                    )
                }
            } else {
                null
            }
        if (remote != null && !remote.onlineSearchFailed) return remote
        check(continuation == null) { "Search continuation failed" }
        val local =
            searchOffline(query).filter {
                when (filter) {
                    SearchFilter.SONG -> it is SongItem && !it.isPodcast && !it.isVideoSong
                    SearchFilter.VIDEO -> it is SongItem && it.isVideoSong
                    SearchFilter.EPISODE -> it is SongItem && it.isPodcast
                    SearchFilter.ALBUM -> it is AlbumItem
                    SearchFilter.ARTIST -> it is ArtistItem
                    SearchFilter.FEATURED_PLAYLIST, SearchFilter.COMMUNITY_PLAYLIST -> it is PlaylistItem
                    SearchFilter.PODCAST, SearchFilter.PROFILE -> false
                }
            }
        return SearchResultPage(local, onlineSearchFailed = wasConnected, onlineSearchError = remote?.onlineSearchError)
    }

    suspend fun getNewPodcastEpisodes(): List<SongItem> =
        try {
            val response =
                innerTube
                    .browse(
                        YouTubeClient.WEB_REMIX,
                        browseId = "VLRDPN",
                        setLogin = true,
                    ).bodyLimited<JsonObject>(FEED_RESPONSE_LIMIT)

            BlockedContent.filterSongs(YouTubePodcastEpisodeParser.parseNewPodcastEpisodes(response))
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            YtLogger.e(TAG, "getNewPodcastEpisodes failed type=${e::class.simpleName ?: "unknown"}")
            emptyList()
        }

    suspend fun getSongPlayerInformation(videoId: String): SongPlayerInformation? =
        try {
            // WEB can omit video details, so retain the ANDROID metadata fallback.
            val webResponse =
                innerTube.player(YouTubeClient.WEB, videoId).bodyLimited<JsonObject>(PLAYER_NEXT_RESPONSE_LIMIT)
            val response =
                webResponse.takeIf {
                    it["videoDetails"]
                        .asObject()
                        ?.get("title")
                        .primitiveText()
                        ?.isNotBlank() == true &&
                        it["playabilityStatus"].asObject()?.get("status").primitiveText() == "OK"
                } ?: run {
                    innerTube
                        .player(YouTubeClient.ANDROID, videoId)
                        .bodyLimited<JsonObject>(PLAYER_NEXT_RESPONSE_LIMIT)
                }
            val details =
                withContext(responseDecodeDispatcher) {
                    repositoryJson.decodeFromJsonElement<PlayerResponse>(response).videoDetails
                } ?: return null
            val duration = details.lengthSeconds?.toLongOrNull()?.takeIf { it > 0L }
            val isLive = response.isLivePlayerResponse()
            SongPlayerInformation(
                title = details.title?.takeIf { it.isNotBlank() },
                artist = details.author?.takeIf { it.isNotBlank() },
                thumbnail =
                    details.thumbnail
                        ?.thumbnails
                        ?.lastOrNull()
                        ?.url,
                durationSeconds = duration.takeUnless { isLive },
                viewCount = details.viewCount?.toLongOrNull(),
                musicVideoType =
                    when {
                        isLive -> MUSIC_VIDEO_TYPE_LIVE
                        isLiveType(details.musicVideoType) -> MUSIC_VIDEO_TYPE_VIDEO
                        else -> details.musicVideoType
                    },
                isLive = isLive,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

    suspend fun getSongWatchInformation(
        videoId: String,
        languageTag: String,
    ): SongWatchInformation? {
        val session = innerTube.sessionSnapshot()
        val requestTube = innerTube.createIsolatedSession(true)
        requestTube.locale = requestTube.locale.copy(hl = youTubeLanguage(languageTag))
        return try {
            val response =
                requestTube.next(YouTubeClient.WEB, videoId = videoId).bodyLimited<JsonObject>(PLAYER_NEXT_RESPONSE_LIMIT)
            val secondaryInfo = response.findFirstObject("videoSecondaryInfoRenderer")
            val owner =
                secondaryInfo
                    ?.get("owner")
                    .asObject()
                    ?.get("videoOwnerRenderer")
                    .asObject()
            val likeEntity = response.findFirstObject("likeCountEntity")
            // WEB now sends an unset likeCountEntity; the exact count is only in the like button's accessibility text.
            val likeButton =
                response
                    .findFirstObject("segmentedLikeDislikeButtonViewModel")
                    ?.get("likeButtonViewModel")
                    .asObject()
                    ?.findFirstObject("defaultButtonViewModel")
                    ?.get("buttonViewModel")
                    .asObject()
            val viewEntity = response.findFirstObject("viewCountEntity")

            SongWatchInformation(
                artist =
                    owner
                        ?.get("title")
                        .asObject()
                        .runText()
                        ?.takeIf { it.isNotBlank() },
                subscriberCount =
                    owner
                        ?.get("subscriberCountText")
                        .asObject()
                        .runText()
                        .cleanSubscriberCount(),
                likeCount =
                    likeEntity?.longValue("likeCountIfIndifferentNumber")
                        ?: likeEntity?.longValue("likeCountIfLikedNumber")
                        ?: likeEntity?.get("expandedLikeCountIfIndifferent").textContent().parseIntegerCount()
                        ?: likeEntity?.get("expandedLikeCountIfLiked").textContent().parseIntegerCount()
                        ?: likeButton?.get("accessibilityText").primitiveText().parseIntegerCount(),
                viewCount =
                    viewEntity?.longValue("viewCountNumber")
                        ?: viewEntity?.get("unlabeledViewCountValue").textContent().parseIntegerCount(),
                uploadDate =
                    response
                        .findFirstObject("videoPrimaryInfoRenderer")
                        ?.get("dateText")
                        .textContent()
                        ?.takeIf { it.isNotBlank() },
                description =
                    secondaryInfo
                        ?.get("attributedDescription")
                        .asObject()
                        ?.get("content")
                        .primitiveText()
                        ?.takeIf { it.isNotBlank() }
                        ?: secondaryInfo
                            ?.get("description")
                            .asObject()
                            .runText()
                            ?.takeIf { it.isNotBlank() },
            ).also { requireCurrentSession(session) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            YtLogger.w(TAG, "getSongWatchInformation failed type=${e::class.simpleName ?: "unknown"}")
            null
        } finally {
            requestTube.close()
        }
    }

    internal fun songVoteSession(): InnerTube.SessionSnapshot = innerTube.sessionSnapshot()

    internal suspend fun sendSongVote(
        videoId: String,
        vote: SongVote,
        requestSession: InnerTube.SessionSnapshot,
    ): Boolean =
        runSongVote(requestSession) { session ->
            when (vote) {
                SongVote.LIKE -> innerTube.likeVideo(YouTubeClient.WEB_REMIX, videoId, session)
                SongVote.DISLIKE -> innerTube.dislikeVideo(YouTubeClient.WEB_REMIX, videoId, session)
                SongVote.INDIFFERENT -> innerTube.unlikeVideo(YouTubeClient.WEB_REMIX, videoId, session)
            }
        }

    internal suspend fun likeVideos(
        videoIds: List<String>,
        requestSession: InnerTube.SessionSnapshot?,
        onLiked: suspend (String) -> Unit = {},
    ): SongVoteBatchResult {
        if (requestSession == null || !innerTube.hasSapCookieAuth(requestSession)) {
            return SongVoteBatchResult(
                authenticated = false,
                succeededIds = emptyList(),
            )
        }
        val succeeded = mutableListOf<String>()
        videoIds.forEach { videoId ->
            val success =
                try {
                    sendSongVote(videoId, SongVote.LIKE, requestSession)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    false
                }
            if (success) {
                onLiked(videoId)
                succeeded += videoId
            }
        }
        return SongVoteBatchResult(authenticated = true, succeededIds = succeeded)
    }

    suspend fun deleteUploadedSong(entityId: String): Boolean =
        try {
            invalidateUploadedSongs()
            runSongVote { innerTube.deletePrivatelyOwnedEntity(YouTubeClient.WEB_REMIX, entityId) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            YtLogger.e(TAG, "deleteUploadedSong failed (${e::class.simpleName})")
            false
        } finally {
            invalidateUploadedSongs()
        }

    private suspend fun runSongVote(request: suspend (InnerTube.SessionSnapshot) -> HttpResponse): Boolean =
        runSongVote(innerTube.sessionSnapshot(), request)

    private suspend fun runSongVote(
        requestSession: InnerTube.SessionSnapshot,
        request: suspend (InnerTube.SessionSnapshot) -> HttpResponse,
    ): Boolean {
        if (!innerTube.hasSapCookieAuth(requestSession)) return false
        if (innerTube.sessionSnapshot() != requestSession) throw CancellationException("YouTube session changed")
        val response =
            try {
                request(requestSession)
            } catch (error: ResponseException) {
                if (isExpiredYouTubeSessionResponse(error.response.status.value, hasAuthenticatedSession = true)) {
                    recheckRejectedAuthentication(requestSession)
                    if (innerTube.sessionSnapshot() != requestSession) return false
                }
                throw error
            }
        if (innerTube.sessionSnapshot() != requestSession) throw CancellationException("YouTube session changed")
        if (isExpiredYouTubeSessionResponse(response.status.value, hasAuthenticatedSession = true)) {
            recheckRejectedAuthentication(requestSession)
            if (innerTube.sessionSnapshot() != requestSession) return false
        }
        check(response.status.isSuccess()) { "Song vote failed with HTTP ${response.status.value}" }
        return true
    }

    suspend fun uploadSong(
        fileName: String,
        contentLength: Long,
        session: InnerTube.SessionSnapshot = innerTube.sessionSnapshot(),
        content: () -> ByteReadChannel,
    ): UploadSongResult =
        try {
            if (!innerTube.hasSapCookieAuth(session)) {
                return UploadSongResult(false, UploadFailure.SIGN_IN_REQUIRED)
            }
            val extension = fileName.substringAfterLast('.', missingDelimiterValue = "").lowercase()
            if (extension !in SUPPORTED_UPLOAD_EXTENSIONS) {
                return UploadSongResult(false, UploadFailure.UNSUPPORTED_TYPE)
            }
            if (contentLength <= 0L) {
                return UploadSongResult(
                    false,
                    UploadFailure.EMPTY_FILE,
                )
            }
            if (contentLength >= MAX_UPLOAD_BYTES) {
                return UploadSongResult(false, UploadFailure.TOO_LARGE)
            }

            val uploadSession = requireVisitorCompatibleSession(session)
            invalidateUploadedSongs()
            val status =
                try {
                    withIsolatedSession(uploadSession) { tube ->
                        val response =
                            tube.uploadSong(fileName, contentLength) {
                                requireCurrentSession(uploadSession)
                                content()
                            }
                        response.bodyAsChannel().cancel(null)
                        response.status.value
                    }
                } finally {
                    invalidateUploadedSongs()
                }
            if (status in 200..299) {
                UploadSongResult(true)
            } else if (status == HTTP_CONFLICT) {
                // YouTube rejects files whose processed copy is already in the account's uploads.
                UploadSongResult(false, UploadFailure.ALREADY_UPLOADED, status)
            } else {
                UploadSongResult(false, UploadFailure.HTTP, status)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            YtLogger.e(TAG, "uploadSong failed (${e::class.simpleName})")
            UploadSongResult(false, UploadFailure.UNKNOWN)
        }

    private val historyOperations =
        YouTubeHistoryOperations(
            innerTube,
            ::requireCurrentSession,
            { session, browseId, continuation ->
                readAccountBrowse(session, "FEmusic_history", continuation != null) {
                    innerTube.browse(YouTubeClient.WEB_REMIX, browseId = browseId, continuation = continuation, setLogin = true)
                }
            },
            {
                val database = databaseProvider()
                if (database != null) database.refreshYouTubeHistory(this, force = true) else getHistoryResult()
            },
        )

    fun isYouTubeHistoryAvailable(): Boolean = historyOperations.isYouTubeHistoryAvailable()

    fun isHistorySyncEnabled(): Boolean = historyOperations.isHistorySyncEnabled()

    suspend fun getHistoryResult(): YouTubeHistoryResult = historyOperations.getHistoryResult()

    suspend fun removeHistoryItems(feedbackTokens: List<String>) = historyOperations.removeHistoryItems(feedbackTokens)

    private val playbackTracking = YouTubePlaybackTracking(innerTube)

    fun playbackTrackingSession(): PlaybackTrackingSession = playbackTracking.playbackTrackingSession()

    fun isPlaybackTrackingSessionCurrent(playbackSession: PlaybackTrackingSession): Boolean =
        playbackTracking.isPlaybackTrackingSessionCurrent(playbackSession)

    internal fun playbackReportingAccountKey(playbackSession: PlaybackTrackingSession = playbackTrackingSession()): String? =
        playbackTracking.playbackReportingAccountKey(playbackSession)

    internal suspend fun getPlaybackTracking(
        videoId: String,
        clientPlaybackNonce: String,
        playbackSession: PlaybackTrackingSession,
    ): PlaybackTrackingData? = playbackTracking.getPlaybackTracking(videoId, clientPlaybackNonce, playbackSession)

    internal fun isPlaybackReportingEnabled(): Boolean = playbackTracking.isPlaybackReportingEnabled()

    internal suspend fun registerPlayback(
        playbackTrackingUrl: String,
        clientPlaybackNonce: String,
        currentMediaTime: String,
        format: Int?,
        playbackSession: PlaybackTrackingSession,
    ): Boolean =
        playbackTracking.registerPlayback(
            playbackTrackingUrl,
            clientPlaybackNonce,
            currentMediaTime,
            format,
            playbackSession,
        )

    internal suspend fun registerWatchtime(
        watchtimeTrackingUrl: String,
        clientPlaybackNonce: String,
        startTimes: String,
        endTimes: String,
        currentMediaTime: String,
        realTime: String,
        final: Boolean,
        format: Int?,
        playbackSession: PlaybackTrackingSession,
    ): Boolean =
        playbackTracking.registerWatchtime(
            watchtimeTrackingUrl,
            clientPlaybackNonce,
            startTimes,
            endTimes,
            currentMediaTime,
            realTime,
            final,
            format,
            playbackSession,
        )

    suspend fun getUserPlaylists(): List<PlaylistItem> = getUserPlaylistsResult().items.filterIsInstance<PlaylistItem>()

    private data class CachedPlaylistCount(
        val resolvedAt: Long,
        val sourceCount: String?,
        val count: String?,
        val author: String?,
    )

    private val playlistCounts = mutableMapOf<Pair<InnerTube.SessionSnapshot, String>, CachedPlaylistCount>()

    private suspend fun <T> withPlaylistLookup(
        session: InnerTube.SessionSnapshot,
        lookup: suspend () -> T,
    ): T =
        playlistLookups.withPermit {
            currentCoroutineContext().ensureActive()
            requireCurrentSession(session)
            lookup().also {
                currentCoroutineContext().ensureActive()
                requireCurrentSession(session)
            }
        }

    suspend fun resolveMissingPlaylistCounts(
        items: List<YTItem>,
        onResolved: suspend (PlaylistItem) -> Unit = {},
    ): List<YTItem> =
        coroutineScope {
            val requestSession = innerTube.sessionSnapshot()
            val now = Clock.System.now().toEpochMilliseconds()
            synchronized(playlistLibraryLock) {
                playlistCounts.entries.removeAll { it.key.first != requestSession || now - it.value.resolvedAt >= 5 * 60_000L }
            }
            items.chunked(PLAYLIST_EDITABILITY_CONCURRENCY).flatMap { batch ->
                batch
                    .map { item ->
                        async {
                            if (item !is PlaylistItem || parseDisplayCount(item.songCount) != null) return@async item
                            val key = requestSession to item.id
                            val cached =
                                synchronized(playlistLibraryLock) { playlistCounts[key] }
                                    ?.takeIf { it.sourceCount == item.songCount }
                            val resolved =
                                cached ?: try {
                                    val detail =
                                        withPlaylistLookup(requestSession) {
                                            getPlaylistPageData(
                                                item.id,
                                                applyContentFilters = false,
                                                removeUnavailablePlaylistOnNotFound = false,
                                            ).sections["header"]
                                                ?.firstOrNull() as? PlaylistItem
                                        }
                                    CachedPlaylistCount(
                                        Clock.System.now().toEpochMilliseconds(),
                                        item.songCount,
                                        detail?.songCount?.takeIf { parseDisplayCount(it) != null },
                                        detail?.author,
                                    ).also { synchronized(playlistLibraryLock) { playlistCounts[key] = it } }
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Exception) {
                                    null
                                }
                            item.copy(songCount = resolved?.count ?: item.songCount, author = item.author ?: resolved?.author)
                        }
                    }.awaitAll()
                    .also { resolved ->
                        requireCurrentSession(requestSession)
                        resolved.zip(batch).forEach { (item, original) ->
                            if (item is PlaylistItem && item != original) onResolved(item)
                        }
                    }
            }
        }

    suspend fun getUserPlaylistsResult(): LibraryItemsResult {
        val session = innerTube.sessionSnapshot()
        return try {
            val result = getPlaylistLibraryResult(session)
            val playlists = result.items.filterIsInstance<PlaylistItem>().filter(PlaylistItem::isUserPlaylist)
            result.copy(items = LibraryDeletionTracker.filterDeleted(playlists))
        } catch (e: CancellationException) {
            if (canRetrySessionRead(session)) return getUserPlaylistsResult()
            throw e
        } catch (error: Exception) {
            YtLogger.e(TAG, "Playlist library failed type=${error::class.simpleName}")
            LibraryItemsResult(emptyList(), complete = false)
        }
    }

    private val playlistLibraryLock = SynchronizedObject()
    private val playlistLibraryRequests =
        mutableMapOf<InnerTube.SessionSnapshot, CompletableDeferred<LibraryItemsResult>>()

    private suspend fun getPlaylistLibraryResult(requestSession: InnerTube.SessionSnapshot): LibraryItemsResult {
        requireCurrentSession(requestSession)
        while (true) {
            val request = CompletableDeferred<LibraryItemsResult>()
            val pending = synchronized(playlistLibraryLock) { playlistLibraryRequests.getOrPut(requestSession) { request } }
            if (pending !== request) {
                try {
                    return pending.await().also { requireCurrentSession(requestSession) }
                } catch (error: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    requireCurrentSession(requestSession)
                    synchronized(playlistLibraryLock) {
                        if (playlistLibraryRequests[requestSession] ===
                            pending
                        ) {
                            playlistLibraryRequests.remove(requestSession)
                        }
                    }
                    continue
                }
            }
            try {
                val result = getAllBrowseItems("FEmusic_liked_playlists", requestSession = requestSession, includeRecommendations = false)
                val unresolvedIds = mutableSetOf<String>()
                val items =
                    coroutineScope {
                        result.items
                            .chunked(PLAYLIST_EDITABILITY_CONCURRENCY)
                            .flatMap { batch ->
                                batch
                                    .map { item ->
                                        async {
                                            if (item is PlaylistItem && item.isUserPlaylist()) {
                                                item.withResolvedEditability(requestSession).let { item to it }
                                            } else {
                                                item to null
                                            }
                                        }
                                    }.awaitAll()
                            }.map { (item, resolution) ->
                                if (resolution == null) {
                                    item
                                } else {
                                    if (!resolution.resolved) unresolvedIds += item.id
                                    resolution.playlist
                                }
                            }
                    }
                requireCurrentSession(requestSession)
                return LibraryItemsResult(items, result.complete, unresolvedIds).also(request::complete)
            } catch (error: Throwable) {
                request.completeExceptionally(error)
                throw error
            } finally {
                synchronized(playlistLibraryLock) {
                    if (playlistLibraryRequests[requestSession] ===
                        request
                    ) {
                        playlistLibraryRequests.remove(requestSession)
                    }
                }
            }
        }
    }

    private val playlistEditability = mutableMapOf<Pair<InnerTube.SessionSnapshot, String>, Pair<Long, Boolean>>()

    private data class PlaylistEditabilityResolution(
        val playlist: PlaylistItem,
        val resolved: Boolean,
    )

    private suspend fun PlaylistItem.withResolvedEditability(requestSession: InnerTube.SessionSnapshot): PlaylistEditabilityResolution =
        if (!id.isEditablePlaylistId()) {
            PlaylistEditabilityResolution(copy(isEditable = false), resolved = true)
        } else if (isEditable) {
            PlaylistEditabilityResolution(this, resolved = true)
        } else {
            try {
                val isEditable = resolvePlaylistEditability(id, requestSession)
                PlaylistEditabilityResolution(
                    playlist = if (isEditable == null) this else copy(isEditable = isEditable),
                    resolved = isEditable != null,
                )
            } catch (e: CancellationException) {
                throw e
            } catch (_: PlaylistNotFoundException) {
                PlaylistEditabilityResolution(copy(isEditable = false), resolved = true)
            } catch (_: Exception) {
                requireCurrentSession(requestSession)
                PlaylistEditabilityResolution(this, resolved = false)
            }
        }

    fun canManagePlaylists(): Boolean = playlistEdits.canManagePlaylists()

    internal suspend fun saveAlbumToLibrary(albumId: String): AlbumItem {
        val session = innerTube.sessionSnapshot()
        check(innerTube.hasSapCookieAuth(session))
        val response = innerTube.browse(YouTubeClient.WEB_REMIX, browseId = albumId, setLogin = true)
        check(response.status.isSuccess()) { "Album browse failed with HTTP ${response.status.value}" }
        val album =
            checkNotNull(
                YouTubeAlbumParser.parseAlbumHeader(response.bodyLimited<BrowseResponse>(FEED_RESPONSE_LIMIT), albumId),
            ).item
        check(album.title.isNotBlank())
        val playlistId = checkNotNull(album.playlistId?.takeIf { it.isNotBlank() })
        requireCurrentSession(session)
        setPlaylistSaved(playlistId, true).getOrThrow()
        requireCurrentSession(session)
        return album
    }

    suspend fun setPlaylistSaved(
        playlistId: String,
        saved: Boolean,
    ): Result<Unit> = playlistEdits.setPlaylistSaved(playlistId, saved)

    private suspend fun resolvePlaylistEditability(
        playlistId: String,
        requestSession: InnerTube.SessionSnapshot,
    ): Boolean? {
        requireCurrentSession(requestSession)
        if (!playlistId.isEditablePlaylistId()) return false
        val key = requestSession to playlistId
        val now =
            Clock.System
                .now()
                .toEpochMilliseconds()
        synchronized(playlistLibraryLock) {
            playlistEditability.entries.removeAll { it.key.first != requestSession || now - it.value.first >= 5 * 60_000L }
            playlistEditability[key]?.let { return it.second }
        }
        val editable = withPlaylistLookup(requestSession) { fetchPlaylistEditability(playlistId, requestSession) } ?: return null
        synchronized(playlistLibraryLock) {
            playlistEditability[key] = Clock.System.now().toEpochMilliseconds() to editable
            while (playlistEditability.size > 500) playlistEditability.remove(playlistEditability.keys.first())
        }
        return editable
    }

    private suspend fun fetchPlaylistEditability(
        playlistId: String,
        requestSession: InnerTube.SessionSnapshot,
    ): Boolean? {
        val response =
            try {
                innerTube.browse(
                    YouTubeClient.WEB_REMIX,
                    browseId = playlistId.toPlaylistBrowseId(),
                    setLogin = true,
                )
            } catch (e: InnerTubeHttpException) {
                if (
                    isExpiredYouTubeSessionResponse(
                        e.status.value,
                        innerTube.hasSapCookieAuth(requestSession),
                    )
                ) {
                    recheckRejectedAuthentication(requestSession)
                    throw YouTubeSessionExpiredException()
                }
                requireCurrentSession(requestSession)
                if (e.status.value == 404) playlistMembership.invalidate(requestSession, playlistId)
                return null
            }
        requireCurrentSession(requestSession)
        if (response.status.value == 404) {
            playlistMembership.invalidate(requestSession, playlistId)
            return null
        }
        if (
            isExpiredYouTubeSessionResponse(
                response.status.value,
                innerTube.hasSapCookieAuth(requestSession),
            )
        ) {
            recheckRejectedAuthentication(requestSession)
            throw YouTubeSessionExpiredException()
        }
        if (!response.status.isSuccess()) return null
        return withContext(responseDecodeDispatcher) {
            response
                .bodyLimited<JsonObject>(FEED_RESPONSE_LIMIT)
                .hasPlaylistEditControls()
        }
    }

    suspend fun createPlaylist(title: String): Result<String> {
        val snapshot = LibraryBookmarkMutations.capture()
        return playlistEdits.createPlaylist(title).onSuccess { id ->
            if (innerTube.sessionSnapshot() == snapshot.session) {
                LibraryBookmarkMutations.record(snapshot.accountKey, playlistLibraryKey(id), true)
            }
        }
    }

    suspend fun renamePlaylist(
        playlistId: String,
        title: String,
        session: PlaybackTrackingSession = playbackTrackingSession(),
    ): Result<Unit> = playlistEdits.renamePlaylist(playlistId, title, session.snapshot)

    suspend fun setPlaylistDescription(
        playlistId: String,
        description: String,
        session: PlaybackTrackingSession = playbackTrackingSession(),
    ): Result<Unit> = playlistEdits.setPlaylistDescription(playlistId, description, session.snapshot)

    suspend fun setPlaylistThumbnail(
        playlistId: String,
        image: ByteArray,
    ): Result<String?> = playlistEdits.setPlaylistThumbnail(playlistId, image)

    suspend fun removePlaylistThumbnail(playlistId: String): Result<String?> = playlistEdits.removePlaylistThumbnail(playlistId)

    suspend fun playlistSharing(playlistId: String): Result<PlaylistSharing> = playlistEdits.playlistSharing(playlistId)

    suspend fun makePlaylistUnlisted(playlistId: String): Result<Unit> = playlistEdits.makePlaylistUnlisted(playlistId)

    suspend fun createPlaylistInvite(playlistId: String): Result<String> = playlistEdits.createPlaylistInvite(playlistId)

    suspend fun stopPlaylistCollaboration(playlistId: String): Result<Unit> = playlistEdits.stopPlaylistCollaboration(playlistId)

    suspend fun joinPlaylistCollaboration(invite: PlaylistInvite): Result<Unit> = playlistEdits.joinPlaylistCollaboration(invite)

    suspend fun deletePlaylist(
        playlistId: String,
        ownedOnly: Boolean = false,
        session: PlaybackTrackingSession = playbackTrackingSession(),
    ): Result<Unit> = editPlaylistMembership(playlistId) { playlistEdits.deletePlaylist(playlistId, ownedOnly, session.snapshot) }

    suspend fun addPlaylistToPlaylist(
        playlistId: String,
        sourcePlaylistId: String,
        session: PlaybackTrackingSession = playbackTrackingSession(),
    ): Result<Unit> =
        playlistMutation {
            playlistAddMutex.withLock {
                reconcilePlaylistAttempts(session, playlistId.removePrefix("VL"), songIds = null)
                editPlaylistMembership(playlistId) {
                    playlistEdits.addPlaylistToPlaylist(playlistId, sourcePlaylistId, session.snapshot)
                }.getOrThrow()
                PlaylistChanges.notifyChanged(playlistId)
            }
        }

    suspend fun addToPlaylist(
        playlistId: String,
        videoId: String,
        allowDuplicate: Boolean = true,
        notifyChange: Boolean = true,
        session: PlaybackTrackingSession = playbackTrackingSession(),
    ): Result<Unit> =
        playlistAddMutex.withLock {
            addToPlaylistLocked(playlistId, videoId, allowDuplicate, notifyChange, session).map { }
        }

    /** Adds up to 100 different songs with one request. YouTube accepts or rejects them together. */
    internal suspend fun addSongsToPlaylist(
        playlistId: String,
        videoIds: List<String>,
        session: PlaybackTrackingSession,
    ): Result<Unit> =
        playlistAddMutex.withLock {
            playlistMutation {
                reconcilePlaylistAttempts(session, playlistId.removePrefix("VL"), videoIds.toSet())
                val _ = addPlaylistBatchLocked(playlistId, videoIds, notifyChange = true, session = session).getOrThrow()
            }
        }

    internal suspend fun addToPlaylistLocked(
        playlistId: String,
        videoId: String,
        allowDuplicate: Boolean,
        notifyChange: Boolean,
        session: PlaybackTrackingSession,
    ): Result<String?> =
        playlistMutation {
            reconcilePlaylistAttempts(session, playlistId.removePrefix("VL"), setOf(videoId))
            addPlaylistBatchLocked(playlistId, listOf(videoId), allowDuplicate, notifyChange, session).getOrThrow().singleOrNull()
        }

    internal suspend fun addPlaylistBatchLocked(
        playlistId: String,
        videoIds: List<String>,
        allowDuplicate: Boolean = true,
        notifyChange: Boolean = false,
        session: PlaybackTrackingSession,
    ): Result<List<String>> =
        try {
            playlistEdits.addToPlaylist(playlistId, videoIds, allowDuplicate, session.snapshot).also {
                if (it.isFailure && it.exceptionOrNull() !is PlaylistSongAlreadyPresentException) {
                    playlistMembership.invalidate(innerTube.sessionSnapshot(), playlistId)
                }
                if (it.isSuccess && notifyChange) PlaylistChanges.notifyChanged(playlistId)
            }
        } catch (error: CancellationException) {
            playlistMembership.invalidate(innerTube.sessionSnapshot(), playlistId)
            throw error
        }

    suspend fun movePlaylistSong(
        playlistId: String,
        setVideoId: String,
        successorSetVideoId: String?,
    ): Result<Unit> = playlistEdits.movePlaylistSong(playlistId, setVideoId, successorSetVideoId)

    suspend fun removePlaylistSong(
        playlistId: String,
        setVideoId: String,
        videoId: String,
    ): Result<Unit> = editPlaylistMembership(playlistId) { playlistEdits.removePlaylistSong(playlistId, setVideoId, videoId) }

    suspend fun removePlaylistSongs(
        playlistId: String,
        songs: List<Pair<String, String>>,
        session: PlaybackTrackingSession = playbackTrackingSession(),
    ): Result<Unit> = editPlaylistMembership(playlistId) { playlistEdits.removePlaylistSongs(playlistId, songs, session.snapshot) }

    private suspend fun editPlaylistMembership(
        playlistId: String,
        edit: suspend () -> Result<Unit>,
    ): Result<Unit> {
        val session = innerTube.sessionSnapshot()
        playlistMembership.invalidate(session, playlistId)
        return try {
            edit()
        } finally {
            val current = innerTube.sessionSnapshot()
            if (current == session || current.isDelegationInstallationOf(session) || current.isVisitorPublicationOf(session)) {
                playlistMembership.invalidate(current, playlistId)
            }
        }
    }

    private data class NextRequestKey(
        val session: InnerTube.SessionSnapshot,
        val videoId: String?,
        val playlistId: String?,
        val params: String?,
        val continuation: String?,
    )

    private data class CachedCounterpart(
        val counterpart: MusicVideoCounterpart,
        val cachedAtMs: Long,
    )

    private val nextRequestsLock = SynchronizedObject()
    private val nextRequests = mutableMapOf<NextRequestKey, CompletableDeferred<JsonObject>>()
    private val counterpartCacheLock = SynchronizedObject()
    private val counterpartCache = LinkedHashMap<Pair<Long, String>, CachedCounterpart>()

    fun clearCounterpartCache() {
        synchronized(counterpartCacheLock) {
            counterpartCache.clear()
        }
    }

    fun evictCounterpartCache(videoId: String) {
        synchronized(counterpartCacheLock) {
            counterpartCache.entries.removeAll { (_, entry) ->
                entry.counterpart.sourceVideoId == videoId || entry.counterpart.targetVideoId == videoId
            }
        }
    }

    private fun cacheCounterpartsFromNext(
        sessionGeneration: Long,
        body: JsonObject,
    ) {
        val counterparts = parseAllMusicVideoCounterparts(body, ::parsePlaylistPanelItem)
        if (counterparts.isEmpty()) return
        val nowMs = Clock.System.now().toEpochMilliseconds()
        synchronized(counterpartCacheLock) {
            counterpartCache.entries.removeAll { (key, entry) ->
                key.first != sessionGeneration || nowMs - entry.cachedAtMs > COUNTERPART_CACHE_TTL_MS
            }
            for (counterpart in counterparts) {
                val key = sessionGeneration to counterpart.sourceVideoId
                counterpartCache.remove(key)
                counterpartCache[key] = CachedCounterpart(counterpart, nowMs)
            }
            while (counterpartCache.size > 128) {
                counterpartCache.remove(counterpartCache.keys.first())
            }
        }
    }

    private fun cachedCounterpart(
        sessionGeneration: Long,
        videoId: String,
    ): MusicVideoCounterpart? {
        val nowMs = Clock.System.now().toEpochMilliseconds()
        return synchronized(counterpartCacheLock) {
            val key = sessionGeneration to videoId
            val entry = counterpartCache[key] ?: return@synchronized null
            if (nowMs - entry.cachedAtMs > COUNTERPART_CACHE_TTL_MS) {
                counterpartCache.remove(key)
                null
            } else {
                entry.counterpart
            }
        }
    }

    private suspend fun nextResponse(
        videoId: String? = null,
        playlistId: String? = null,
        params: String? = null,
        continuation: String? = null,
        session: InnerTube.SessionSnapshot = innerTube.sessionSnapshot(),
    ): JsonObject {
        val voteRevision = SongLikeState.voteObservationRevision()
        val key = NextRequestKey(session, videoId, playlistId, params, continuation)
        while (true) {
            val request = CompletableDeferred<JsonObject>()
            val pending = synchronized(nextRequestsLock) { nextRequests.getOrPut(key) { request } }
            if (pending !== request) {
                try {
                    return pending.await().also { requireCurrentSession(session) }
                } catch (error: CancellationException) {
                    currentCoroutineContext().ensureActive()
                    requireCurrentSession(session)
                    synchronized(nextRequestsLock) { if (nextRequests[key] === pending) nextRequests.remove(key) }
                    continue
                }
            }
            try {
                requireCurrentSession(session)
                // View models call this from Main. Even a small response can wait on the vote lock.
                val body =
                    withContext(responseDecodeDispatcher) {
                        val response =
                            innerTube.next(
                                YouTubeClient.WEB_REMIX,
                                videoId,
                                playlistId,
                                params = params,
                                continuation = continuation,
                            )
                        if (!response.status.isSuccess()) YtLogger.w(TAG, "Song next status=${response.status.value}")
                        check(response.status.isSuccess()) { "Next request failed with HTTP ${response.status.value}" }
                        val decoded = response.bodyLimited<JsonObject>(PLAYER_NEXT_RESPONSE_LIMIT)
                        currentCoroutineContext().ensureActive()
                        requireCurrentSession(session)
                        if (session.useLoginForBrowse && innerTube.hasSapCookieAuth(session)) {
                            reconcileSongVotes(decoded, voteRevision)
                        }
                        cacheCounterpartsFromNext(session.generation, decoded)
                        decoded
                    }
                requireCurrentSession(session)
                return body.also(request::complete)
            } catch (error: Throwable) {
                request.completeExceptionally(error)
                throw error
            } finally {
                synchronized(nextRequestsLock) { if (nextRequests[key] === request) nextRequests.remove(key) }
            }
        }
    }

    internal suspend fun getSongLibraryFeedbackToken(
        videoId: String,
        saved: Boolean,
        session: InnerTube.SessionSnapshot,
    ): String {
        val response = nextResponse(videoId = videoId, session = session)
        if (response.isYouTubeLoggedOut()) throw YouTubeSessionExpiredException()
        return checkNotNull(response.songLibraryFeedbackToken(videoId, saved)) { "Missing library feedback token" }
    }

    suspend fun startRadio(videoId: String): List<SongItem> =
        startRadioQueue(videoId, playlistId = if (Settings.shared.classicRecommendations) null else "RDAMVM$videoId").songs

    suspend fun startRadioQueue(
        videoId: String,
        classic: Boolean = Settings.shared.classicRecommendations,
    ): RadioQueuePage {
        val mixPlaylistId = "RDAMVM$videoId"
        if (!classic) return startRadioQueue(videoId, playlistId = mixPlaylistId)

        val session = innerTube.sessionSnapshot()
        val firstPage = parseRadioQueueResponse(nextResponse(videoId, session = session))
        val page =
            if (firstPage.continuation == null && firstPage.songs.isNotEmpty() && firstPage.songs.all { it.id == videoId }) {
                currentCoroutineContext().ensureActive()
                try {
                    val fallback = parseRadioQueueResponse(nextResponse(videoId, playlistId = mixPlaylistId, session = session))
                    when {
                        fallback.continuation == null && fallback.songs.none { it.id != videoId } -> firstPage

                        fallback.songs.any { it.id == videoId } -> fallback

                        // Playback from a pasted link can fall back to the seed metadata.
                        else -> fallback.copy(songs = listOf(firstPage.songs.first()) + fallback.songs)
                    }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (error: Exception) {
                    requireCurrentSession(session)
                    YtLogger.w(TAG, "Classic radio fallback failed type=${error::class.simpleName}")
                    firstPage
                }
            } else {
                firstPage
            }
        requireCurrentSession(session)
        return page.withoutHiddenFeedSongs(seedId = videoId)
    }

    suspend fun startRadioQueue(
        videoId: String,
        playlistId: String?,
        params: String? = null,
    ): RadioQueuePage {
        val page = parseRadioQueueResponse(nextResponse(videoId, playlistId, params))
        return page.withoutHiddenFeedSongs(seedId = videoId)
    }

    suspend fun continueRadioQueue(continuation: String): RadioQueuePage {
        val page = parseRadioQueueResponse(nextResponse(continuation = continuation))
        return page.withoutHiddenFeedSongs(seedId = null)
    }

    // Radio is a feed, but the song the user picked to start it stays.
    private fun RadioQueuePage.withoutHiddenFeedSongs(seedId: String?): RadioQueuePage {
        val feed = BlockedContent.feedSnapshot()
        val seed = BlockedContent.snapshot()
        return copy(songs = songs.filterNot { (if (it.id == seedId) seed else feed).isBlocked(it) })
    }

    suspend fun getMusicVideoCounterpart(
        videoId: String,
        params: String? = null,
    ): MusicVideoCounterpart? {
        val session = innerTube.sessionSnapshot()
        if (params == null) {
            cachedCounterpart(session.generation, videoId)?.let { return it }
        }
        val response = nextResponse(videoId = videoId, params = params, session = session)
        val counterpart = withContext(responseDecodeDispatcher) { parseMusicVideoCounterpart(response, videoId, ::parsePlaylistPanelItem) }
        requireCurrentSession(session)
        if (counterpart == null) {
            YtLogger.d(TAG, "No authoritative music video counterpart in /next response")
        }
        return counterpart
    }

    suspend fun startArtistRadio(channelId: String): List<SongItem> {
        return try {
            if (ArtistEntity.isUnlinkedId(channelId)) {
                // Without a channel there is no artist radio, so start from one of the stored songs.
                val seed = getArtistSongs(channelId).firstOrNull { !it.isUnavailable && !it.isLocal } ?: return emptyList()
                return startRadio(seed.id)
            }
            val session = innerTube.sessionSnapshot()
            val artistResponse =
                innerTube
                    .browse(YouTubeClient.WEB_REMIX, browseId = channelId, setLogin = true)
                    .bodyLimited<BrowseResponse>(FEED_RESPONSE_LIMIT)
            requireCurrentSession(session)
            val endpoint = YouTubeArtistParser.parseArtistRadioEndpoint(artistResponse) ?: return emptyList()
            val playlistId = endpoint["playlistId"]?.jsonPrimitive?.contentOrNull?.takeIf(String::isNotBlank) ?: return emptyList()
            val response =
                nextResponse(
                    videoId = endpoint["videoId"]?.jsonPrimitive?.contentOrNull,
                    playlistId = playlistId,
                    params = endpoint["params"]?.jsonPrimitive?.contentOrNull,
                )
            requireCurrentSession(session)
            BlockedContent.filterSongs(parseRadioResponse(response), BlockedContent.feedSnapshot())
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            emptyList()
        }
    }

    suspend fun getSongMetadata(videoId: String): SongItem? = getSongsMetadata(listOf(videoId)).firstOrNull()

    internal suspend fun getOfflineSongForImport(videoId: String): SongItem? =
        try {
            offlineSongMetadata(listOf(videoId)).singleOrNull()?.takeIf { it.id == videoId && !it.isUnavailable }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            YtLogger.w(TAG, "Offline import metadata failed type=${error::class.simpleName}")
            null
        }

    /** Reads a song's names in another language through a signed-out session, without changing the app's content language. */
    internal suspend fun getSongMetadataInLanguage(
        videoId: String,
        language: String,
    ): SongItem? {
        val guest = innerTube.createIsolatedSession(includeAccount = false)
        try {
            guest.locale = guest.locale.copy(hl = language)
            return YouTubeRepository(guest).getSongMetadataForImport(videoId)
        } finally {
            guest.close()
        }
    }

    internal suspend fun getSongMetadataForImport(videoId: String): SongItem? =
        getSongsMetadata(listOf(videoId), throwOnFailure = true).firstOrNull()

    suspend fun getSongsMetadata(videoIds: List<String>): List<SongItem> = getSongsMetadata(videoIds, throwOnFailure = false)

    private suspend fun getSongsMetadata(
        videoIds: List<String>,
        throwOnFailure: Boolean,
    ): List<SongItem> {
        if (!PlaybackNetworkStateStore.current.connected) {
            val offline = offlineSongMetadata(videoIds)
            check(!throwOnFailure || offline.size == videoIds.size) { "Network unavailable for track resolution" }
            return offline
        }
        val session = innerTube.sessionSnapshot()
        return try {
            videoIds.distinct().chunked(50).flatMap { ids ->
                try {
                    requireCurrentSession(session)
                    val response = innerTube.getQueue(YouTubeClient.WEB_REMIX, videoIds = ids, playlistId = null)
                    if (!response.status.isSuccess()) {
                        YtLogger.w(TAG, "Song queue metadata status=${response.status.value}")
                        throw InnerTubeHttpException("song queue metadata", response.status)
                    }
                    val songs =
                        response
                            .bodyLimited<GetQueueResponse>(PLAYER_NEXT_RESPONSE_LIMIT)
                            .queueDatas
                            .orEmpty()
                            .mapNotNull { it.content?.let(::parsePlaylistPanelItem) }
                            .filter { it.id in ids && it.title.isNotBlank() }
                    requireCurrentSession(session)
                    songs
                } catch (e: CancellationException) {
                    throw e
                } catch (error: Exception) {
                    YtLogger.e(TAG, "Song queue metadata failed type=${error::class.simpleName}")
                    if (throwOnFailure) throw error
                    offlineSongMetadata(ids)
                }
            }
        } catch (error: CancellationException) {
            if (!canRetrySessionRead(session)) throw error
            getSongsMetadata(videoIds, throwOnFailure)
        }
    }

    private suspend fun offlineSongMetadata(videoIds: List<String>): List<SongItem> {
        val available = offlineSongAvailabilityProvider()?.songIds()
        val songs =
            databaseProvider()
                ?.dao()
                ?.getSongsByIds(videoIds)
                ?.filter { it.isAvailableOffline(available) }
                ?.associateBy { it.id }
                .orEmpty()
        return videoIds.distinct().mapNotNull { songs[it]?.toSongItem() }
    }

    suspend fun resolveSongAlbum(song: SongItem): AlbumTiny? {
        if (song.isLocal || song.isUploaded || song.isPodcast || song.album?.id.isAlbumBrowseId()) return song.album
        val session = innerTube.sessionSnapshot()
        return try {
            val resolved =
                getSongAlbum(song.id)?.takeIf { it.id.isAlbumBrowseId() }
                    ?: getSongMetadata(song.id)?.album?.takeIf { it.id.isAlbumBrowseId() }
                    ?: song.album?.takeIf { it.id == null }
            YtLogger.w(TAG, "Song album videoId=${song.id} suppliedId=${song.album?.id} resolvedId=${resolved?.id}")
            currentPageSession(session)
            resolved
        } catch (error: CancellationException) {
            if (!canRetrySessionRead(session)) throw error
            resolveSongAlbum(song)
        }
    }

    suspend fun getSongAlbum(videoId: String): AlbumTiny? {
        return try {
            val response = nextResponse(videoId = videoId)

            val contents =
                response["contents"]
                    ?.jsonObject
                    ?.get("singleColumnMusicWatchNextResultsRenderer")
                    ?.jsonObject
                    ?.get("tabbedRenderer")
                    ?.jsonObject
                    ?.get("watchNextTabbedResultsRenderer")
                    ?.jsonObject
                    ?.get("tabs")
                    ?.jsonArray
                    ?.getOrNull(0)
                    ?.jsonObject
                    ?.get("tabRenderer")
                    ?.jsonObject
                    ?.get("content")
                    ?.jsonObject
                    ?.get("musicQueueRenderer")
                    ?.jsonObject
                    ?.get("content")
                    ?.jsonObject
                    ?.get("playlistPanelRenderer")
                    ?.jsonObject
                    ?.get("contents")
                    ?.jsonArray

            val renderer =
                contents
                    ?.firstOrNull()
                    ?.jsonObject
                    ?.get("playlistPanelVideoRenderer")
                    ?.jsonObject ?: return null

            if (renderer["videoId"]?.jsonPrimitive?.contentOrNull != videoId) return null

            val runs = renderer["longBylineText"]?.jsonObject?.get("runs")?.jsonArray
            runs?.forEach { run ->
                val text = run.jsonObject["text"]?.jsonPrimitive?.contentOrNull ?: return@forEach
                val browseId =
                    run.jsonObject["navigationEndpoint"]
                        ?.jsonObject
                        ?.get("browseEndpoint")
                        ?.jsonObject
                        ?.get("browseId")
                        ?.jsonPrimitive
                        ?.contentOrNull
                if (browseId != null &&
                    (browseId.startsWith("MPREb") || browseId.contains("release_detail"))
                ) {
                    return AlbumTiny(browseId, text)
                }
            }
            null
        } catch (e: CancellationException) {
            throw e
        } catch (error: Exception) {
            YtLogger.e(TAG, "Song album videoId=$videoId lookup failed type=${error::class.simpleName}")
            null
        }
    }

    internal val hasAuthenticatedSession: Boolean get() = innerTube.hasSapCookieAuth()

    suspend fun subscribeChannel(
        channelId: String,
        subscribe: Boolean,
    ): Boolean =
        try {
            val response =
                if (subscribe) {
                    innerTube.subscribeChannel(YouTubeClient.WEB_REMIX, channelId)
                } else {
                    innerTube.unsubscribeChannel(YouTubeClient.WEB_REMIX, channelId)
                }
            check(response.status.isSuccess()) { "Subscription update failed with HTTP ${response.status.value}" }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            false
        }

    internal suspend fun fetchPlaylistThumbnail(playlistId: String): String? {
        val session = innerTube.sessionSnapshot()
        val response =
            innerTube
                .browse(YouTubeClient.WEB_REMIX, browseId = playlistId.toPlaylistBrowseId(), setLogin = true)
                .bodyLimited<BrowseResponse>(FEED_RESPONSE_LIMIT)
        requireVisitorCompatibleSession(session)
        return YouTubePlaylistParser.microformatThumbnail(response)
    }

    suspend fun fetchArtistThumbnail(browseId: String): String? =
        try {
            val response =
                innerTube
                    .browse(
                        YouTubeClient.WEB_REMIX,
                        browseId = browseId,
                        setLogin = true,
                    ).bodyLimited<BrowseResponse>(FEED_RESPONSE_LIMIT)
            val header = response.header
            val h =
                header?.musicImmersiveHeaderRenderer
                    ?: header?.musicVisualHeaderRenderer
                    ?: header?.musicHeaderRenderer
                    ?: header?.musicDetailHeaderRenderer
            val thumbnail =
                h
                    ?.get(
                        "thumbnail",
                    )?.jsonObject
                    ?.get(
                        "musicThumbnailRenderer",
                    )?.jsonObject
                    ?.get(
                        "thumbnail",
                    )?.jsonObject
                    ?.get("thumbnails")
                    ?.jsonArray
                    ?.lastOrNull()
                    ?.jsonObject
                    ?.get("url")
                    ?.jsonPrimitive
                    ?.contentOrNull
                    ?: h
                        ?.get(
                            "foregroundThumbnail",
                        )?.jsonObject
                        ?.get(
                            "musicThumbnailRenderer",
                        )?.jsonObject
                        ?.get(
                            "thumbnail",
                        )?.jsonObject
                        ?.get("thumbnails")
                        ?.jsonArray
                        ?.lastOrNull()
                        ?.jsonObject
                        ?.get("url")
                        ?.jsonPrimitive
                        ?.contentOrNull
                    ?: h
                        ?.get(
                            "backgroundImage",
                        )?.jsonObject
                        ?.get(
                            "musicThumbnailRenderer",
                        )?.jsonObject
                        ?.get(
                            "thumbnail",
                        )?.jsonObject
                        ?.get("thumbnails")
                        ?.jsonArray
                        ?.lastOrNull()
                        ?.jsonObject
                        ?.get("url")
                        ?.jsonPrimitive
                        ?.contentOrNull
            thumbnail
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
}

internal fun artistSectionsWithLatestRelease(sections: Map<String, List<YTItem>>): Map<String, List<YTItem>> {
    // shortcut: Year-only cards use server order for ties; use full dates when the API exposes them.
    val artist = sections["header"]?.filterIsInstance<ArtistItem>()?.firstOrNull()
    val latest =
        sections.values
            .flatten()
            .filterIsInstance<AlbumItem>()
            .filter { album ->
                artist == null || album.artists.isEmpty() ||
                    album.artists.any { it.id == artist.id || it.name == artist.title }
            }.maxWithOrNull(compareBy { it.year?.toIntOrNull() })
            ?: return sections.filterKeys { it != "latest_release" }
    return linkedMapOf<String, List<YTItem>>("latest_release" to listOf(latest)).apply {
        putAll(sections.filterKeys { it != "latest_release" })
    }
}

internal fun PlaylistItem.isUserPlaylist(): Boolean =
    !id.equals("LM", ignoreCase = true) &&
        !id.equals("VLLM", ignoreCase = true) &&
        !id.equals("RDPN", ignoreCase = true) &&
        !id.equals("VLRDPN", ignoreCase = true) &&
        !id.equals("SE", ignoreCase = true) &&
        !id.equals("VLSE", ignoreCase = true)

internal fun String.isMixPlaylistId(): Boolean = removePrefix("VL").let { it.startsWith("RD") && !it.startsWith("RDCL") && it != "RDPN" }

internal fun String.toPlaylistBrowseId(): String =
    if (
        startsWith("FEmusic_library_") ||
        startsWith("VL") ||
        startsWith("LM:")
    ) {
        this
    } else {
        "VL$this"
    }

internal fun String?.isAlbumBrowseId(): Boolean = this != null && (startsWith("MPREb") || startsWith("FEmusic_release_detail"))

internal fun JsonObject.isYouTubeLoggedOut(): Boolean {
    val context = this["responseContext"].asObject() ?: return false
    context["mainAppWebResponseContext"]
        .asObject()
        ?.get("loggedOut")
        ?.jsonPrimitive
        ?.booleanOrNull
        ?.let { return it }
    return context["serviceTrackingParams"].asArray().orEmpty().any { service ->
        service.asObject()?.let { tracking ->
            tracking["service"].primitiveText() == "GFEEDBACK" &&
                tracking["params"].asArray().orEmpty().any { param ->
                    param.asObject()?.let { it["key"].primitiveText() == "logged_in" && it["value"].primitiveText() == "0" } == true
                }
        } == true
    }
}
