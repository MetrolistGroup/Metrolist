package com.metrolist.shared.auth

import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.models.AccountInfo
import com.metrolist.innertubex.models.response.AccountsListResponse
import com.metrolist.innertubex.utils.parseCookieString
import com.metrolist.innertubex.utils.sanitizeCookieString
import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.constants.DelegatedSessionDataSyncIdKey
import com.metrolist.shared.constants.DelegatedSessionIdKey
import com.metrolist.shared.playlist.LibraryDeletionTracker
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalInnerTube
import com.metrolist.shared.state.GlobalYouTube
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.ui.sanitizeAuthUser
import com.metrolist.shared.ui.sanitizeDataSyncId
import com.metrolist.shared.utils.clearWebCookies
import com.metrolist.shared.youtube.logging.YtLogger
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import kotlinx.atomicfu.locks.ReentrantLock
import kotlinx.atomicfu.locks.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeMark
import kotlin.time.TimeSource

private val supportedAuthCookieNames =
    listOf(
        "SAPISID",
        "__Secure-3PAPISID",
        "__Secure-1PAPISID",
    )

internal fun supportedYouTubeAuthCredential(cookie: String): String? {
    val parsed = parseCookieString(cookie)
    return supportedAuthCookieNames.firstNotNullOfOrNull { name -> parsed[name]?.takeIf(String::isNotEmpty) }
}

fun hasSupportedYouTubeAuthCookie(cookie: String): Boolean = supportedYouTubeAuthCredential(cookie) != null

// Detached so the optional account-list lookup cannot delay or fail a login whose credentials are already saved.
private val delegatedSessionScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
private val delegatedSessionMutex = Mutex()

// Readers take this with the resolver's write so one account's page id is never paired with another account's dataSyncId.
internal val delegatedSessionLock = ReentrantLock()
private var lastDelegatedSessionAttempt: Pair<String, TimeMark>? = null
private var delegatedSessionRerunRequested = false

internal fun resetDelegatedSessionLookup() {
    delegatedSessionLock.withLock {
        lastDelegatedSessionAttempt = null
        delegatedSessionRerunRequested = false
    }
}

private val delegatedSessionRetryInterval = 5.minutes

internal fun storedDelegatedSessionId(dataSyncId: String?): String? =
    delegatedSessionLock.withLock {
        Settings.shared.delegatedSessionId.takeIf {
            it.isNotBlank() && !dataSyncId.isNullOrBlank() && Settings.shared.delegatedSessionDataSyncId == dataSyncId
        }
    }

internal fun InnerTube.replaceSessionWithStoredDelegation(
    cookie: String?,
    visitorData: String?,
    dataSyncId: String?,
    authUser: String,
    useLoginForBrowse: Boolean,
) {
    delegatedSessionLock.withLock {
        // Keep the stored page read and publication atomic with discovery's installation.
        replaceSession(cookie, visitorData, dataSyncId, authUser, useLoginForBrowse, storedDelegatedSessionId(dataSyncId))
    }
}

private fun needsPersonalIdentityRecovery(
    cookie: String,
    dataSyncId: String,
    authUser: String,
): Boolean {
    if (dataSyncId.isBlank() ||
        Settings.shared.delegatedSessionDataSyncId != dataSyncId ||
        Settings.shared.delegatedSessionId.isNotEmpty()
    ) {
        return false
    }
    if (SongLikeState.hasPendingCookieOrderMigration()) return true
    val live = GlobalInnerTube.instance.sessionSnapshot()
    return live.cookie == cookie && live.authUser == authUser && live.dataSyncId != dataSyncId
}

/**
 * Retries the brand page lookup when the signed-in account has none stored, which happens after an offline start,
 * a service-only start or a failed lookup. Reconnecting can retry immediately because the last request
 * may have lost its connection. Other requests wait [delegatedSessionRetryInterval] for the same account.
 */
