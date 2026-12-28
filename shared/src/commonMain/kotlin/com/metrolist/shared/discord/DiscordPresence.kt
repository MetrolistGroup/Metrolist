package com.metrolist.shared.discord

import com.metrolist.shared.listentogether.isAllowedRemoteArtworkUrl
import com.metrolist.shared.utils.MetrolistClock
import io.ktor.http.Url
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.add
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray

@Serializable
enum class ActivityType(
    val code: Int,
) {
    @SerialName("0")
    Playing(0),

    @SerialName("1")
    Streaming(1),

    @SerialName("2")
    Listening(2),

    @SerialName("3")
    Watching(3),

    @SerialName("4")
    CustomStatus(4),

    @SerialName("5")
    Competing(5),

    @SerialName("6")
    HangStatus(6),
}

@Serializable
enum class PresenceStatus(
    val wire: String,
) {
    @SerialName("online")
    Online("online"),

    @SerialName("idle")
    Idle("idle"),

    @SerialName("dnd")
    Dnd("dnd"),

    @SerialName("invisible")
    Invisible("invisible"),
}

@Serializable
data class ActivityPayload(
    val name: String = "",
    val type: Int,
    @SerialName("application_id") val applicationId: String? = null,
    val details: String? = null,
    @SerialName("details_url") val detailsUrl: String? = null,
    val state: String? = null,
    val url: String? = null,
    @SerialName("large_image") val largeImage: String? = null,
    @SerialName("large_text") val largeText: String? = null,
    @SerialName("large_url") val largeUrl: String? = null,
    @SerialName("small_image") val smallImage: String? = null,
    @SerialName("small_text") val smallText: String? = null,
    @SerialName("small_url") val smallUrl: String? = null,
    @SerialName("invite_cover_image") val inviteCoverImage: String? = null,
    @SerialName("start_ms") val startMs: Long? = null,
    @SerialName("end_ms") val endMs: Long? = null,
    val buttons: List<Pair<String, String>> = emptyList(),
)

object DiscordPresence {
    private const val MAX_ACTIVITY_TEXT_BYTES = 128
    private const val MAX_ACTIVITY_URL_CODE_UNITS = 512
    private const val MAX_ASSET_IMAGE_CODE_UNITS = 313
    private const val MAX_ASSET_URL_CODE_UNITS = 256
    private const val MAX_BUTTON_LABEL_BYTES = 32
    private const val MAX_ACTIVITY_BUTTONS = 2

    fun buildActivity(
        name: String = "",
        type: ActivityType,
        applicationId: String? = null,
        details: String? = null,
        detailsUrl: String? = null,
        state: String? = null,
        url: String? = null,
        largeImage: String? = null,
        largeText: String? = null,
        largeUrl: String? = null,
        smallImage: String? = null,
        smallText: String? = null,
        smallUrl: String? = null,
        inviteCoverImage: String? = null,
        startMs: Long? = null,
        endMs: Long? = null,
        buttons: List<Pair<String, String>> = emptyList(),
    ): ActivityPayload =
        ActivityPayload(
            name = name,
            type = type.code,
            applicationId = applicationId,
            details = details,
            detailsUrl = detailsUrl,
            state = state,
            url = url,
            largeImage = largeImage,
            largeText = largeText,
            largeUrl = largeUrl,
            smallImage = smallImage,
            smallText = smallText,
            smallUrl = smallUrl,
            inviteCoverImage = inviteCoverImage,
            startMs = startMs,
            endMs = endMs,
            buttons = buttons,
        )

    fun buildPresenceUpdate(
        status: PresenceStatus,
        activities: List<ActivityPayload>,
    ): String =
        buildJsonObject {
            put("op", 3)
            put("d", presenceJson(status, activities))
        }.toString()

    internal fun presenceJson(
        status: PresenceStatus,
        activities: List<ActivityPayload>,
    ): JsonObject =
        buildJsonObject {
            put("since", 0)
            putJsonArray("activities") {
                activities.forEach { add(activityToJson(it)) }
            }
            put("status", status.wire)
            // Discord holds back phone notifications while any session is active, and nobody reads messages in this one.
            put("afk", true)
        }

    fun validatedButtons(buttons: List<Pair<String, String>>): List<Pair<String, String>> =
        buttons
            .take(MAX_ACTIVITY_BUTTONS)
            .mapNotNull { (label, url) ->
                val link = url.discordLink(MAX_ACTIVITY_URL_CODE_UNITS) ?: return@mapNotNull null
                val text = label.truncateDiscordField(MAX_BUTTON_LABEL_BYTES)
                if (text.isBlank()) null else text to link
            }

