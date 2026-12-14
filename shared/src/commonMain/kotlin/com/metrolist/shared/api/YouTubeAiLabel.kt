package com.metrolist.shared.api

import com.metrolist.shared.api.YouTubeResponseParser.asArray
import com.metrolist.shared.api.YouTubeResponseParser.asObject
import com.metrolist.shared.api.YouTubeResponseParser.findAllObjects
import com.metrolist.shared.api.YouTubeResponseParser.primitiveText
import com.metrolist.shared.network.readTextLimited
import com.metrolist.shared.state.GlobalYouTube
import io.ktor.client.plugins.timeout
import io.ktor.client.request.parameter
import io.ktor.client.request.preparePost
import io.ktor.client.request.setBody
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject

// Search and get_queue omit this player badge. Request only the current ID and the badge's disclosure link.
private const val LABEL_FIELDS =
    "currentVideoEndpoint/watchEndpoint/videoId,playerOverlays/playerOverlayRenderer/subtitleBadges/" +
        "musicInlineBadgeRenderer/onTap/elementsCommand/showActionSheetCommand/listOption/type/componentType/model/" +
        "musicInfoPanelDetailsModel/infoPanelDetailsViewModel/bodyText/commandRuns/onTap/innertubeCommand/urlEndpoint/url"

internal suspend fun fetchYouTubeAiLabel(videoId: String): Boolean? {
    val locale = GlobalYouTube.innerTube.locale
    val response =
        GlobalYouTube.client
            .preparePost("https://music.youtube.com/youtubei/v1/next") {
                parameter("fields", LABEL_FIELDS)
                parameter("prettyPrint", false)
                timeout { requestTimeoutMillis = 5_000 }
                contentType(ContentType.Application.Json)
                setBody(
                    buildJsonObject {
                        put("videoId", videoId)
                        putJsonObject("context") {
                            putJsonObject("client") {
                                put("clientName", "ANDROID_MUSIC")
                                put("clientVersion", "9.49.51")
                                if (locale.hl.isNotBlank()) put("hl", locale.hl)
                                if (locale.gl.isNotBlank()) put("gl", locale.gl)
                            }
                        }
                    },
                )
            }.readTextLimited(16 * 1024)
    if (!response.status.isSuccess()) return null
    return response.body?.let { decodeYouTubeJson(it).aiMusicLabel(videoId) }
}

internal fun JsonObject.aiMusicLabel(videoId: String): Boolean? {
    val currentId =
        this["currentVideoEndpoint"]
            .asObject()
            ?.get("watchEndpoint")
            .asObject()
            ?.get("videoId")
            .primitiveText()
    if (currentId != videoId) return null
    val overlay = this["playerOverlays"].asObject()?.get("playerOverlayRenderer").asObject() ?: return null
    val badges = overlay["subtitleBadges"] ?: return false
    return badges.asArray()?.any { badge ->
        val renderer = badge.asObject()?.get("musicInlineBadgeRenderer").asObject()
        renderer?.get("onTap").findAllObjects("urlEndpoint").any { endpoint ->
            endpoint["url"].primitiveText()?.substringBefore('?')?.removePrefix("https:") == "//support.google.com/youtube/answer/15447836"
        }
    }
}