internal fun requestDelegatedSessionResolution(onReconnect: Boolean = false) {
    if (!PlaybackNetworkStateStore.current.connected) return
    val cookie = Settings.shared.innerTubeCookie
    if (!hasSupportedYouTubeAuthCookie(cookie)) return
    val dataSyncId = Settings.shared.dataSyncId
    val authUser = Settings.shared.innerTubeAuthUser
    val needsRecovery = needsPersonalIdentityRecovery(cookie, dataSyncId, authUser)
    if (dataSyncId.isNotBlank() && Settings.shared.delegatedSessionDataSyncId == dataSyncId && !needsRecovery) return
    val attemptKey = if (needsRecovery) "recovery:$dataSyncId" else dataSyncId.ifBlank { cookie }
    delegatedSessionLock.withLock {
        val last = lastDelegatedSessionAttempt
        if (!onReconnect && last != null && last.first == attemptKey && last.second.elapsedNow() < delegatedSessionRetryInterval) return
        lastDelegatedSessionAttempt = attemptKey to TimeSource.Monotonic.markNow()
    }
    launchDelegatedSessionResolution(waitIfRunning = false)
}

private fun launchDelegatedSessionResolution(waitIfRunning: Boolean) {
    delegatedSessionScope.launch {
        if (waitIfRunning) {
            delegatedSessionMutex.lock()
        } else {
            // The running lookup read the session before this request, so it runs once more instead of dropping it.
            val acquired =
                delegatedSessionLock.withLock {
                    delegatedSessionMutex.tryLock().also { if (!it) delegatedSessionRerunRequested = true }
                }
            if (!acquired) return@launch
        }
        var installed = false
        var holdsMutex = true
        try {
            while (holdsMutex) {
                delegatedSessionLock.withLock { delegatedSessionRerunRequested = false }
                // A rerun usually finds nothing left to install, which must not hide the first run's result.
                installed = resolveDelegatedSessionSafely() || installed
                // Checking the flag and releasing under one lock keeps a request from arriving in between.
                delegatedSessionLock.withLock {
                    if (!delegatedSessionRerunRequested) {
                        delegatedSessionMutex.unlock()
                        holdsMutex = false
                    }
                }
            }
        } finally {
            if (holdsMutex) delegatedSessionMutex.unlock()
        }
        val resolved = !isDelegatedSessionLookupPending()
        // Confirming a personal account can finish discovery without replacing the live session.
        if (installed || (resolved && "likes" in YouTubeSyncState.failures.value)) {
            SongLikeState.refreshLikesFromRemoteAsync()
        } else if (resolved) {
            SongLikeState.syncPendingVotesAsync()
        }
        if (resolved) {
            // Cookie-only validation can read the personal profile before discovery selects a brand account.
            AuthManager().fetchAndSaveAccountInfo()
        }
    }
}

// The lookup is optional, so a failed request or secure-settings write must not fail login, startup or an account refresh.
internal suspend fun resolveDelegatedSessionSafely(
    fetchAccounts: suspend () -> List<AccountsListResponse.Account> = ::fetchDelegatedSessionAccounts,
): Boolean =
    try {
        AuthManager().resolveDelegatedSession(fetchAccounts)
    } catch (e: CancellationException) {
        throw e
    } catch (error: Exception) {
        YtLogger.e("YouTubeAuth", "Delegated session lookup failed type=${error::class.simpleName}")
        false
    }

/**
 * True until the signed-in account's personal or brand-page decision has been saved, so plays
 * are not reported to the personal account while a brand page may still be found.
 */
internal fun isDelegatedSessionLookupPending(): Boolean {
    if (!hasSupportedYouTubeAuthCookie(Settings.shared.innerTubeCookie)) return false
    return delegatedSessionLock.withLock {
        val dataSyncId = Settings.shared.dataSyncId
        dataSyncId.isBlank() || Settings.shared.delegatedSessionDataSyncId != dataSyncId
    }
}

private suspend fun fetchDelegatedSessionAccounts() = GlobalYouTubeRepository.instance.getAccountsList()

class AuthManager {
    val cookieMap: Map<String, String>
        get() = parseCookieString(Settings.shared.innerTubeCookie)

    val isLoggedIn: Boolean
        get() {
            return hasSupportedYouTubeAuthCookie(Settings.shared.innerTubeCookie)
        }

    val accountName: String get() = Settings.shared.accountName
    val accountEmail: String get() = Settings.shared.accountEmail
    val accountChannelHandle: String get() = Settings.shared.accountChannelHandle
    val accountThumbnail: String get() = Settings.shared.accountThumbnail
    val innerTubeCookie: String get() = Settings.shared.innerTubeCookie
    val visitorData: String get() = Settings.shared.visitorData
    val dataSyncId: String get() = Settings.shared.dataSyncId
    val authUser: String get() = Settings.shared.innerTubeAuthUser

