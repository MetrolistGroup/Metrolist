package com.metrolist.shared.playlistimport

import com.metrolist.shared.model.SongItem
import com.metrolist.shared.playlistimport.PlaylistImportManager.CsvTrack
import com.metrolist.shared.playlistimport.PlaylistImportManager.Destination
import com.metrolist.shared.settings.Settings
import okio.ByteString.Companion.encodeUtf8

data class ReviewPlaylist(
    val name: String,
    val tracks: List<CsvTrack>,
    val destination: Destination,
    val provider: ImportSourceType?,
    val coverUrl: String? = null,
    val pendingId: String? = null,
    val blocked: Boolean = false,
    val creationUncertain: Boolean = false,
    val revision: String? = null,
    val account: String = reviewAccount(),
    val selectedIds: List<String?> = emptyList(),
    val selectedLabels: List<String?> = emptyList(),
    val committedIndices: Set<Int> = emptySet(),
    val sourceYouTubePlaylistId: String? = null,
)

data class ReviewChoice(
    val song: SongItem? = null,
    val skipped: Boolean = false,
    val unavailableId: String? = null,
) {
    val selectedId get() = song?.id ?: unavailableId
}

data class ReviewOutcome(
    val imported: Int,
    val pending: Int,
    val error: Throwable? = null,
    val placementFailed: Boolean = false,
)

// Capture identity at the start of review. Do not persist account email, cookies or session tokens.
fun reviewAccount(): String {
    val settings = Settings.shared
    val identity = settings.dataSyncId.ifBlank { settings.innerTubeCookie.ifBlank { settings.accountEmail } }
    return reviewKey(identity, settings.delegatedSessionId)
}

private fun reviewKey(
    identity: String,
    delegation: String,
): String {
    val key = listOf(identity, delegation, Settings.shared.innerTubeAuthUser).joinToString("\u0000")
    return key.encodeUtf8().sha256().hex()
}

fun isCurrentReviewAccount(key: String): Boolean = key == reviewAccount() || key in provisionalReviewKeys()

// Only the verified discovery of a channel under the same credentials may claim its provisional reviews.
internal fun provisionalReviewKeys(): Set<String> {
    val settings = Settings.shared
    val id = settings.dataSyncId
    val cookie = settings.innerTubeCookie
    if (cookie.isBlank() || id.isBlank() || settings.credentialsPending || settings.delegatedSessionDataSyncId != id) {
        return emptySet()
    }
    return setOf(reviewKey(cookie, ""), reviewKey(id, ""))
}