    internal fun samePublishedActivity(
        first: ActivityPayload,
        second: ActivityPayload,
    ): Boolean {
        fun fields(activity: ActivityPayload) = activityToJson(activity) - "created_at" - "timestamps"
        return fields(first) == fields(second)
    }

    private fun activityToJson(activity: ActivityPayload): JsonObject {
        val buttons = validatedButtons(activity.buttons)
        val activityUrl = activity.url.discordLink(MAX_ACTIVITY_URL_CODE_UNITS)
        val largeImage = activity.largeImage.takeIfWithinDiscordFieldLimit(MAX_ASSET_IMAGE_CODE_UNITS)
        val largeUrl = activity.largeUrl.discordLink(MAX_ASSET_URL_CODE_UNITS)
        val smallImage = activity.smallImage.takeIfWithinDiscordFieldLimit(MAX_ASSET_IMAGE_CODE_UNITS)
        val smallUrl = activity.smallUrl.discordLink(MAX_ASSET_URL_CODE_UNITS)
        val inviteCoverImage = activity.inviteCoverImage.takeIfWithinDiscordFieldLimit(MAX_ASSET_IMAGE_CODE_UNITS)

        return buildJsonObject {
            put("name", activity.name.truncateDiscordField(MAX_ACTIVITY_TEXT_BYTES))
            put("type", activity.type)
            activity.applicationId?.let { put("application_id", it) }
            put("created_at", MetrolistClock.nowMs())
            activity.details?.let { put("details", it.truncateDiscordField(MAX_ACTIVITY_TEXT_BYTES)) }
            activity.state?.let { put("state", it.truncateDiscordField(MAX_ACTIVITY_TEXT_BYTES)) }
            activity.detailsUrl.discordLink(MAX_ACTIVITY_URL_CODE_UNITS)?.let { put("details_url", it) }
            activityUrl?.let { put("url", it) }

            if (activity.startMs != null || activity.endMs != null) {
                put(
                    "timestamps",
                    buildJsonObject {
                        activity.startMs?.let { put("start", it) }
                        activity.endMs?.let { put("end", it) }
                    },
                )
            }

            if (largeImage != null || smallImage != null) {
                put(
                    "assets",
                    buildJsonObject {
                        largeImage?.let { put("large_image", it) }
                        activity.largeText?.let { put("large_text", it.truncateDiscordField(MAX_ACTIVITY_TEXT_BYTES)) }
                        largeUrl?.let { put("large_url", it) }
                        smallImage?.let { put("small_image", it) }
                        activity.smallText?.let { put("small_text", it.truncateDiscordField(MAX_ACTIVITY_TEXT_BYTES)) }
                        smallUrl?.let { put("small_url", it) }
                        inviteCoverImage?.let { put("invite_cover_image", it) }
                    },
                )
            }

            if (buttons.isNotEmpty()) {
                putJsonArray("buttons") {
                    buttons.forEach { add(it.first) }
                }
                put(
                    "metadata",
                    buildJsonObject {
                        putJsonArray("button_urls") {
                            buttons.forEach { add(it.second) }
                        }
                    },
                )
            }
        }
    }

    private fun String?.takeIfWithinDiscordFieldLimit(maxCodeUnits: Int): String? = this?.takeIf { it.length <= maxCodeUnits }

    private fun String.truncateDiscordField(maxBytes: Int): String {
        // Encode one extra unit so we can tell whether the byte limit cuts through a code point.
        val bytes = encodeToByteArray(endIndex = minOf(length, maxBytes + 1))
        if (bytes.size <= maxBytes) return this

        var end = maxBytes
        while ((bytes[end].toInt() and 0xC0) == 0x80) end--
        return bytes.decodeToString(endIndex = end)
    }
}

private fun String?.discordLink(limit: Int): String? = this?.takeIf { it.length <= limit && it.webUrl() != null }

internal fun String?.discordArtworkUrl(): String? {
    if (this == null || startsWith("mp:external/")) return this
    return takeIf { it.startsWith("https://", ignoreCase = true) && it.hasWebAuthority() && isAllowedRemoteArtworkUrl(it) }
}

private fun String.webUrl(): Url? {
    if (!startsWith("https://", ignoreCase = true) && !startsWith("http://", ignoreCase = true)) return null
    if (!hasWebAuthority()) return null
    return runCatching { Url(this) }.getOrNull()?.takeIf { it.host.isNotBlank() && it.user == null && it.password == null }
}

private fun String.hasWebAuthority(): Boolean {
    if (any { it.isWhitespace() || it.isISOControl() || it == '\\' }) return false
    val authority = substringAfter("://").substringBefore('/').substringBefore('?').substringBefore('#')
    return authority.isNotEmpty() && '@' !in authority
}