    fun saveCredentials(
        cookie: String,
        visitorData: String,
        dataSyncId: String,
        accountInfo: AccountInfo,
        authUser: String = Settings.shared.innerTubeAuthUser,
    ) = saveCredentialsInternal(cookie, visitorData, dataSyncId, accountInfo, authUser, resolvedDelegatedSessionId = null)

    private fun saveCredentialsInternal(
        cookie: String,
        visitorData: String,
        dataSyncId: String,
        accountInfo: AccountInfo,
        authUser: String,
        resolvedDelegatedSessionId: String?,
    ) {
        YouTubeSessionState.dismissExpiredSessionNotice()
        YouTubeSyncState.clear()
        LibraryDeletionTracker.clear()
        val sanitizedCookie = sanitizeCookieString(cookie)
        val sanitizedAuthUser = sanitizeAuthUser(authUser)
        val hasResolvedDelegation = resolvedDelegatedSessionId != null && sanitizeDataSyncId(dataSyncId).isNotBlank()
        delegatedSessionLock.withLock {
            val previousDataSyncId = sanitizeDataSyncId(Settings.shared.dataSyncId)
            val migrateCookieLikes =
                (previousDataSyncId.isBlank() || Settings.shared.delegatedSessionDataSyncId != previousDataSyncId) &&
                    Settings.shared.innerTubeCookie == sanitizedCookie &&
                    Settings.shared.innerTubeAuthUser == sanitizedAuthUser &&
                    sanitizeDataSyncId(dataSyncId).isNotBlank() &&
                    resolvedDelegatedSessionId == ""
            val commitBatch = {
                if (hasResolvedDelegation) {
                    // Keychain writes can fail separately, so invalidate the old association before replacing its page.
                    Settings.shared.delegatedSessionDataSyncId = ""
                }
                Settings.shared.applyStringBatch(
                    buildMap {
                        put("innerTubeCookie", sanitizedCookie)
                        put("visitorData", visitorData)
                        put("dataSyncId", dataSyncId)
                        put("innerTubeAuthUser", sanitizedAuthUser)
                        put("accountName", accountInfo.name)
                        put("accountEmail", accountInfo.email.orEmpty())
                        put("accountChannelHandle", accountInfo.channelHandle.orEmpty())
                        put("accountThumbnail", accountInfo.thumbnailUrl.orEmpty())
                        if (hasResolvedDelegation) {
                            put(DelegatedSessionIdKey, resolvedDelegatedSessionId)
                            put(DelegatedSessionDataSyncIdKey, dataSyncId)
                        }
                    },
                )
            }
            if (migrateCookieLikes) {
                SongLikeState.migrateCookieOrderAccount(sanitizedCookie, sanitizedAuthUser, dataSyncId, commitBatch)
            } else {
                commitBatch()
            }
            syncToInnerTube(sanitizedCookie, visitorData, dataSyncId, sanitizedAuthUser, useLoginForBrowse = true)
        }
        YtLogger.w("YouTubeAuth", "Credentials saved authUser=$sanitizedAuthUser ${sanitizedCookie.sessionCookieSummary()}")
        SongLikeState.activateCurrentAccount()
    }

    suspend fun fetchAccounts(
        cookie: String,
        visitorData: String,
        dataSyncId: String,
        authUser: String,
    ): List<AccountsListResponse.Account> {
        val accounts =
            withCandidate(cookie, visitorData, dataSyncId, authUser) {
                it.getAccountsList(publishExpiredSessionNotice = false)
            }
        val selectable = accounts.count { it.selectionDataSyncId(dataSyncId) != null || !it.signinUrl.isNullOrBlank() }
        YtLogger.w("YouTubeAuth", "Account discovery parsed=${accounts.size} selectable=$selectable")
        return accounts
    }

    suspend fun validateAndSaveCredentials(
        cookie: String,
        visitorData: String,
        dataSyncId: String,
        authUser: String,
        discoveredAccounts: List<AccountsListResponse.Account> = emptyList(),
    ): Boolean =
        validateAndSaveCredentials(
            cookie = cookie,
            visitorData = visitorData,
            dataSyncId = dataSyncId,
            authUser = authUser,
            discoveredAccounts = discoveredAccounts,
            fetchAccountInfo = { it.getAccountInfo(publishExpiredSessionNotice = false) },
            fetchAccounts = { it.getAccountsList(publishExpiredSessionNotice = false) },
        ).also { saved -> if (saved) launchDelegatedSessionResolution(waitIfRunning = true) }

