package com.metrolist.shared.scrobble

import com.metrolist.shared.api.lastfm.LastFM
import com.metrolist.shared.api.listenbrainz.ListenBrainz
import com.metrolist.shared.api.teal.TealSession
import com.metrolist.shared.settings.Settings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class ScrobbleAccount(
    val provider: ScrobbleProvider,
    val account: String,
    val credential: String,
)

object ScrobbleSessions {
    private val mutex = Mutex()

    private val _lastFmAccount = MutableStateFlow<ScrobbleAccount?>(loadLastFmAccount())
    val lastFmAccount: StateFlow<ScrobbleAccount?> = _lastFmAccount.asStateFlow()

    private val _listenBrainzAccount = MutableStateFlow<ScrobbleAccount?>(loadListenBrainzAccount())
    val listenBrainzAccount: StateFlow<ScrobbleAccount?> = _listenBrainzAccount.asStateFlow()

    private val _sonosphereAccount = MutableStateFlow<ScrobbleAccount?>(loadSonosphereAccount())
    val sonosphereAccount: StateFlow<ScrobbleAccount?> = _sonosphereAccount.asStateFlow()

    private val _tealAccount = MutableStateFlow<ScrobbleAccount?>(loadTealAccount())
    val tealAccount: StateFlow<ScrobbleAccount?> = _tealAccount.asStateFlow()

    private val _showLastFmExpiredNotice = MutableStateFlow<Boolean>(Settings.shared.lastFmSessionExpired)
    val showLastFmExpiredNotice: StateFlow<Boolean> = _showLastFmExpiredNotice.asStateFlow()

    /** Shows (true) or clears (false) a system notification for an expired Last.fm session; platforms set it at startup. */
    var onLastFmSessionExpiredChanged: ((Boolean) -> Unit)? = null

    fun current(provider: ScrobbleProvider): ScrobbleAccount? =
        when (provider) {
            ScrobbleProvider.LAST_FM -> _lastFmAccount.value
            ScrobbleProvider.LISTEN_BRAINZ -> _listenBrainzAccount.value
            ScrobbleProvider.SONOSPHERE -> _sonosphereAccount.value
            ScrobbleProvider.TEAL -> _tealAccount.value
        }

    /** The teal.fm repository for [account]; null when its DID or PDS was not stored. */
    fun tealSession(account: ScrobbleAccount): TealSession? =
        TealSession(Settings.shared.tealDid, account.account, Settings.shared.tealPdsUrl)
            .takeIf { account.provider == ScrobbleProvider.TEAL && it.did.isNotBlank() && it.pdsUrl.isNotBlank() }

    fun restorePersistedAccounts() {
        _lastFmAccount.value = loadLastFmAccount()
        LastFM.sessionKey = _lastFmAccount.value?.credential
        _listenBrainzAccount.value = loadListenBrainzAccount()
        _sonosphereAccount.value = loadSonosphereAccount()
        _tealAccount.value = loadTealAccount()
        _showLastFmExpiredNotice.value = Settings.shared.lastFmSessionExpired
    }

    internal fun markLastFmSessionExpired(account: ScrobbleAccount) {
        if (current(ScrobbleProvider.LAST_FM) != account || Settings.shared.lastFmSessionExpired) return
        Settings.shared.lastFmSessionExpired = true
        _showLastFmExpiredNotice.value = true
        onLastFmSessionExpiredChanged?.invoke(true)
    }

    fun dismissLastFmExpiredNotice() {
        _showLastFmExpiredNotice.value = false
    }

    suspend fun enqueueIfCurrent(
        account: ScrobbleAccount,
        scrobble: PendingScrobble,
    ) = mutex.withLock {
        if (current(account.provider) == account) PendingScrobbleStore.upsert(scrobble)
    }

    suspend fun enqueueIfCurrent(scrobbles: List<Pair<ScrobbleAccount, PendingScrobble>>) =
        mutex.withLock {
            PendingScrobbleStore.upsert(scrobbles.filter { (account, _) -> current(account.provider) == account }.map { it.second })
        }

    suspend fun connectLastFm(
        account: String,
        credential: String,
    ) = mutex.withLock {
        require(account.isNotBlank() && credential.isNotBlank())
        // Plays held while the session was expired belong to this account, so signing back in sends them.
        val resumesExpiredAccount = Settings.shared.lastFmSessionExpired && account == Settings.shared.lastFmUsername
        if (!resumesExpiredAccount) PendingScrobbleStore.clear(ScrobbleProvider.LAST_FM)
        Settings.shared.lastFmSessionExpired = false
        _showLastFmExpiredNotice.value = false
        onLastFmSessionExpiredChanged?.invoke(false)
        Settings.shared.lastFmUsername = account
        Settings.shared.lastFmSession = credential
        LastFM.sessionKey = credential
        _lastFmAccount.value = ScrobbleAccount(ScrobbleProvider.LAST_FM, account, credential)
    }

