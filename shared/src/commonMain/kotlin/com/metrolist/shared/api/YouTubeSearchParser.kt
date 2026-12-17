package com.metrolist.shared.api

import com.metrolist.shared.api.YouTubeResponseParser.findFirstObject
import com.metrolist.shared.api.YouTubeResponseParser.parseItem
import com.metrolist.shared.model.YTItem
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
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
                cardShelf["subtitle"]?.jsonObject?.let {
                    put("subtitle", if (nav?.findFirstObject("watchEndpoint") != null) it.withoutCardTypeLabel() else it)
                }
                cardShelf["badges"]?.let { put("badges", it) }
                cardShelf["subtitleBadges"]?.let { put("subtitleBadges", it) }
            },
        )

    private fun JsonObject.withoutCardTypeLabel(): JsonObject {
        val runs = get("runs")?.jsonArray ?: return this
        val separator =
            runs.indexOfFirst {
                it.jsonObject["text"]
                    ?.jsonPrimitive
                    ?.contentOrNull
                    ?.contains('•') == true
            }
        val typeRuns = if (separator < 0) runs else runs.take(separator + 1)
        if (typeRuns.any { it.jsonObject["navigationEndpoint"] != null }) return this
        if (separator < 0) return JsonObject(this + ("runs" to JsonArray(emptyList())))
        // Card subtitles start with a localized row type before the first bullet.
        val boundary = runs[separator].jsonObject
        val remainingText =
            boundary["text"]
                ?.jsonPrimitive
                ?.contentOrNull
                .orEmpty()
                .substringAfter('•')
                .trimStart()
        val metadataRuns =
            buildList {
                if (remainingText.isNotBlank()) add(JsonObject(boundary + ("text" to JsonPrimitive(remainingText))))
                addAll(runs.drop(separator + 1))
            }
        return JsonObject(this + ("runs" to JsonArray(metadataRuns)))
    }

    internal fun parseSearchResponse(response: JsonObject): List<YTItem> {
        val contents = response["contents"]?.jsonObject
        val tabs =
            contents
                ?.get("tabbedSearchResultsRenderer")
                ?.jsonObject
                ?.get("tabs")
                ?.jsonArray
        val selectedTab =
            tabs
                ?.firstOrNull { tab ->
                    tab.jsonObject["tabRenderer"]
                        ?.jsonObject
                        ?.get("selected")
                        ?.jsonPrimitive
                        ?.contentOrNull == "true"
                } ?: tabs?.firstOrNull()
        val root =
            selectedTab
                ?.jsonObject
                ?.get("tabRenderer")
                ?.jsonObject
                ?.get("content")
                ?: contents?.get("sectionListRenderer")
                ?: response["contents"]
                ?: return emptyList()

        val items = mutableListOf<YTItem>()
        val seenIds = mutableSetOf<String>()

        fun add(item: YTItem?) {
            if (item != null && seenIds.add(item.id)) items += item
        }

        fun visit(element: JsonElement) {
            when (element) {
                is JsonObject -> {
                    val cardShelf = element["musicCardShelfRenderer"]?.jsonObject
                    if (cardShelf != null) {
                        add(parseCardShelfItem(cardShelf))
                    } else {
                        val hasItemRenderer =
                            listOf(
                                "musicResponsiveListItemRenderer",
                                "musicTwoRowItemRenderer",
                                "musicNavigationButtonRenderer",
                                "musicMultiRowListItemRenderer",
                                "musicCategoryListItemRenderer",
                            ).any(element::containsKey)
                        if (hasItemRenderer ||
                            element.containsKey("flexColumns") ||
                            element.containsKey("playlistItemData")
                        ) {
                            add(parseItem(element))
                        }
                    }
                    element.values.forEach(::visit)
                }

                is JsonArray -> element.forEach(::visit)
                else -> Unit
            }
        }

        // Traverse the selected search tab rather than assuming results only live in
        // musicShelfRenderer or itemSectionRenderer. YouTube Music also nests artist
        // rows in carousel, playlist, multi-row, and card-shelf renderers.
        visit(root)
        return items
    }
}