    internal suspend fun validateAndSaveCredentials(
        cookie: String,
        visitorData: String,
        dataSyncId: String,
        authUser: String,
        fetchAccountInfo: suspend (YouTubeRepository) -> AccountInfo?,
        fetchAccounts: suspend (YouTubeRepository) -> List<AccountsListResponse.Account> = { emptyList() },
        accountLookupTimeoutMs: Long = 2_500L,
        discoveredAccounts: List<AccountsListResponse.Account> = emptyList(),
    ): Boolean {
        currentCoroutineContext().ensureActive()
        val selectedPageId = delegatedSessionIdFor(dataSyncId, discoveredAccounts)
        return withCandidate(cookie, visitorData, dataSyncId, authUser, selectedPageId) { repository ->
            val accountInfo = fetchAccountInfo(repository) ?: return false
            val (resolvedDataSyncId, resolvedDelegatedSessionId) =
                if (sanitizeDataSyncId(dataSyncId).isBlank()) {
                    val accounts =
                        try {
                            withTimeoutOrNull(accountLookupTimeoutMs) { fetchAccounts(repository) }.orEmpty()
                        } catch (e: CancellationException) {
                            throw e
                        } catch (error: Exception) {
                            YtLogger.e("YouTubeAuth", "Account identity lookup failed type=${error::class.simpleName}")
                            emptyList()
                        }
                    val resolved = activeAccountDataSyncId(dataSyncId, accounts)
                    resolved to resolved.takeIf { sanitizeDataSyncId(it).isNotBlank() }?.let { delegatedSessionIdFor(it, accounts) }
                } else {
                    dataSyncId to selectedPageId
                }
            currentCoroutineContext().ensureActive()
            withContext(Dispatchers.IO) {
                saveCredentialsInternal(cookie, visitorData, resolvedDataSyncId, accountInfo, authUser, resolvedDelegatedSessionId)
            }
            GlobalYouTubeRepository.instance.lastAccountInfo = accountInfo
            true
        }
    }

    suspend fun clearAllCredentials(): Result<Unit> = clearAllCredentials(::clearWebCookies)

    internal suspend fun clearAllCredentials(clearCookies: suspend () -> Unit): Result<Unit> {
        val persistenceResult =
            runCatching {
                invalidateYouTubeSession(GlobalInnerTube.instance)
                GlobalYouTubeRepository.instance.lastAccountInfo = null
            }
        val cookieClearResult =
            try {
                clearCookies()
                Result.success(Unit)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                Result.failure(error)
            }
        return if (persistenceResult.isFailure) persistenceResult else cookieClearResult
    }

    suspend fun fetchAndSaveAccountInfo() = fetchAndSaveAccountInfo { GlobalYouTubeRepository.instance.getAccountInfo() }

    internal suspend fun fetchAndSaveAccountInfo(fetch: suspend () -> AccountInfo?): Boolean {
        val expectedCookie = Settings.shared.innerTubeCookie
        val expectedDataSyncId = Settings.shared.dataSyncId
        val expectedAuthUser = Settings.shared.innerTubeAuthUser

        fun failed() {
            if (hasSupportedYouTubeAuthCookie(expectedCookie) &&
                expectedCookie == Settings.shared.innerTubeCookie &&
                expectedDataSyncId == Settings.shared.dataSyncId && expectedAuthUser == Settings.shared.innerTubeAuthUser
            ) {
                YouTubeSyncState.failed("account") { fetchAndSaveAccountInfo(fetch) }
            }
        }
        return try {
            val info = fetch()
            if (info == null ||
                expectedCookie != Settings.shared.innerTubeCookie ||
                expectedDataSyncId != Settings.shared.dataSyncId ||
                expectedAuthUser != Settings.shared.innerTubeAuthUser
            ) {
                if (info == null) failed()
                false
            } else {
                Settings.shared.accountName = info.name
                Settings.shared.accountEmail = info.email ?: ""
                Settings.shared.accountChannelHandle = info.channelHandle ?: ""
                Settings.shared.accountThumbnail = info.thumbnailUrl ?: ""
                YouTubeSyncState.succeeded("account")
                true
            }
        } catch (e: CancellationException) {
            throw e
        } catch (error: Exception) {
            YtLogger.e("YouTubeAuth", "Account refresh failed type=${error::class.simpleName}")
            failed()
            false
        }
    }

    /** Returns true when an account identity or brand page was installed on the live session. */
    suspend fun resolveDelegatedSession(): Boolean =
        delegatedSessionMutex.withLock {
            resolveDelegatedSessionSafely()
        }