    suspend fun connectListenBrainz(
        account: String,
        credential: String,
        apiRoot: String,
    ) = mutex.withLock {
        require(account.isNotBlank() && credential.isNotBlank())
        PendingScrobbleStore.clear(ScrobbleProvider.LISTEN_BRAINZ)
        Settings.shared.listenBrainzApiUrl = apiRoot.takeUnless { it == ListenBrainz.DEFAULT_API_ROOT }.orEmpty()
        Settings.shared.listenBrainzUsername = account
        Settings.shared.listenBrainzToken = credential
        Settings.shared.listenBrainzEnabled = true
        _listenBrainzAccount.value = ScrobbleAccount(ScrobbleProvider.LISTEN_BRAINZ, account, credential)
    }

    suspend fun connectSonosphere(
        account: String,
        credential: String,
    ) = mutex.withLock {
        require(account.isNotBlank() && credential.isNotBlank())
        PendingScrobbleStore.clear(ScrobbleProvider.SONOSPHERE)
        Settings.shared.sonosphereUsername = account
        Settings.shared.sonosphereToken = credential
        Settings.shared.sonosphereEnabled = true
        _sonosphereAccount.value = ScrobbleAccount(ScrobbleProvider.SONOSPHERE, account, credential)
    }

    suspend fun connectTeal(
        session: TealSession,
        appPassword: String,
    ) = mutex.withLock {
        require(session.handle.isNotBlank() && appPassword.isNotBlank())
        PendingScrobbleStore.clear(ScrobbleProvider.TEAL)
        Settings.shared.tealDid = session.did
        Settings.shared.tealPdsUrl = session.pdsUrl
        Settings.shared.tealHandle = session.handle
        Settings.shared.tealAppPassword = appPassword
        Settings.shared.tealEnabled = true
        _tealAccount.value = ScrobbleAccount(ScrobbleProvider.TEAL, session.handle, appPassword)
    }

    suspend fun disconnect(
        provider: ScrobbleProvider,
        expectedCredential: String? = null,
    ): Boolean =
        mutex.withLock {
            val current = current(provider)
            if (expectedCredential != null && current?.credential != expectedCredential) return@withLock false
            when (provider) {
                ScrobbleProvider.LAST_FM -> {
                    _lastFmAccount.value = null
                    LastFM.sessionKey = null
                    Settings.shared.lastFmSession = ""
                    Settings.shared.lastFmSessionExpired = false
                    _showLastFmExpiredNotice.value = false
                    onLastFmSessionExpiredChanged?.invoke(false)
                    Settings.shared.lastFmUsername = ""
                }

                ScrobbleProvider.LISTEN_BRAINZ -> {
                    _listenBrainzAccount.value = null
                    Settings.shared.listenBrainzToken = ""
                    Settings.shared.listenBrainzUsername = ""
                }

                ScrobbleProvider.SONOSPHERE -> {
                    _sonosphereAccount.value = null
                    Settings.shared.sonosphereToken = ""
                    Settings.shared.sonosphereUsername = ""
                }

                ScrobbleProvider.TEAL -> {
                    _tealAccount.value = null
                    Settings.shared.tealAppPassword = ""
                    Settings.shared.tealHandle = ""
                    Settings.shared.tealDid = ""
                    Settings.shared.tealPdsUrl = ""
                }
            }
            PendingScrobbleStore.clear(provider)
            true
        }

    private fun loadLastFmAccount(): ScrobbleAccount? {
        val credential = Settings.shared.lastFmSession
        val account = Settings.shared.lastFmUsername
        return if (credential.isBlank() || account.isBlank()) {
            null
        } else {
            ScrobbleAccount(ScrobbleProvider.LAST_FM, account, credential)
        }
    }

    private fun loadSonosphereAccount(): ScrobbleAccount? {
        val credential = Settings.shared.sonosphereToken
        val account = Settings.shared.sonosphereUsername
        return if (credential.isBlank() || account.isBlank()) {
            null
        } else {
            ScrobbleAccount(ScrobbleProvider.SONOSPHERE, account, credential)
        }
    }

    private fun loadTealAccount(): ScrobbleAccount? {
        val credential = Settings.shared.tealAppPassword
        val account = Settings.shared.tealHandle
        return if (credential.isBlank() || account.isBlank() || Settings.shared.tealDid.isBlank() || Settings.shared.tealPdsUrl.isBlank()) {
            null
        } else {
            ScrobbleAccount(ScrobbleProvider.TEAL, account, credential)
        }
    }

    private fun loadListenBrainzAccount(): ScrobbleAccount? {
        val credential = Settings.shared.listenBrainzToken
        val account = Settings.shared.listenBrainzUsername
        return if (credential.isBlank() || account.isBlank()) {
            null
        } else {
            ScrobbleAccount(ScrobbleProvider.LISTEN_BRAINZ, account, credential)
        }
    }
}
