@file:Suppress("ktlint:standard:no-wildcard-imports")

package com.metrolist.shared.discord

import androidx.compose.runtime.snapshotFlow
import com.metrolist.shared.discord.DiscordDefaults.DISCORD_APP_ID
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.app_name
import com.metrolist.shared.generated.resources.discord_browsing
import com.metrolist.shared.generated.resources.discord_paused_track
import com.metrolist.shared.network.hasHttpTransportFailureInCauseChain
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.utils.MetrolistClock
import com.metrolist.shared.youtube.playback.PlaybackEventKind
import com.metrolist.shared.youtube.playback.PlaybackEventLog
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import io.ktor.client.*
import io.ktor.client.request.*
import io.ktor.client.statement.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.*
import org.jetbrains.compose.resources.getString
import kotlin.concurrent.Volatile
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeMark
import kotlin.time.TimeSource

@Serializable
data class DiscordUser(
    val id: String,
    val username: String,
    val name: String,
    val avatar: String?,
)

data class DiscordErrorInfo(
    val type: String,
    val message: String,
)

object DiscordRpcManager {
    private const val TAG = "DiscordSvc"

    @Volatile private var initialized: Boolean = false

    @Volatile private var shuttingDown: Boolean = false

    @Volatile private var ready: Boolean = false

    @Volatile private var authorized: Boolean = false

    @Volatile private var accessToken: String? = null

    @Volatile private var lastActivity: ActivityPayload? = null

    @Volatile private var rejectedActivity: DiscordActivity? = null

    @Volatile private var pendingPresence: PresenceAttempt? = null

    @Volatile private var currentSongId: String? = null

    @Volatile private var currentIsPlaying: Boolean = false

    @Volatile private var imageResolutionJob: Job? = null

    @Volatile private var needsPresenceResend: Boolean = false

    @Volatile private var pendingActivity: PendingActivity? = null

    @Volatile private var presenceGeneration = 0L
    private val presenceActive = MutableStateFlow(false)
    private val foreground = MutableStateFlow(false)

    // Keep the pause time after expiry so refreshes cannot restore an expired track.
    private val requestedActivity = MutableStateFlow<RequestedActivity?>(null)
    private val activityRevision = MutableStateFlow(0L)
    private var activityJob: Job? = null

    @Volatile private var gatewayRequested = false
    private var lifecycleJob: Job? = null
    private val reconnectMutex = Mutex()
    private val destroyMutex = Mutex()
    private val accountGeneration = DiscordConnectionGeneration()
    private var profileJob: Job? = null

    @Volatile private var refreshRetryJob: Job? = null

    @Volatile private var refreshReconnectJob: Job? = null
    private val refreshBackoff = DiscordReconnectBackoff()

    private enum class GatewayAuth { NORMAL, NEEDS_REFRESH, REFRESHED, REJECTED }

    @Volatile private var gatewayAuth = GatewayAuth.NORMAL
    private var refreshRetryGeneration = accountGeneration.current()
    private var refreshNotBefore: TimeMark? = null
    private var refreshRateLimit: TimeMark? = null

    private val _accessTokenFlow = MutableStateFlow<String?>(null)
    val accessTokenFlow: StateFlow<String?> = _accessTokenFlow

    private val _connectionStatus = MutableStateFlow(Status.Disconnected)
    val connectionStatus: StateFlow<Status> = _connectionStatus

    private val _lastError = MutableStateFlow<DiscordErrorInfo?>(null)
    val lastError: StateFlow<DiscordErrorInfo?> = _lastError

    private val _currentUser = MutableStateFlow<DiscordUser?>(null)
    val currentUser: StateFlow<DiscordUser?> = _currentUser

    private var scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var httpClient: HttpClient? = null
    private var gateway: DiscordGateway? = null
    private var presenceSender: DiscordPresenceSender? = null

    val auth: DiscordAuth by lazy { DiscordAuth(httpClient!!) }

    enum class Status { Disconnected, Authorizing, Connected }

    enum class RefreshResult { Queued, RateLimited, NotReady, Error }

    private data class PendingActivity(
        val activity: DiscordActivity,
        val songId: String?,
        val isPlaying: Boolean,
        val status: PresenceStatus,
        // Refresh rebuilds the activity without the localized pause label.
        val source: DiscordActivity = activity,
    )

    private data class PresenceAttempt(
        val generation: Long,
        val activity: ActivityPayload?,
    )