    // The stored dataSyncId alone cannot tell a brand page from a personal account, so the account list decides once per identity.
    internal suspend fun resolveDelegatedSession(fetchAccounts: suspend () -> List<AccountsListResponse.Account>): Boolean {
        val cookie = Settings.shared.innerTubeCookie
        val dataSyncId = Settings.shared.dataSyncId
        val authUser = Settings.shared.innerTubeAuthUser
        if (!hasSupportedYouTubeAuthCookie(cookie) ||
            (dataSyncId.isNotBlank() && Settings.shared.delegatedSessionDataSyncId == dataSyncId)
        ) {
            if (!hasSupportedYouTubeAuthCookie(cookie) ||
                dataSyncId.isBlank() ||
                Settings.shared.delegatedSessionDataSyncId != dataSyncId ||
                Settings.shared.delegatedSessionId.isNotEmpty()
            ) {
                return false
            }
            SongLikeState.completePendingCookieOrderMigration()
            return delegatedSessionLock.withLock {
                if (Settings.shared.credentialsPending ||
                    Settings.shared.innerTubeCookie != cookie ||
                    Settings.shared.dataSyncId != dataSyncId ||
                    Settings.shared.innerTubeAuthUser != authUser ||
                    Settings.shared.delegatedSessionDataSyncId != dataSyncId ||
                    Settings.shared.delegatedSessionId.isNotEmpty()
                ) {
                    return@withLock false
                }
                val current = GlobalInnerTube.instance.sessionSnapshot()
                if (current.cookie == cookie &&
                    current.dataSyncId == dataSyncId &&
                    current.authUser == authUser &&
                    current.delegatedSessionId == null
                ) {
                    return@withLock false
                }
                val visitorData =
                    current.visitorData?.takeIf {
                        current.cookie == cookie && current.authUser == authUser
                    } ?: Settings.shared.visitorData
                syncToInnerTube(cookie, visitorData, dataSyncId, authUser, useLoginForBrowse = true)
                true
            }
        }
        val accounts = fetchAccounts()
        val resolvedDataSyncId =
            if (sanitizeDataSyncId(dataSyncId).isBlank()) {
                activeAccountDataSyncId(dataSyncId, accounts)
            } else {
                dataSyncId
            }
        if (resolvedDataSyncId.isBlank()) return false
        val delegatedSessionId = delegatedSessionIdFor(resolvedDataSyncId, accounts) ?: return false
        currentCoroutineContext().ensureActive()

        fun credentialsUnchanged(expectedDataSyncId: String) =
            !Settings.shared.credentialsPending &&
                cookie == Settings.shared.innerTubeCookie &&
                expectedDataSyncId == Settings.shared.dataSyncId &&
                authUser == Settings.shared.innerTubeAuthUser
        val dataSyncIdUpdated = resolvedDataSyncId != dataSyncId
        var liveNeedsPublish = false
        delegatedSessionLock.withLock {
            if (!credentialsUnchanged(dataSyncId)) return false
            val commitBatch = {
                // Keychain writes can fail separately, so invalidate the old association before replacing its page.
                Settings.shared.delegatedSessionDataSyncId = ""
                Settings.shared.applyStringBatch(
                    buildMap {
                        if (dataSyncIdUpdated) put("dataSyncId", resolvedDataSyncId)
                        put(DelegatedSessionIdKey, delegatedSessionId)
                        put(DelegatedSessionDataSyncIdKey, resolvedDataSyncId)
                    },
                )
            }
            if (delegatedSessionId.isEmpty()) {
                SongLikeState.migrateCookieOrderAccount(cookie, authUser, resolvedDataSyncId, commitBatch)
            } else {
                commitBatch()
            }
            // Installed under the same lock so isDelegatedSessionLookupPending never clears before the brand session is live.
            val current = GlobalInnerTube.instance.sessionSnapshot()
            liveNeedsPublish =
                current.cookie == cookie &&
                current.authUser == authUser &&
                current.dataSyncId != resolvedDataSyncId
            if (delegatedSessionId.isNotEmpty() || dataSyncIdUpdated || liveNeedsPublish) {
                // Visitor bootstrap can publish while the account-list request is pending.
                val visitorData =
                    current.visitorData?.takeIf {
                        current.cookie == cookie && current.authUser == authUser
                    } ?: Settings.shared.visitorData
                syncToInnerTube(cookie, visitorData, resolvedDataSyncId, authUser, useLoginForBrowse = true)
            }
        }
        YtLogger.w("YouTubeAuth", "Delegated session resolved brand=${delegatedSessionId.isNotEmpty()}")
        if (delegatedSessionId.isEmpty() && !dataSyncIdUpdated && !liveNeedsPublish) return false
        // Logout or an account switch can run between the check above and this sync; undo the stale values if it did.
        if (credentialsUnchanged(resolvedDataSyncId)) return true
        delegatedSessionLock.withLock {
            if (Settings.shared.delegatedSessionDataSyncId == resolvedDataSyncId && Settings.shared.dataSyncId != resolvedDataSyncId) {
                Settings.shared.applyStringBatch(mapOf(DelegatedSessionIdKey to "", DelegatedSessionDataSyncIdKey to ""))
            }
        }
        restorePersistedSession()
        return false
    }

