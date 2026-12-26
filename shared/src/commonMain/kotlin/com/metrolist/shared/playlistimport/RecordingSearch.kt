package com.metrolist.shared.playlistimport

import com.metrolist.innertubex.utils.YouTubeUrlParser
import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.backup.isYouTubeVideoId
import com.metrolist.shared.model.SearchFilter
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.utils.parseYouTubeUrl
import io.ktor.http.Url
import kotlinx.coroutines.CancellationException

private val linkPrefix = Regex("""^(?:[a-z][a-z0-9+.-]*://|(?:[a-z0-9-]+\.)+[a-z]+/)""", RegexOption.IGNORE_CASE)

private fun recordingId(link: String): String? {
    val uri = runCatching { Url(if ("://" in link) link else "https://$link") }.getOrNull() ?: return null
    if (uri.protocol.name !in setOf("http", "https") || uri.user != null || uri.password != null) return null
    val host = uri.host.lowercase()
    if (host != "youtube.com" && !host.endsWith(".youtube.com") && host != "youtu.be") return null
    val parsed = runCatching { parseYouTubeUrl(uri.toString()) }.getOrNull()
    return (parsed as? YouTubeUrlParser.ParsedUrl.Video)?.id?.takeIf(::isYouTubeVideoId)
}

suspend fun searchReviewRecordings(
    repository: YouTubeRepository,
    query: String,
): List<SongItem> {
    val text = query.trim()
    if (text.isEmpty()) return emptyList()
    if (linkPrefix.containsMatchIn(text)) {
        val id = requireNotNull(recordingId(text))
        val song =
            try {
                repository.getSongMetadataForImport(id)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        if (song == null || song.id != id || song.isUnavailable) throw NoSuchElementException()
        return listOf(song)
    }
    require(!UniversalPlaylistParser.isReferenceTitle(text))
    val page = repository.searchFiltered(text, SearchFilter.SONG, recordSearchHistory = false, allowOfflineFallback = false)
    check(!page.onlineSearchFailed)
    return page.items
        .filterIsInstance<SongItem>()
        .filterNot { it.isUnavailable }
        .distinctBy { it.id }
}