    private data class RequestedActivity(
        val playback: PendingActivity,
        val pausedSince: TimeMark?,
    )

    private val _settingsRevision = MutableStateFlow(0L)
    val settingsRevision = _settingsRevision.asStateFlow()

    fun notifySettingsChanged() {
        _settingsRevision.update { it + 1 }
        currentSongId = null
        currentIsPlaying = false
    }

    fun init(httpClient: HttpClient) = init(httpClient, Dispatchers.Default)

    internal fun init(
        httpClient: HttpClient,
        dispatcher: CoroutineDispatcher,
    ) {
        if (initialized && scope.isActive) return
        scope = CoroutineScope(SupervisorJob() + dispatcher)

        this.httpClient = httpClient
        this.gateway =
            DiscordGateway(
                { "Bearer ${accessToken ?: ""}" },
                scope,
                httpClient,
                connectionAllowed = ::connectionAllowed,
            )

        presenceSender = DiscordPresenceSender(scope, send = { frame, source -> gateway?.sendPresenceAndAwait(frame, source) == true })
        refreshBackoff.reset()
        shuttingDown = false
        initialized = true
        _connectionStatus.value = Status.Disconnected
        startEventCollection()
        observeActivity()

        val settings = Settings.shared
        val restoringGeneration = accountGeneration.current()
        lifecycleJob =
            scope.launch {
                if (accountGeneration.isCurrent(restoringGeneration)) {
                    val saved = DiscordTokenStore.retrieve()
                    if (!saved.isNullOrEmpty() && accountGeneration.isCurrent(restoringGeneration)) reconnectWithToken(saved)
                }
                discordGatewayConnectionAllowed(
                    enabled =
                        snapshotFlow { settings.enableDiscordIntegration }.onEach { enabled ->
                            if (!enabled) {
                                clear()
                                refreshBackoff.reset()
                            }
                        },
                    active =
                        combine(presenceActive, discordSettingsVisible, foreground) { active, settingsVisible, foreground ->
                            active || (settingsVisible && foreground)
                        },
                    online = PlaybackNetworkStateStore.state.map { it.connected },
                ).collect { allowed ->
                    gatewayRequested = allowed
                    if (allowed) {
                        reconnect()
                    } else {
                        suspendGateway()
                    }
                }
            }
    }

    private fun connectionAllowed(): Boolean = gateway?.configurationRejected != true && connectionRequested()

    private fun connectionRequested(): Boolean =
        gatewayRequested && Settings.shared.enableDiscordIntegration && !shuttingDown &&
            accessToken != null && PlaybackNetworkStateStore.current.connected

    private suspend fun suspendGateway() {
        if (ready) PlaybackEventLog.info(PlaybackEventKind.SYNC, "Discord gateway suspended.")
        refreshRetryJob?.cancel()
        refreshRetryJob = null
        val finalFrame =
            if (ready) DiscordPresence.buildPresenceUpdate(PresenceStatus.Online, activities = emptyList()) else null
        presenceSender?.reset()
        imageResolutionJob?.cancel()
        imageResolutionJob = null
        presenceGeneration++
        pendingPresence = null
        lastActivity = null
        needsPresenceResend = pendingActivity != null
        ready = false
        authorized = false
        flushDiscordPresenceBeforeClose(finalFrame != null) { clearPresence ->
            gateway?.suspendConnection(finalFrameJson = finalFrame.takeIf { clearPresence })
        }
        _connectionStatus.value = Status.Disconnected
    }

    private fun startEventCollection() {
        scope.launch {
            gateway?.events?.collect { event -> handleGatewayEvent(event) }
        }
    }

    fun setError(
        type: String,
        message: String? = null,
    ) {
        _lastError.value = DiscordErrorInfo(type, message ?: type)
    }

    fun clearLastError() {
        _lastError.value = null
    }

    private fun clearActivityRejection() {
        rejectedActivity = null
        gateway?.clearPayloadRejection()
    }

    private fun closeAccountGateway() {
        gateway?.close()
        clearActivityRejection()
    }