    fun restorePersistedSession() {
        syncToInnerTube(
            cookie = Settings.shared.innerTubeCookie,
            visitorData = Settings.shared.visitorData,
            dataSyncId = Settings.shared.dataSyncId,
            authUser = Settings.shared.innerTubeAuthUser,
            useLoginForBrowse = Settings.shared.innerTubeCookie.isNotBlank(),
        )
    }

    suspend fun restoreSession() = restoreSession { GlobalInnerTube.instance.fetchFreshVisitorData() }

    internal suspend fun restoreSession(fetchVisitorData: suspend () -> String?) {
        if (Settings.shared.credentialsPending) return
        restorePersistedSession()
        withContext(Dispatchers.Default) {
            val cookie = Settings.shared.innerTubeCookie
            var vData = Settings.shared.visitorData
            val dSyncId = Settings.shared.dataSyncId
            val authUser = Settings.shared.innerTubeAuthUser
            val previousVisitorData = vData

            if (vData.isBlank()) {
                try {
                    val freshVisitorData = fetchVisitorData()
                    if (!freshVisitorData.isNullOrBlank()) {
                        vData = freshVisitorData
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (error: Exception) {
                    YtLogger.w("YouTubeAuth", "Visitor refresh failed type=${error::class.simpleName}")
                }
            }

            currentCoroutineContext().ensureActive()
            if (Settings.shared.credentialsPending ||
                cookie != Settings.shared.innerTubeCookie ||
                dSyncId != Settings.shared.dataSyncId ||
                authUser != Settings.shared.innerTubeAuthUser ||
                previousVisitorData != Settings.shared.visitorData
            ) {
                return@withContext
            }
            Settings.shared.visitorData = vData
            syncToInnerTube(
                cookie = cookie,
                visitorData = vData,
                dataSyncId = dSyncId,
                authUser = authUser,
                useLoginForBrowse = cookie.isNotBlank(),
            )

            if (cookie.isNotBlank()) {
                fetchAndSaveAccountInfo()
                if (Settings.shared.dataSyncId.isBlank()) {
                    requestDelegatedSessionResolution()
                } else {
                    resolveDelegatedSession()
                }
                SongLikeState.refreshLikesFromRemoteAsync()
            }
        }
    }

    // account_menu rejects raw system locale extensions with HTTP 400; use the resolved content locale.
    private inline fun <T> withCandidate(
        cookie: String,
        visitorData: String,
        dataSyncId: String,
        authUser: String,
        delegatedSessionId: String? = null,
        block: (YouTubeRepository) -> T,
    ): T {
        val candidate = GlobalInnerTube.instance.createIsolatedSession(includeAccount = false)
        try {
            candidate.replaceSession(
                cookie = sanitizeCookieString(cookie),
                visitorData = visitorData,
                dataSyncId = dataSyncId,
                authUser = sanitizeAuthUser(authUser),
                useLoginForBrowse = true,
                delegatedSessionId = delegatedSessionId,
            )
            return block(YouTubeRepository(candidate))
        } finally {
            candidate.close()
        }
    }

    private fun syncToInnerTube(
        cookie: String,
        visitorData: String,
        dataSyncId: String,
        authUser: String,
        useLoginForBrowse: Boolean,
    ) {
        GlobalYouTube.updateSession(
            cookie = cookie,
            visitorData = visitorData.takeIf { it.isNotEmpty() },
            dataSyncId = dataSyncId.takeIf { it.isNotEmpty() },
            authUser = authUser,
            useLoginForBrowse = useLoginForBrowse,
        )
    }
}
