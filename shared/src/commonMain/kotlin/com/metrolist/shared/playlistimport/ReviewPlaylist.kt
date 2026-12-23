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
    val revision: String? = null,
    val account: String = reviewAccount(),
)

data class ReviewChoice(
    val song: SongItem? = null,
    val skipped: Boolean = false,
)

data class ReviewOutcome(
    val imported: Int,
    val pending: Int,
    val error: Throwable? = null,
    val placementFailed: Boolean = false,
)

// Capture identity at the start of review. Do not persist account email, cookies or session tokens.
fun reviewAccount(): String {
    val settings = Settings.shared
    val identity = settings.dataSyncId.ifBlank { settings.accountEmail.ifBlank { settings.innerTubeCookie } }
    val key = listOf(identity, settings.delegatedSessionId, settings.innerTubeAuthUser).joinToString("\u0000")
    return key.encodeUtf8().sha256().hex()
}