    fun storeAndConnect(
        accessToken: String,
        refreshToken: String,
        expiresInSec: Long,
    ) {
        val generation = accountGeneration.next()
        closeAccountGateway()
        profileJob?.cancel()
        _currentUser.value = null
        DiscordTokenStore.storeFull(accessToken, refreshToken, expiresInSec)
        gatewayAuth = GatewayAuth.NORMAL
        this.accessToken = accessToken
        _accessTokenFlow.value = accessToken
        refreshRetryJob?.cancel()
        refreshRetryJob = null

        scope.launch {
            reconnectMutex.withLock {
                refreshBackoff.reset()
                performConnection(accessToken, generation)
            }
        }
    }

    private suspend fun performConnection(
        token: String,
        generation: Long,
    ) {
        fun current() =
            accountGeneration.isCurrent(generation) && accessToken == token &&
                connectionAllowed()
        if (!current()) return
        _connectionStatus.value = Status.Authorizing
        PlaybackEventLog.info(PlaybackEventKind.SYNC, "Discord gateway connecting.")
        presenceSender?.setReady(false)
        ready = false
        authorized = false
        try {
            gateway?.close()
            gateway?.forgetSession()
            if (gateway?.connect() != true) return
            if (!current()) return
            gateway?.identify("Bearer $token")
            authorized = true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (!current()) return
            Logger.e(TAG, "Failed to connect", e)
            _connectionStatus.value = Status.Disconnected
            ready = false
            setError("discord_error_connection_failed", e.message)
        }
    }

