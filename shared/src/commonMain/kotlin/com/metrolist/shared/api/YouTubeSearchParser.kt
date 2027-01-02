package com.metrolist.shared.api

import com.metrolist.shared.api.YouTubeResponseParser.browseId
import com.metrolist.shared.api.YouTubeResponseParser.browsePageType
import com.metrolist.shared.api.YouTubeResponseParser.findFirstObject
import com.metrolist.shared.api.YouTubeResponseParser.parseItem
import com.metrolist.shared.api.YouTubeResponseParser.searchSections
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
    internal fun parseCardShelfItem(cardShelf: JsonObject): YTItem? =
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
                cardShelf["subtitle"]?.jsonObject?.let { subtitle ->
                    val labels = nav.cardTypeLabels()
                    put("subtitle", if (labels != null) subtitle.withoutCardTypeLabel(labels) else subtitle)
                }
                cardShelf["badges"]?.let { put("badges", it) }
                cardShelf["subtitleBadges"]?.let { put("subtitleBadges", it) }
            },
        )

    private fun JsonObject?.cardTypeLabels(): Set<String>? {
        val nav = this ?: return null
        val browseId = nav.browseId()
        val pageType = nav.browsePageType()
        if (browseId?.startsWith("MPED") == true ||
            pageType == "MUSIC_PAGE_TYPE_NON_MUSIC_AUDIO_TRACK_PAGE" ||
            pageType?.contains("PODCAST_EPISODE") == true
        ) {
            return setOf("episode")
        }
        if (browseId?.startsWith("MPSP") == true || pageType?.contains("PODCAST") == true) {
            return setOf("podcast")
        }
        if (nav.findFirstObject("watchEndpoint") != null) {
            val musicVideoType =
                nav
                    .findFirstObject("watchEndpointMusicConfig")
                    ?.get("musicVideoType")
                    ?.jsonPrimitive
                    ?.contentOrNull
            return if (musicVideoType == "MUSIC_VIDEO_TYPE_PODCAST_EPISODE") {
                setOf("episode")
            } else {
                setOf("song", "video")
            }
        }
        return null
    }

    private fun JsonObject.withoutCardTypeLabel(typeLabels: Set<String>): JsonObject {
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
        if (separator < 0) {
            val soleText =
                runs
                    .joinToString("") {
                        it.jsonObject["text"]
                            ?.jsonPrimitive
                            ?.contentOrNull
                            .orEmpty()
                    }.trim()
                    .lowercase()
            return if (soleText in typeLabels) {
                JsonObject(this + ("runs" to JsonArray(emptyList())))
            } else {
                this
            }
        }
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
