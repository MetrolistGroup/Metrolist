package com.metrolist.shared.auth

import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.utils.parseCookieString
import com.metrolist.shared.api.MusicMembership
import com.metrolist.shared.constants.DelegatedSessionDataSyncIdKey
import com.metrolist.shared.constants.DelegatedSessionIdKey
import com.metrolist.shared.constants.MusicMembershipKey
import com.metrolist.shared.playback.PendingYouTubePlaybackReportStore
import com.metrolist.shared.playlist.LibraryDeletionTracker
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.youtube.logging.YtLogger
import com.metrolist.shared.youtube.playback.playbackSessionIdentityFingerprint
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

object YouTubeSessionState {
    private val _showExpiredSessionNotice = MutableStateFlow<Boolean>(false)
    val showExpiredSessionNotice: StateFlow<Boolean> = _showExpiredSessionNotice.asStateFlow()

    internal fun notifyExpiredSession() {
        YouTubeSyncState.clear()
        _showExpiredSessionNotice.value = true
    }

    fun dismissExpiredSessionNotice() {
        _showExpiredSessionNotice.value = false
    }
}

/** Describes login cookies for the log without their values, to tell an expired sign-in from an incomplete one. */
internal fun String.sessionCookieSummary(): String {
    val names = parseCookieString(this).filterValues(String::isNotBlank).keys
    return listOf("SID", "SAPISID", "__Secure-1PSIDTS", "__Secure-3PSIDTS")
        .joinToString(prefix = "cookies=${names.size} ", separator = " ") { "$it=${it in names}" }
}

internal fun isExpiredYouTubeSessionResponse(
    statusCode: Int,
    hasAuthenticatedSession: Boolean,
    forbiddenExpiresSession: Boolean = false,
): Boolean =
    hasAuthenticatedSession &&
        (statusCode == 401 || (forbiddenExpiresSession && statusCode == 403))

fun InnerTube.SessionSnapshot.isDelegationInstallationOf(previous: InnerTube.SessionSnapshot): Boolean {
    val visitorPublished = previous.visitorData == null && visitorData != null
    val dataSyncIdBackfilled = previous.dataSyncId == null && dataSyncId != null
    val delegationInstalled = previous.delegatedSessionId == null && delegatedSessionId != null
    return (delegationInstalled || dataSyncIdBackfilled) &&
        generation in (previous.generation + 1)..(previous.generation + if (visitorPublished) 2 else 1) &&
        previous.copy(
            dataSyncId = if (dataSyncIdBackfilled) dataSyncId else previous.dataSyncId,
            delegatedSessionId = if (delegationInstalled) delegatedSessionId else previous.delegatedSessionId,
            visitorData = if (visitorPublished) visitorData else previous.visitorData,
            generation = generation,
        ) == this
}

fun InnerTube.SessionSnapshot.isVisitorPublicationOf(previous: InnerTube.SessionSnapshot): Boolean =
    previous.visitorData == null && visitorData != null && generation == previous.generation + 1 &&
        previous.copy(visitorData = visitorData, generation = generation) == this

/** The membership last read for this exact session, so another account or brand page starts as [MusicMembership.UNKNOWN]. */
fun InnerTube.SessionSnapshot.musicMembership(): MusicMembership {
    val stored = Settings.shared.musicMembership
    if (stored.isEmpty() || stored.substringBefore(':') != playbackSessionIdentityFingerprint()) return MusicMembership.UNKNOWN
    return MusicMembership.entries.firstOrNull { it.name == stored.substringAfter(':') } ?: MusicMembership.UNKNOWN
}

internal fun InnerTube.SessionSnapshot.saveMusicMembership(membership: MusicMembership) {
    Settings.shared.musicMembership = "${playbackSessionIdentityFingerprint()}:${membership.name}"
}

internal fun invalidateYouTubeSession(innerTube: InnerTube) {
    YouTubeSyncState.clear()
    clearStoredYouTubeSession()
    innerTube.replaceSession(
        cookie = null,
        visitorData = null,
        dataSyncId = null,
        authUser = "0",
        useLoginForBrowse = false,
    )
    LibraryDeletionTracker.clear()
}

internal fun invalidateYouTubeSessionIfCurrent(
    innerTube: InnerTube,
    expectedSession: InnerTube.SessionSnapshot,
): Boolean = innerTube.clearSessionIfMatches(expectedSession)

private fun clearStoredYouTubeSession() {
    YtLogger
        .w("YouTubeSession", "Clearing stored YouTube session data from Settings")
    // A user can sign out before the first likes refresh has recorded the account.
    val _ = runCatching { SongLikeState.activateCurrentAccount() }
    val _ = runCatching { Settings.shared.lastHomePageJson = "" }
    Settings.shared.applyStringBatch(
        mapOf(
            "innerTubeCookie" to "",
            "visitorData" to "",
            "dataSyncId" to "",
            DelegatedSessionIdKey to "",
            DelegatedSessionDataSyncIdKey to "",
            MusicMembershipKey to "",
            "innerTubeAuthUser" to "0",
            "accountName" to "",
            "accountEmail" to "",
            "accountChannelHandle" to "",
            "accountThumbnail" to "",
        ),
    )
    resetDelegatedSessionLookup()
    val _ = runCatching { Settings.shared.lastLibraryRefreshEpoch = 0L }
    val _ = runCatching { Settings.shared.lastLibraryRefreshAccount = "" }
    val _ = runCatching { Settings.shared.lastRemoteLibraryItemKeysJson = "[]" }
    val _ = runCatching { Settings.shared.pendingRemoteLibraryRemovalKeysJson = "[]" }
    val _ = runCatching { Settings.shared.deletedPlaylistIdsJson = "[]" }
    val _ = runCatching { PendingYouTubePlaybackReportStore.clear() }
    val _ = runCatching { SongLikeState.activateCurrentAccount() }
}