    suspend fun fetchCurrentUser(token: String): DiscordUser? {
        val client = httpClient ?: return null
        return try {
            val response =
                client.get("${DiscordDefaults.API}/users/@me") {
                    header("User-Agent", DiscordDefaults.userAgent)
                    header("Authorization", "Bearer $token")
                }
            if (response.status.value in 200..299) {
                val json = Json.parseToJsonElement(response.bodyAsText()).jsonObject
                val id = json["id"]?.jsonPrimitive?.content ?: ""
                val username = json["username"]?.jsonPrimitive?.content ?: ""
                val name = json["global_name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: username
                val avatarHash = json["avatar"]?.jsonPrimitive?.contentOrNull
                val avatar = if (!avatarHash.isNullOrEmpty()) "https://cdn.discordapp.com/avatars/$id/$avatarHash.png" else null
                DiscordUser(id, username, name, avatar)
            } else {
                null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            if (!e.hasHttpTransportFailureInCauseChain()) {
                PlaybackEventLog.error(PlaybackEventKind.SYNC, TAG, "Fetching current Discord user failed", e)
            }
            Logger.e(TAG, "fetchCurrentUser failed", e)
            null
        }
    }

    fun setActivity(
        activity: DiscordActivity,
        songId: String? = null,
        isPlaying: Boolean = true,
        status: PresenceStatus = PresenceStatus.Online,
        force: Boolean = false,
        isLoading: Boolean = false,
    ): Boolean {
        if (shuttingDown || !Settings.shared.enableDiscordIntegration) return false
        requestedActivity.update { previous ->
            RequestedActivity(
                playback = PendingActivity(activity, songId, isPlaying, status),
                pausedSince =
                    if (isPlaying || isLoading) {
                        null
                    } else {
                        previous?.pausedSince?.takeIf { previous.playback.songId == songId } ?: TimeSource.Monotonic.markNow()
                    },
            )
        }
        if (force) activityRevision.update { it + 1L }
        return initialized
    }

    fun setForeground(active: Boolean) {
        foreground.value = active
    }

    private fun observeActivity() {
        activityJob =
            scope.launch {
                var publishedRevision = activityRevision.value
                combine(
                    requestedActivity,
                    foreground,
                    snapshotFlow { Settings.shared.enableDiscordIntegration },
                ) { requested, foreground, enabled -> Triple(requested, foreground, enabled) }
                    .combine(activityRevision) { state, revision -> state to revision }
                    .collectLatest { (state, revision) ->
                        val (requested, foreground, enabled) = state
                        val expiresAt = requested?.pausedSince?.plus(10.seconds)
                        val remaining = expiresAt?.let { -it.elapsedNow() }
                        if (!enabled || (!foreground && requested == null) || remaining?.isPositive() == false) {
                            clearPublishedActivity()
                            return@collectLatest
                        }
                        val playback = requested?.playback
                        val activity =
                            if (playback == null) {
                                DiscordActivity(
                                    activityType = ActivityType.Playing.code,
                                    name = getString(Res.string.app_name),
                                    state = getString(Res.string.discord_browsing),
                                    details = null,
                                    startTimestamp = 0L,
                                    endTimestamp = null,
                                    largeImage = null,
                                    largeText = null,
                                    smallImage = null,
                                    smallText = null,
                                    button1Label = null,
                                    button1Url = null,
                                    button2Label = null,
                                    button2Url = null,
                                )
                            } else if (remaining != null) {
                                playback.activity.copy(
                                    details =
                                        getString(
                                            Res.string.discord_paused_track,
                                            playback.activity.details?.takeIf { it.isNotBlank() } ?: playback.activity.name.orEmpty(),
                                        ),
                                    startTimestamp = 0L,
                                    endTimestamp = null,
                                )
                            } else {
                                playback.activity
                            }
                        val force = revision != publishedRevision
                        publishedRevision = revision
                        val pending = playback?.copy(activity = activity) ?: PendingActivity(activity, null, false, PresenceStatus.Online)
                        publishActivity(pending, force, expiresAt)
                        if (expiresAt != null) {
                            delay(-expiresAt.elapsedNow())
                            clearPublishedActivity()
                        }
                    }
            }
    }

    private fun publishActivity(
        pending: PendingActivity,
        force: Boolean,
        expiresAt: TimeMark?,
    ): Boolean {
        if (shuttingDown || !Settings.shared.enableDiscordIntegration) return false
        val activity = pending.activity
        val songId = pending.songId
        val status = pending.status
        val samePending =
            pendingActivity?.let { it.songId == songId && it.status == status && sameDiscordActivity(it.activity, activity) } == true
        pendingActivity = pending
        presenceActive.value = true
        if (!ready) {
            if (!samePending && accessToken != null) {
                PlaybackEventLog.info(PlaybackEventKind.SYNC, "Discord presence waiting for gateway.")
            }
            return false
        }

        val buttons =
            buildList {
                if (!activity.button1Label.isNullOrEmpty() && !activity.button1Url.isNullOrEmpty()) {
                    add(activity.button1Label to activity.button1Url)
                }
                if (!activity.button2Label.isNullOrEmpty() && !activity.button2Url.isNullOrEmpty()) {
                    add(activity.button2Label to activity.button2Url)
                }
            }

        if (!samePending) imageResolutionJob?.cancel()

        val largeImageUrl = activity.largeImage.discordArtworkUrl()
        val smallImageUrl = activity.smallImage.discordArtworkUrl()
        val largeCached = largeImageUrl?.let { DiscordExternalAssets.peekCache(it) }
        val smallCached = smallImageUrl?.let { DiscordExternalAssets.peekCache(it) }
        val allCached = (largeImageUrl == null || largeCached != null) && (smallImageUrl == null || smallCached != null)

        val queued = sendPresence(pending, largeCached, smallCached, buttons, force, expiresAt)

        if (allCached || accessToken == null || (samePending && imageResolutionJob?.isActive == true)) return queued

        imageResolutionJob =
            scope.launch {
                val imageUrls = listOfNotNull(largeImageUrl, smallImageUrl)
                var sentLarge = largeCached
                var sentSmall = smallCached
                while (true) {
                    val client = httpClient ?: return@launch
                    val token = accessToken ?: return@launch
                    val resolved = DiscordExternalAssets.resolveAll(imageUrls, DISCORD_APP_ID, "Bearer $token", client)

                    val newLarge = largeImageUrl?.let { resolved[it] } ?: sentLarge
                    val newSmall = smallImageUrl?.let { resolved[it] } ?: sentSmall
                    val latest = pendingActivity ?: return@launch
                    if (latest.songId != songId || latest.status != status || !sameDiscordActivity(latest.activity, activity)) return@launch
                    if (newLarge != sentLarge || newSmall != sentSmall) {
                        sendPresence(latest, newLarge, newSmall, buttons, expiresAt = expiresAt)
                        sentLarge = newLarge
                        sentSmall = newSmall
                    }
                    if (imageUrls.all { it in resolved }) return@launch
                    // Failed lookups back off inside the resolver; earlier wakeups return without a request.
                    delay(30.seconds)
                }
            }
        return queued
    }

    private fun sendPresence(
        pending: PendingActivity,
        largeImage: String?,
        smallImage: String?,
        buttons: List<Pair<String, String>>,
        force: Boolean = false,
        expiresAt: TimeMark? = null,
    ): Boolean {
        if (shuttingDown || pendingActivity == null) return false
        val sender = presenceSender ?: return false
        val activity = pending.activity
        val payload =
            DiscordPresence.buildActivity(
                name = activity.name ?: "",
                type = activityTypeFromInt(activity.activityType),
                applicationId = DISCORD_APP_ID,
                url = activity.streamingUrl,
                detailsUrl = activity.detailsUrl,
                details = activity.details,
                state = activity.state,
                largeImage = largeImage,
                largeText = activity.largeText,
                smallImage = smallImage,
                smallText = activity.smallText,
                startMs = activity.startTimestamp.takeIf { it > 0 },
                endMs = activity.endTimestamp?.takeIf { it > 0 },
                buttons = buttons,
            )
        val pendingClear = pendingPresence?.activity == null && pendingPresence != null
        if (!pendingClear &&
            !shouldSendDiscordPresence(lastActivity, pendingPresence?.activity, payload, needsPresenceResend || force)
        ) {
            return false
        }
        val generation = ++presenceGeneration
        val attempt = PresenceAttempt(generation, payload)
        pendingPresence = attempt
        val json = DiscordPresence.buildPresenceUpdate(pending.status, activities = listOf(payload))
        Logger.i(TAG, "presence attempt generation=$generation images=${largeImage != null || smallImage != null}")
        sender.submit(
            json,
            source = pending.source,
            kind =
                when {
                    expiresAt != null -> DiscordPresenceKind.PAUSED
                    pending.isPlaying -> DiscordPresenceKind.PLAYING
                    pending.songId == null -> DiscordPresenceKind.BROWSING
                    else -> DiscordPresenceKind.LOADING
                },
            onSuccess = success@{
                if (pendingPresence != attempt || generation != presenceGeneration || pendingActivity == null) return@success
                lastActivity = payload
                currentSongId = pendingActivity?.songId
                currentIsPlaying = pendingActivity?.isPlaying == true
                needsPresenceResend = false
                pendingPresence = null
                Logger.i(TAG, "presence submitted generation=$generation")
            },
            onFailure = failure@{
                if (pendingPresence != attempt || generation != presenceGeneration) return@failure
                needsPresenceResend = true
                Logger.w(TAG, "presence failed generation=$generation")
            },
            expiresAt = expiresAt,
        )
        return true
    }

    private fun activityTypeFromInt(type: Int): ActivityType =
        when (type) {
            0 -> ActivityType.Playing
            1 -> ActivityType.Streaming
            2 -> ActivityType.Listening
            3 -> ActivityType.Watching
            5 -> ActivityType.Competing
            else -> ActivityType.Listening
        }

    fun clear(): Boolean {
        if (shuttingDown) return false
        requestedActivity.value = null
        return initialized
    }

    private fun clearPublishedActivity(): Boolean {
        if (shuttingDown) return false
        pendingActivity = null
        presenceActive.value = false
        imageResolutionJob?.cancel()
        imageResolutionJob = null
        if (pendingPresence?.activity == null && pendingPresence != null) return true
        presenceGeneration++
        val priorAttempt = pendingPresence
        if (lastActivity == null && priorAttempt?.activity == null) return false
        val sender = presenceSender ?: return false
        val generation = presenceGeneration
        val attempt = PresenceAttempt(generation, null)
        pendingPresence = attempt
        val json = DiscordPresence.buildPresenceUpdate(PresenceStatus.Online, activities = emptyList())
        Logger.i(TAG, "presence clear attempt")
        sender.submit(
            json,
            source = null,
            kind = DiscordPresenceKind.CLEAR,
            onSuccess = success@{
                if (pendingPresence != attempt || generation != presenceGeneration || pendingActivity != null) return@success
                currentSongId = null
                currentIsPlaying = false
                lastActivity = null
                needsPresenceResend = false
                pendingPresence = null
                Logger.i(TAG, "presence clear submitted")
            },
            onFailure = failure@{
                if (pendingPresence != attempt || generation != presenceGeneration) return@failure
                needsPresenceResend = true
                Logger.w(TAG, "presence clear failed")
            },
        )
        return true
    }

    fun reconnectWithToken(token: String) {
        if (!initialized || shuttingDown) return
        if (accessToken != token) {
            accountGeneration.next()
            closeAccountGateway()
            gatewayAuth = GatewayAuth.NORMAL
            profileJob?.cancel()
            _currentUser.value = null
        }
        accessToken = token
        _accessTokenFlow.value = token
        reconnect()
    }

    private fun reconnect(rejectedConnection: Long? = null): Job? {
        if (!connectionAllowed()) return null
        val generation = accountGeneration.current()
        return scope.launch {
            reconnectMutex.withLock {
                if (!connectionAllowed() || !accountGeneration.isCurrent(generation)) return@withLock
                if (refreshRetryGeneration != generation) {
                    // Local backoff belongs to the account. Discord's Retry-After covers the route.
                    refreshRetryGeneration = generation
                    refreshNotBefore = null
                    refreshBackoff.reset()
                }
                val token = accessToken ?: return@withLock
                if (rejectedConnection != null && gateway?.isCurrent(rejectedConnection) != true) return@withLock
                refreshRetryJob?.cancel()
                refreshRetryJob = null
                val expiresAt = DiscordTokenStore.getExpiresAt()
                val nowSec = MetrolistClock.nowMs() / 1000
                if (rejectedConnection != null && gatewayAuth != GatewayAuth.REJECTED) {
                    // One refresh may recover an expired token. A second rejection needs a new login.
                    gatewayAuth = if (gatewayAuth == GatewayAuth.REFRESHED) GatewayAuth.REJECTED else GatewayAuth.NEEDS_REFRESH
                }
                if (gatewayAuth == GatewayAuth.REJECTED) {
                    setError("discord_error_token_refresh_failed")
                    return@withLock
                }
                if (gatewayAuth == GatewayAuth.NEEDS_REFRESH || (expiresAt > 0 && (expiresAt - nowSec) < 3600)) {
                    val remaining = listOfNotNull(refreshNotBefore, refreshRateLimit).maxOfOrNull { -it.elapsedNow() }
                    if (remaining != null && remaining.isPositive()) {
                        scheduleRefreshRetry(token, remaining.inWholeMilliseconds.coerceAtLeast(1L))
                        return@withLock
                    }
                    try {
                        val refreshToken = DiscordTokenStore.getRefreshToken()
                        if (refreshToken != null) {
                            val auth = DiscordAuth(httpClient!!)
                            val res = auth.refresh(refreshToken)
                            if (accessToken != token || shuttingDown || !accountGeneration.isCurrent(generation)) return@withLock
                            DiscordTokenStore.storeFull(res.accessToken, res.refreshToken, res.expiresInSec)
                            accessToken = res.accessToken
                            _accessTokenFlow.value = res.accessToken
                            gatewayAuth = GatewayAuth.REFRESHED
                        } else if (gatewayAuth == GatewayAuth.NEEDS_REFRESH) {
                            setError("discord_error_token_refresh_failed")
                            return@withLock
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: DiscordAuthException) {
                        if (accessToken != token || !accountGeneration.isCurrent(generation)) return@withLock
                        Logger.w(TAG, "Token refresh failed", e)
                        _connectionStatus.value = Status.Disconnected
                        if (e.retryable) {
                            setError("discord_error_connection_failed", e.message)
                            val now = TimeSource.Monotonic.markNow()
                            val backoffMs = refreshBackoff.nextDelayMs(rateLimited = false)
                            refreshNotBefore = now + backoffMs.milliseconds
                            if (e.retryAfterMs > 0) refreshRateLimit = now + e.retryAfterMs.milliseconds
                            scheduleRefreshRetry(token, maxOf(backoffMs, e.retryAfterMs))
                        } else {
                            gatewayAuth = GatewayAuth.REJECTED
                            setError("discord_error_token_refresh_failed", e.message)
                        }
                        return@withLock
                    }
                }

                refreshBackoff.reset()
                performConnection(accessToken ?: return@withLock, generation)
            }
        }
    }

    private fun scheduleRefreshRetry(
        token: String,
        retryDelayMs: Long,
    ) {
        if (!connectionAllowed() || accessToken != token) return
        refreshRetryJob?.cancel()
        refreshRetryJob =
            scope.launch {
                delay(retryDelayMs.milliseconds)
                if (accessToken == token) reconnect()
            }
    }

    fun refreshPresence(
        activity: DiscordActivity? = null,
        songId: String? = null,
        isPlaying: Boolean = true,
        isLoading: Boolean = false,
    ): RefreshResult {
        if (shuttingDown || !Settings.shared.enableDiscordIntegration) return RefreshResult.NotReady
        if (presenceSender == null) return RefreshResult.Error
        val rejected = rejectedActivity
        if (gateway?.configurationRejected == true) {
            if (rejected == null) {
                setError("discord_error_gateway_configuration")
                return RefreshResult.Error
            }
            if (activity == null || rejected.forRejectionCheck() == activity.forRejectionCheck()) {
                setError("discord_error_activity_rejected")
                return RefreshResult.Error
            }
        }
        if (!ready) {
            if (!connectionRequested()) return RefreshResult.NotReady
            if (activity != null) setActivity(activity, songId, isPlaying, isLoading = isLoading)
            if (rejected != null) clearActivityRejection()
            // Repeated taps share one attempt, held until READY or failure, instead of tearing down the socket still identifying.
            if (refreshReconnectJob?.isActive != true) {
                refreshReconnectJob =
                    reconnect()?.let { handshake ->
                        scope.launch {
                            handshake.join()
                            withTimeoutOrNull(REFRESH_READY_TIMEOUT) { _connectionStatus.first { it != Status.Authorizing } }
                        }
                    }
            }
            return RefreshResult.Queued
        }
        if (activity == null) {
            activityRevision.update { it + 1L }
            return RefreshResult.Queued
        }
        return if (setActivity(
                activity,
                songId,
                isPlaying,
                force = true,
                isLoading = isLoading,
            )
        ) {
            RefreshResult.Queued
        } else {
            RefreshResult.NotReady
        }
    }

    private suspend fun handleGatewayEvent(event: GatewayEvent) {
        if (!connectionRequested()) return
        when (event) {
            is GatewayEvent.Ready, is GatewayEvent.Resumed -> {
                gatewayAuth = GatewayAuth.NORMAL
                if (event is GatewayEvent.Ready) {
                    lastActivity = null
                    PlaybackEventLog.info(PlaybackEventKind.SYNC, "Discord gateway ready.")
                    val clear = DiscordPresence.buildPresenceUpdate(PresenceStatus.Online, activities = emptyList())
                    val sent = gateway?.sendPresenceAndAwait(clear, source = null)
                    if (sent == true) {
                        PlaybackEventLog.info(PlaybackEventKind.SYNC, "Discord initial presence clear submitted to WebSocket.")
                    } else {
                        PlaybackEventLog.warn(PlaybackEventKind.SYNC, "Discord initial presence clear failed.")
                    }
                } else {
                    PlaybackEventLog.info(PlaybackEventKind.SYNC, "Discord gateway resumed.")
                }
                ready = true
                authorized = true
                _connectionStatus.value = Status.Connected
                clearLastError()
                needsPresenceResend = true
                activityRevision.update { it + 1L }
                presenceSender?.setReady(true)
                val token = accessToken ?: return
                val generation = accountGeneration.current()
                profileJob?.cancel()
                profileJob =
                    scope.launch {
                        val user = fetchCurrentUser(token)
                        if (accountGeneration.isCurrent(generation) && accessToken == token) _currentUser.value = user
                    }
            }

            is GatewayEvent.Disconnected -> {
                Logger.w(TAG, "Gateway disconnected (code=${event.code})")
                PlaybackEventLog.warn(PlaybackEventKind.SYNC, "Discord gateway disconnected (code=${event.code}).")
                ready = false
                presenceSender?.setReady(false)
                needsPresenceResend = pendingActivity != null
                _connectionStatus.value = Status.Disconnected
            }

            is GatewayEvent.Fatal -> {
                val rejected = if (event.code == 4002) gateway?.submittedActivityFor(event.generation) else null
                if (gateway?.configurationRejected != true || !connectionRequested()) return
                presenceSender?.reset()
                imageResolutionJob?.cancel()
                imageResolutionJob = null
                pendingPresence = null
                lastActivity = null
                rejectedActivity = rejected
                setError(if (rejected != null) "discord_error_activity_rejected" else "discord_error_gateway_configuration")
            }

            is GatewayEvent.RefreshToken -> {
                reconnect(rejectedConnection = event.generation)
            }
        }
    }

    fun disconnect() {
        ready = false
        authorized = false
        needsPresenceResend = pendingActivity != null
        _connectionStatus.value = Status.Disconnected
        presenceSender?.setReady(false)
        gateway?.close()
    }

    suspend fun destroy() =
        withContext(NonCancellable) {
            destroyMutex.withLock {
                if (!initialized || shuttingDown) return@withLock
                val shouldClear = ready
                shuttingDown = true
                gatewayRequested = false
                activityJob?.cancelAndJoin()
                activityJob = null
                lifecycleJob?.cancelAndJoin()
                lifecycleJob = null
                accountGeneration.next()
                profileJob?.cancel()
                profileJob = null
                refreshRetryJob?.cancel()
                refreshRetryJob = null
                ready = false
                authorized = false
                val activeGateway = gateway
                presenceSender?.stop()
                presenceSender = null
                presenceGeneration++
                pendingActivity = null
                requestedActivity.value = null
                imageResolutionJob?.cancel()
                imageResolutionJob = null
                try {
                    flushDiscordPresenceBeforeClose(shouldClear) { clearPresence ->
                        val finalFrame =
                            if (clearPresence) {
                                DiscordPresence.buildPresenceUpdate(PresenceStatus.Online, activities = emptyList())
                            } else {
                                null
                            }
                        activeGateway?.closeAndAwait(finalFrameJson = finalFrame)
                    }
                } finally {
                    initialized = false
                    currentSongId = null
                    currentIsPlaying = false
                    presenceActive.value = false
                    pendingPresence = null
                    lastActivity = null
                    needsPresenceResend = false
                    gateway = null
                    rejectedActivity = null
                    _connectionStatus.value = Status.Disconnected
                    scope.cancel()
                }
            }
        }

    suspend fun reloadAfterRestore(httpClient: HttpClient) {
        destroy()
        accessToken = null
        _accessTokenFlow.value = null
        _currentUser.value = null
        _lastError.value = null
        init(httpClient)
    }

    fun logout() {
        accountGeneration.next()
        requestedActivity.value = null
        presenceActive.value = false
        accessToken = null
        profileJob?.cancel()
        profileJob = null
        refreshRetryJob?.cancel()
        refreshRetryJob = null
        presenceSender?.reset()
        imageResolutionJob?.cancel()
        imageResolutionJob = null
        presenceGeneration++
        closeAccountGateway()
        _accessTokenFlow.value = null
        _currentUser.value = null
        DiscordTokenStore.clear()
        Settings.shared.discordUsername = ""
        Settings.shared.discordName = ""
        Settings.shared.discordAvatar = ""
        _connectionStatus.value = Status.Disconnected
        ready = false
        authorized = false
        pendingActivity = null
        pendingPresence = null
        lastActivity = null
    }
}

internal suspend fun flushDiscordPresenceBeforeClose(
    shouldClear: Boolean,
    timeoutMs: Long = 750L,
    shutdownGateway: suspend (clearPresence: Boolean) -> Unit,
) {
    require(timeoutMs > 0L)
    withTimeoutOrNull(timeoutMs.milliseconds) { shutdownGateway(shouldClear) }
}

internal fun shouldSendDiscordPresence(
    lastActivity: ActivityPayload?,
    pendingActivity: ActivityPayload?,
    nextActivity: ActivityPayload,
    needsResend: Boolean,
): Boolean =
    needsResend ||
        !sameDiscordPresence(pendingActivity ?: lastActivity, nextActivity)

private val DiscordActivity.streamingUrl: String? get() = songUrl.takeIf { activityType == ActivityType.Streaming.code }
private val DiscordActivity.detailsUrl: String? get() = songUrl.takeIf { !details.isNullOrBlank() }

private fun DiscordActivity.forRejectionCheck(): DiscordActivity =
    copy(startTimestamp = 0L, endTimestamp = null, songUrl = streamingUrl ?: detailsUrl)

private fun sameDiscordActivity(
    first: DiscordActivity?,
    second: DiscordActivity,
): Boolean =
    first != null &&
        first.copy(startTimestamp = 0L, endTimestamp = null) == second.copy(startTimestamp = 0L, endTimestamp = null)

private fun sameDiscordPresence(
    first: ActivityPayload?,
    second: ActivityPayload,
): Boolean =
    first != null &&
        first.copy(startMs = null, endMs = null) == second.copy(startMs = null, endMs = null) &&
        timestampsClose(first.startMs, second.startMs) && timestampsClose(first.endMs, second.endMs)

private fun timestampsClose(
    first: Long?,
    second: Long?,
): Boolean = first == second || (first != null && second != null && kotlin.math.abs(first - second) < PRESENCE_TIMESTAMP_TOLERANCE_MS)

private const val PRESENCE_TIMESTAMP_TOLERANCE_MS = 250L
private val REFRESH_READY_TIMEOUT = 15.seconds
