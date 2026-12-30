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
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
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

    @Volatile private var accessToken: String? = null

    @Volatile private var lastActivity: ActivityPayload? = null

    private val gatewayRejection = MutableStateFlow<GatewayEvent.Fatal?>(null)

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
    private val accountLock = SynchronizedObject()
    private val accountGeneration = DiscordConnectionGeneration()
    private var profileJob: Job? = null
    private var activeRefresh: Job? = null
    private var unsavedRotation: TokenRotation? = null

    private class TokenRotation(
        val previous: String,
        val result: DiscordAuthResult,
        val expiresAt: Long,
    )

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
                scope,
                httpClient,
                connectionAllowed = ::connectionAllowed,
                rejection = gatewayRejection,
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
                synchronized(accountLock) {
                    if (accountGeneration.isCurrent(restoringGeneration)) {
                        val saved = restoredAccessToken()
                        if (saved != accessToken) replaceAccount(saved)
                    }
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

    private fun connectionAllowed(): Boolean = gatewayRejection.value?.recovering != false && connectionRequested()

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
        flushDiscordPresenceBeforeClose(finalFrame != null) { clearPresence ->
            gateway?.suspendConnection(finalFrameJson = finalFrame.takeIf { clearPresence })
        }
        _connectionStatus.value = Status.Disconnected
    }

    private fun startEventCollection() {
        val activeGateway = gateway ?: return
        scope.launch(start = CoroutineStart.UNDISPATCHED) {
            activeGateway.events.collect { event -> handleGatewayEvent(activeGateway, event) }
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

    private fun closeAccountGateway() {
        gateway?.close()
        gatewayRejection.update { it?.takeUnless { error -> error.code == 4002 } }
    }

    fun storeAndConnect(
        accessToken: String,
        refreshToken: String,
        expiresInSec: Long,
    ) {
        synchronized(accountLock) {
            DiscordTokenStore.storeFull(accessToken, refreshToken, expiresInSec)
            replaceAccount(accessToken)
        }
        reconnect(freshLogin = true)
    }

    fun reconnectWithToken(token: String) {
        synchronized(accountLock) {
            if (!initialized || shuttingDown || restoredAccessToken() != token) return
            if (accessToken != token) {
                replaceAccount(token)
            } else if (ready) {
                return
            }
        }
        reconnect()
    }

    private fun replaceAccount(token: String?) {
        accountGeneration.next()
        unsavedRotation = null
        closeAccountGateway()
        profileJob?.cancel()
        _currentUser.value = null
        gatewayAuth = GatewayAuth.NORMAL
        accessToken = token
        _accessTokenFlow.value = token
        refreshRetryJob?.cancel()
        refreshRetryJob = null
        refreshReconnectJob?.cancel()
        refreshReconnectJob = null
        imageResolutionJob?.cancel()
        imageResolutionJob = null
        ready = false
        presenceSender?.reset()
        _connectionStatus.value = Status.Disconnected
        clearLastError()
    }

    private suspend fun performConnection(
        token: String,
        generation: Long,
        retry: GatewayEvent.Reconnect?,
    ) {
        fun current() =
            accountGeneration.isCurrent(generation) && accessToken == token &&
                connectionAllowed()
        val activeGateway = gateway ?: return
        val expected =
            synchronized(accountLock) {
                if (!current() || gateway !== activeGateway) return
                if (retry != null && !activeGateway.isCurrent(retry.generation)) return
                _connectionStatus.value = Status.Authorizing
                PlaybackEventLog.info(PlaybackEventKind.SYNC, "Discord gateway connecting.")
                presenceSender?.setReady(false)
                ready = false
                if (retry?.resume != null) retry.generation else activeGateway.prepareIdentify()
            }
        try {
            val connected = activeGateway.connect(expected) ?: return
            if (!current()) return
            if (retry?.resume != null) {
                activeGateway.resume(connected, retry.resume, "Bearer $token")
            } else {
                activeGateway.identify("Bearer $token", connected)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            synchronized(accountLock) {
                if (!current() || gateway !== activeGateway) return
                Logger.e(TAG, "Failed to connect", e)
                _connectionStatus.value = Status.Disconnected
                ready = false
                setError("discord_error_connection_failed", e.message)
            }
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

    private suspend fun displayedActivity(
        activity: DiscordActivity?,
        paused: Boolean,
    ): DiscordActivity =
        if (activity == null) {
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
        } else if (paused) {
            activity.copy(
                details =
                    getString(
                        Res.string.discord_paused_track,
                        activity.details?.takeIf { it.isNotBlank() } ?: activity.name.orEmpty(),
                    ),
                startTimestamp = 0L,
                endTimestamp = null,
            )
        } else {
            activity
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
                        val activity = displayedActivity(playback?.activity, paused = remaining != null)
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

        if (!samePending) imageResolutionJob?.cancel()

        val largeImageUrl = activity.largeImage.discordArtworkUrl()
        val smallImageUrl = activity.smallImage.discordArtworkUrl()
        val largeCached = largeImageUrl?.let { DiscordExternalAssets.peekCache(it) }
        val smallCached = smallImageUrl?.let { DiscordExternalAssets.peekCache(it) }
        val allCached = (largeImageUrl == null || largeCached != null) && (smallImageUrl == null || smallCached != null)

        val queued = sendPresence(pending, largeCached, smallCached, force, expiresAt)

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
                        sendPresence(latest, newLarge, newSmall, expiresAt = expiresAt)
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

    private fun activityPayload(
        activity: DiscordActivity,
        largeImage: String? = activity.largeImage.discordArtworkUrl()?.let(DiscordExternalAssets::peekCache),
        smallImage: String? = activity.smallImage.discordArtworkUrl()?.let(DiscordExternalAssets::peekCache),
    ): ActivityPayload {
        val buttons =
            buildList {
                if (!activity.button1Label.isNullOrEmpty() && !activity.button1Url.isNullOrEmpty()) {
                    add(activity.button1Label to activity.button1Url)
                }
                if (!activity.button2Label.isNullOrEmpty() && !activity.button2Url.isNullOrEmpty()) {
                    add(activity.button2Label to activity.button2Url)
                }
            }

        return DiscordPresence.buildActivity(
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
    }

    private fun sendPresence(
        pending: PendingActivity,
        largeImage: String?,
        smallImage: String?,
        force: Boolean = false,
        expiresAt: TimeMark? = null,
    ): Boolean {
        if (shuttingDown || pendingActivity == null) return false
        val sender = presenceSender ?: return false
        val payload = activityPayload(pending.activity, largeImage, smallImage)
        // Playback can change between a manual correction and READY on the replacement socket.
        val rejected = gatewayRejection.value?.activity
        if (rejected != null && DiscordPresence.samePublishedActivity(rejected, payload)) {
            setError("discord_error_activity_rejected")
            return false
        }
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
            source = payload,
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
                if (rejected != null && gatewayRejection.value == null) {
                    _lastError.update { it?.takeUnless { error -> error.type == "discord_error_activity_rejected" } }
                }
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

    // A temporary secret-store failure must not make us reuse a spent refresh token.
    private fun saveRotation() {
        val pending = unsavedRotation ?: return
        val stored = DiscordTokenStore.getRefreshToken()
        if (stored != pending.previous && stored != pending.result.refreshToken) {
            unsavedRotation = null
            return
        }
        try {
            val remaining = (pending.expiresAt - MetrolistClock.nowMs() / 1000).coerceAtLeast(1L)
            DiscordTokenStore.storeFull(pending.result.accessToken, pending.result.refreshToken, remaining)
            unsavedRotation = null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            Logger.w(TAG, "Could not persist refreshed Discord credentials.")
        }
    }

    private fun restoredAccessToken(): String? {
        saveRotation()
        return unsavedRotation?.result?.accessToken ?: DiscordTokenStore.retrieve()
    }

    private fun currentRefreshToken(): String? = unsavedRotation?.result?.refreshToken ?: DiscordTokenStore.getRefreshToken()

    private fun reconnect(
        freshLogin: Boolean = false,
        retry: GatewayEvent.Reconnect? = null,
    ): Job? {
        if (!connectionAllowed()) return null
        val generation = accountGeneration.current()
        return scope.launch {
            reconnectMutex.withLock {
                val attempt = currentCoroutineContext().job
                val refreshToken =
                    synchronized(accountLock) {
                        if (!connectionAllowed() || !accountGeneration.isCurrent(generation) || ready) return@withLock
                        if (retry != null && gateway?.isCurrent(retry.generation) != true) return@withLock
                        if (refreshRetryGeneration != generation) {
                            // Local backoff belongs to the account. Discord's Retry-After covers the route.
                            refreshRetryGeneration = generation
                            refreshNotBefore = null
                            refreshBackoff.reset()
                        }
                        refreshRetryJob?.cancel()
                        refreshRetryJob = null
                        if (gatewayAuth == GatewayAuth.REJECTED) {
                            setError("discord_error_token_refresh_failed")
                            return@withLock
                        }
                        if (freshLogin && gatewayAuth == GatewayAuth.NORMAL) return@synchronized null
                        saveRotation()
                        val expiresAt = unsavedRotation?.expiresAt ?: DiscordTokenStore.getExpiresAt()
                        val nowSec = MetrolistClock.nowMs() / 1000
                        if (gatewayAuth != GatewayAuth.NEEDS_REFRESH && (expiresAt <= 0 || expiresAt - nowSec >= 3600)) {
                            return@synchronized null
                        }
                        val remaining = listOfNotNull(refreshNotBefore, refreshRateLimit).maxOfOrNull { -it.elapsedNow() }
                        if (remaining != null && remaining.isPositive()) {
                            scheduleRefreshRetry(accessToken ?: return@withLock, remaining.inWholeMilliseconds.coerceAtLeast(1L))
                            return@withLock
                        }
                        val saved = currentRefreshToken()
                        if (saved == null && gatewayAuth == GatewayAuth.NEEDS_REFRESH) {
                            setError("discord_error_token_refresh_failed")
                            return@withLock
                        }
                        if (saved != null) activeRefresh = attempt
                        saved
                    }
                if (refreshToken != null) {
                    // Discord may rotate the token even if the app closes before we receive the response.
                    try {
                        if (!withContext(NonCancellable) { refreshCredentials(refreshToken, generation) }) return@withLock
                    } finally {
                        synchronized(accountLock) { activeRefresh = null }
                    }
                }
                currentCoroutineContext().ensureActive()
                refreshBackoff.reset()
                // A new access token requires a fresh session even when the previous socket could resume.
                performConnection(accessToken ?: return@withLock, generation, retry.takeIf { refreshToken == null })
            }
        }
    }

    private suspend fun refreshCredentials(
        refreshToken: String,
        generation: Long,
    ): Boolean {
        try {
            val res = DiscordAuth(httpClient ?: return false).refresh(refreshToken)
            synchronized(accountLock) {
                if (!accountGeneration.isCurrent(generation) || currentRefreshToken() != refreshToken) return false
                val rotation =
                    TokenRotation(
                        previous = unsavedRotation?.previous ?: refreshToken,
                        result = res,
                        expiresAt = MetrolistClock.nowMs() / 1000 + res.expiresInSec,
                    )
                unsavedRotation = rotation
                saveRotation()
                if (unsavedRotation != null) {
                    scope.launch {
                        delay(1.seconds)
                        synchronized(accountLock) {
                            if (unsavedRotation === rotation) saveRotation()
                        }
                    }
                }
                // Invalidate queued 4004 events before they can reject the successor credential.
                gateway?.close()
                ready = false
                presenceSender?.setReady(false)
                accessToken = res.accessToken
                _accessTokenFlow.value = res.accessToken
                gatewayAuth = GatewayAuth.REFRESHED
                return true
            }
        } catch (e: DiscordAuthException) {
            synchronized(accountLock) {
                if (e.retryAfterMs > 0) refreshRateLimit = TimeSource.Monotonic.markNow() + e.retryAfterMs.milliseconds
                if (!accountGeneration.isCurrent(generation) || currentRefreshToken() != refreshToken) return false
                Logger.w(TAG, "Token refresh failed", e)
                _connectionStatus.value = Status.Disconnected
                if (e.retryable) {
                    setError("discord_error_connection_failed", e.message)
                    val backoffMs = refreshBackoff.nextDelayMs(rateLimited = false)
                    refreshNotBefore = TimeSource.Monotonic.markNow() + backoffMs.milliseconds
                    scheduleRefreshRetry(accessToken ?: return false, maxOf(backoffMs, e.retryAfterMs))
                } else {
                    gatewayAuth = GatewayAuth.REJECTED
                    setError("discord_error_token_refresh_failed", e.message)
                }
                return false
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

    suspend fun refreshPresence(
        activity: DiscordActivity? = null,
        songId: String? = null,
        isPlaying: Boolean = true,
        isLoading: Boolean = false,
    ): RefreshResult {
        if (shuttingDown || !Settings.shared.enableDiscordIntegration) return RefreshResult.NotReady
        if (presenceSender == null) return RefreshResult.Error
        val rejection = gatewayRejection.value
        if (rejection != null) {
            val rejected = rejection.activity
            if (rejected == null) {
                setError("discord_error_gateway_configuration")
                return RefreshResult.Error
            }
            val replacement = displayedActivity(activity, paused = !isPlaying && !isLoading)
            if (DiscordPresence.samePublishedActivity(rejected, activityPayload(replacement))) {
                setError("discord_error_activity_rejected")
                return RefreshResult.Error
            }
        }
        val blocked = rejection?.takeUnless { it.recovering }
        if (!ready || blocked != null) {
            if (!connectionRequested()) return RefreshResult.NotReady
            if (activity != null) {
                setActivity(activity, songId, isPlaying, isLoading = isLoading)
            } else if (rejection != null) {
                clear()
            }
            if (blocked != null) {
                val recovery = GatewayEvent.Fatal(blocked.generation, blocked.code, blocked.activity, recovering = true)
                if (!gatewayRejection.compareAndSet(blocked, recovery)) return RefreshResult.NotReady
                presenceSender?.reset()
                ready = false
            }
            // Repeated taps share one attempt, held until READY or failure, instead of tearing down the socket still identifying.
            if (blocked != null || refreshReconnectJob?.isActive != true) {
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

    private suspend fun handleGatewayEvent(
        activeGateway: DiscordGateway,
        event: GatewayEvent,
    ) {
        fun current() = gateway === activeGateway && activeGateway.isCurrent(event.generation) && !shuttingDown
        if (!current()) return
        if (event is GatewayEvent.Ready && connectionAllowed()) {
            val clear = DiscordPresence.buildPresenceUpdate(PresenceStatus.Online, activities = emptyList())
            val sent =
                withTimeoutOrNull(5.seconds) {
                    activeGateway.sendPresenceAndAwait(clear, source = null, expectedGeneration = event.generation)
                } == true
            if (!sent) PlaybackEventLog.warn(PlaybackEventKind.SYNC, "Discord initial presence clear failed.")
        }
        synchronized(accountLock) {
            if (!current()) return
            when (event) {
                is GatewayEvent.Ready, is GatewayEvent.Resumed -> {
                    if (!connectionAllowed()) return
                    gatewayAuth = GatewayAuth.NORMAL
                    if (event is GatewayEvent.Ready) lastActivity = null
                    PlaybackEventLog.info(PlaybackEventKind.SYNC, "Discord gateway connected.")
                    ready = true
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
                            synchronized(accountLock) {
                                if (current() && accountGeneration.isCurrent(generation) && accessToken == token) _currentUser.value = user
                            }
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
                    if (gatewayRejection.value !== event) return
                    presenceSender?.reset()
                    imageResolutionJob?.cancel()
                    imageResolutionJob = null
                    pendingPresence = null
                    lastActivity = null
                    setError(if (event.activity != null) "discord_error_activity_rejected" else "discord_error_gateway_configuration")
                }

                is GatewayEvent.Reconnect -> {
                    reconnect(retry = event)
                }

                is GatewayEvent.RefreshToken -> {
                    // One refresh may recover an expired token. A second rejection needs a new login.
                    gatewayAuth =
                        when (gatewayAuth) {
                            GatewayAuth.REFRESHED, GatewayAuth.REJECTED -> GatewayAuth.REJECTED
                            else -> GatewayAuth.NEEDS_REFRESH
                        }
                    reconnect()
                }
            }
        }
    }

    fun disconnect() {
        ready = false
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
                val refresh =
                    synchronized(accountLock) {
                        shuttingDown = true
                        gatewayRequested = false
                        activeRefresh
                    }
                activityJob?.cancelAndJoin()
                activityJob = null
                lifecycleJob?.cancelAndJoin()
                lifecycleJob = null
                if (refresh != null) withTimeoutOrNull(2.seconds) { refresh.join() }
                synchronized(accountLock) { saveRotation() }
                profileJob?.cancel()
                profileJob = null
                refreshRetryJob?.cancel()
                refreshRetryJob = null
                ready = false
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
                    _connectionStatus.value = Status.Disconnected
                    scope.cancel()
                }
            }
        }

    fun reloadAfterRestore(httpClient: HttpClient) {
        init(httpClient)
        synchronized(accountLock) {
            val saved = restoredAccessToken()
            if (saved == accessToken) return
            replaceAccount(saved)
        }
        reconnect()
    }

    fun logout() =
        synchronized(accountLock) {
            accountGeneration.next()
            unsavedRotation = null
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
