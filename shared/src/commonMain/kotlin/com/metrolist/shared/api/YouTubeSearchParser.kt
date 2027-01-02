package com.metrolist.shared.api

import com.metrolist.shared.api.YouTubeResponseParser.browseId
import com.metrolist.shared.api.YouTubeResponseParser.browsePageType
import com.metrolist.shared.api.YouTubeResponseParser.findFirstObject
import com.metrolist.shared.api.YouTubeResponseParser.parseItem
import com.metrolist.shared.api.YouTubeResponseParser.searchSections
import com.metrolist.shared.model.EpisodeItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

internal object YouTubeSearchParser {
    internal fun parseCardShelfItem(cardShelf: JsonObject): YTItem? {
        val typeLabel = cardShelf["subtitle"]?.jsonObject?.cardTypeLabel()
        val item =
            parseItem(
                buildJsonObject {
                    cardShelf["title"]?.jsonObject?.let { put("title", it) }
                    val nav =
                        cardShelf["onTap"]?.jsonObject
                            ?: cardShelf["title"]
                                ?.jsonObject
                                ?.get("runs")
                                ?.jsonArray
                                ?.getOrNull(0)
                                ?.jsonObject
                                ?.get("navigationEndpoint")
                                ?.jsonObject
                    if (nav != null) put("navigationEndpoint", nav)
                    cardShelf["thumbnail"]?.jsonObject?.let { put("thumbnail", it) }
                    cardShelf["subtitle"]?.jsonObject?.let {
                        put("subtitle", if (nav.shouldStripCardTypeLabel()) it.withoutCardTypeLabel() else it)
                    }
                    cardShelf["badges"]?.let { put("badges", it) }
                    cardShelf["subtitleBadges"]?.let { put("subtitleBadges", it) }
                },
            )
        // The card subtitle type label is stripped before parsing, so restore the kind it named:
        // an episode card otherwise parses as a plain song and shows the wrong type everywhere.
        return when {
            item is SongItem && typeLabel.isEpisodeLabel() ->
                EpisodeItem(
                    id = item.id,
                    title = item.title,
                    thumbnail = item.thumbnail,
                    author = item.artists.firstOrNull(),
                    duration = item.duration,
                    podcastId = item.podcastId,
                    playlistSetVideoId = item.playlistSetVideoId,
                    isUnavailable = item.isUnavailable,
                )

            item is SongItem && typeLabel.isVideoLabel() ->
                item.copy(musicVideoType = "MUSIC_VIDEO_TYPE_UGC")

            else -> item
        }
    }

    private fun JsonObject.cardTypeLabel(): String? {
        val runs = get("runs")?.jsonArray ?: return null
        val text =
            runs.joinToString("") {
                it.jsonObject["text"]?.jsonPrimitive?.contentOrNull.orEmpty()
            }
        return text.substringBefore('•').substringBefore('·').trim().takeIf(String::isNotBlank)
    }

    private fun String?.isEpisodeLabel(): Boolean =
        this?.lowercase() in
            setOf("episode", "podcast", "حلقة", "بودكاست", "episodio", "épisode", "folge", "episódio", "puntata", "aflevering", "bölüm", " odcinek".trim(), "эпизод", "выпуск", "エピソード", "에피소드", "集")

    private fun String?.isVideoLabel(): Boolean =
        this?.lowercase() in setOf("video", "فيديو", "vidéo", "vídeo", "動画", "동영상", "видео")

    private fun JsonObject?.shouldStripCardTypeLabel(): Boolean {
        val nav = this ?: return false
        if (nav.findFirstObject("watchEndpoint") != null) return true
        val browseId = nav.browseId() ?: return false
        val pageType = nav.browsePageType()
        return browseId.startsWith("MPED") ||
            browseId.startsWith("MPSP") ||
            pageType == "MUSIC_PAGE_TYPE_NON_MUSIC_AUDIO_TRACK_PAGE" ||
            pageType?.contains("PODCAST") == true
    }

    private fun JsonObject.withoutCardTypeLabel(): JsonObject {
        val runs = get("runs")?.jsonArray ?: return this
        val separator =
            runs.indexOfFirst {
                it.jsonObject["text"]
                    ?.jsonPrimitive
                    ?.contentOrNull
                    ?.any { ch -> ch == '•' || ch == '·' } == true
            }
        val typeRuns = if (separator < 0) runs else runs.take(separator + 1)
        if (typeRuns.any { it.jsonObject["navigationEndpoint"] != null }) return this
        if (separator < 0) return JsonObject(this + ("runs" to JsonArray(emptyList())))
        // Card subtitles start with a localized row type before the first bullet.
        val boundary = runs[separator].jsonObject
        val rawBoundaryText =
            boundary["text"]
                ?.jsonPrimitive
                ?.contentOrNull
                .orEmpty()
        val bulletIndex = rawBoundaryText.indexOfFirst { it == '•' || it == '·' }
        val remainingText = if (bulletIndex >= 0) rawBoundaryText.substring(bulletIndex + 1).trimStart() else ""
        val metadataRuns =
            buildList {
                if (remainingText.isNotBlank()) add(JsonObject(boundary + ("text" to JsonPrimitive(remainingText))))
                addAll(runs.drop(separator + 1))
            }
        return JsonObject(this + ("runs" to JsonArray(metadataRuns)))
    }

    internal suspend fun parseSearchResponse(
        response: JsonObject,
        completeCardItem: suspend (YTItem) -> YTItem = { it },
    ): List<YTItem> {
        val items = mutableListOf<YTItem>()
        val contents = response.searchSections()

        contents?.forEach { section ->
            val sectionObj = section.jsonObject

            val cardShelf = sectionObj["musicCardShelfRenderer"]?.jsonObject
            if (cardShelf != null) {
                val cardItem = parseCardShelfItem(cardShelf)
                if (cardItem != null) items.add(completeCardItem(cardItem))

                cardShelf["contents"]?.jsonArray?.forEach { item ->
                    val ytItem = parseItem(item.jsonObject)
                    if (ytItem != null) items.add(ytItem)
                }
                return@forEach
            }

            val shelf = sectionObj["musicShelfRenderer"]?.jsonObject
            if (shelf != null) {
                shelf["contents"]?.jsonArray?.forEach { item ->
                    val ytItem = parseItem(item.jsonObject)
                    if (ytItem != null) items.add(ytItem)
                }
            } else {
                val itemSection = sectionObj["itemSectionRenderer"]?.jsonObject
                itemSection?.get("contents")?.jsonArray?.forEach { item ->
                    val itemObj = item.jsonObject
                    val ytItem =
                        parseItem(
                            itemObj["musicResponsiveListItemRenderer"]?.jsonObject
                                ?: itemObj["musicTwoRowItemRenderer"]?.jsonObject
                                ?: itemObj["musicNavigationButtonRenderer"]?.jsonObject
                                ?: itemObj,
                        )
                    if (ytItem != null) items.add(ytItem)
                }
            }
        }
        return items
    }
}
