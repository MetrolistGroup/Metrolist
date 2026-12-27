/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.remoteapi

import com.metrolist.shared.api.YouTubeRepository
import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.db.entities.PlaylistEntity
import com.metrolist.shared.db.entities.toSongItem
import com.metrolist.shared.model.SongItem
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonObjectBuilder
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject

/** Writes the song into a row that also carries other values, such as its place in the queue. */
internal fun JsonObjectBuilder.putSong(song: SongItem) {
    put("video_id", song.id)
    put("title", song.title)
    put("artists", song.artists.joinToString(", ") { it.name })
    val artistIds = song.artists.mapNotNull { artist -> artist.id?.takeIf { it.startsWith("UC") } }
    if (artistIds.isNotEmpty()) putJsonArray("artist_ids") { artistIds.forEach { add(JsonPrimitive(it)) } }
    song.album?.let { album ->
        put("album", album.name)
        put("album_id", album.id)
    }
    song.duration?.let { put("duration_seconds", it) }
}

internal fun SongItem.toJson(): JsonObject = buildJsonObject { putSong(this@toJson) }

internal fun PlaylistEntity.toJson(songCount: Int?): JsonObject =
    buildJsonObject {
        put("playlist_id", id)
        put("name", name)
        songCount?.let { put("song_count", it) }
        put("editable", isEditable)
        browseId?.let { put("youtube_playlist_id", it) }
    }

internal fun JsonObject.string(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty)

internal fun JsonObject.requireString(key: String): String = string(key) ?: throw ApiException("Missing required argument: $key")

internal fun JsonObject.videoIds(): List<String> = strings("video_ids")

internal fun JsonObject.strings(key: String): List<String> =
    (this[key] as? JsonArray)
        ?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull?.trim()?.takeIf(String::isNotEmpty) }
        .orEmpty()

internal fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull

internal fun JsonObject.boolean(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull

private fun <T : Any> JsonObject.checked(
    key: String,
    expected: String,
    parse: (JsonPrimitive) -> T?,
): T? =
    when (val value = this[key]) {
        null, JsonNull -> null
        else -> (value as? JsonPrimitive)?.let(parse) ?: throw ApiException("$key must be $expected.")
    }

/** Unlike [int], rejects a value that it cannot use, so a client does not take an ignored argument for an applied one. */
internal fun JsonObject.checkedInt(
    key: String,
    range: IntRange,
): Int? {
    val limits = if (range.last == Int.MAX_VALUE) "of at least ${range.first}" else "from ${range.first} to ${range.last}"
    return checked(key, "an integer $limits") { value -> value.intOrNull?.takeIf { it in range } }
}

internal fun JsonObject.checkedBoolean(key: String): Boolean? = checked(key, "true or false") { it.booleanOrNull }

internal fun JsonObject.checkedDouble(
    key: String,
    range: ClosedFloatingPointRange<Double>,
): Double? = checked(key, "a number from ${range.start} to ${range.endInclusive}") { value -> value.doubleOrNull?.takeIf { it in range } }

internal fun JsonObject.checkedChoice(
    key: String,
    values: List<String>,
): String? = checked(key, "one of ${values.joinToString(", ")}") { value -> value.contentOrNull?.takeIf { it in values } }

/** Null when the list is not given. A list without a usable entry is an error, so it is never taken for "all". */
internal fun JsonObject.optionalStrings(key: String): List<String>? =
    when (this[key]) {
        null, JsonNull -> null
        else -> strings(key).ifEmpty { throw ApiException("$key must be a list with at least one ID.") }
    }

internal fun JsonObject.requireVideoIds(): List<String> = videoIds().ifEmpty { throw ApiException("Pass video_ids.") }

internal class Page(
    val offset: Int,
    val limit: Int,
)

internal fun JsonObject.page(
    defaultLimit: Int,
    maxLimit: Int,
) = Page(checkedInt("offset", 0..Int.MAX_VALUE) ?: 0, (int("limit") ?: defaultLimit).coerceIn(1, maxLimit))

/** Writes one page of [items] as [key], and the offset of the next page unless this is the last one. */
internal fun <T> JsonObjectBuilder.putPage(
    key: String,
    items: List<T>,
    page: Page,
    toJson: (T) -> JsonObject,
) {
    put("total", items.size)
    putJsonArray(key) { items.drop(page.offset).take(page.limit).forEach { add(toJson(it)) } }
    val next = page.offset.toLong() + page.limit
    if (next < items.size) put("next_offset", next)
}

internal fun JsonObjectBuilder.putIds(
    key: String,
    ids: Collection<String>,
) {
    putJsonArray(key) { ids.forEach { add(JsonPrimitive(it)) } }
}

/** The songs in the given order. Songs that are not stored are read from YouTube Music, and unknown ones are left out. */
internal suspend fun MusicDatabase.songsForVideoIds(
    repository: YouTubeRepository,
    videoIds: List<String>,
): List<SongItem> {
    val known = dao().getSongsByIds(videoIds).associate { it.id to it.toSongItem() }
    val missing = videoIds.filterNot(known::containsKey).distinct()
    val fetched = if (missing.isEmpty()) emptyMap() else repository.getSongsMetadata(missing).associateBy { it.id }
    return videoIds.mapNotNull { id -> known[id] ?: fetched[id] }
}

internal class SchemaBuilder {
    val properties = mutableMapOf<String, JsonElement>()

    fun objectProperty(
        name: String,
        content: JsonObjectBuilder.() -> Unit,
    ) {
        properties[name] = buildJsonObject(content)
    }

    fun stringProperty(
        name: String,
        description: String,
    ) = property(name, "string", description)

    fun integerProperty(
        name: String,
        description: String,
    ) = property(name, "integer", description)

    fun booleanProperty(
        name: String,
        description: String,
    ) = property(name, "boolean", description)

    fun enumProperty(
        name: String,
        values: List<String>,
        description: String? = null,
    ) {
        objectProperty(name) {
            put("type", "string")
            putJsonArray("enum") { values.forEach { add(JsonPrimitive(it)) } }
            description?.let { put("description", it) }
        }
    }

    fun videoIdsProperty(description: String) = arrayProperty("video_ids", "string", description)

    fun arrayProperty(
        name: String,
        itemType: String,
        description: String,
    ) {
        objectProperty(name) {
            put("type", "array")
            put("description", description)
            putJsonObject("items") { put("type", itemType) }
        }
    }

    fun pageProperties(
        defaultLimit: Int,
        maxLimit: Int,
    ) {
        integerProperty("offset", "Entries to skip. Use next_offset of the previous answer.")
        integerProperty("limit", "1 to $maxLimit. Defaults to $defaultLimit.")
    }

    fun tracksProperty() {
        objectProperty("tracks") {
            put("type", "array")
            put("description", "Songs to add. Give a video ID or a title. Artist, album and duration help identify the recording.")
            putJsonObject("items") {
                put("type", "object")
                putJsonObject("properties") {
                    putJsonObject("title") { put("type", "string") }
                    putJsonObject("custom_title") {
                        put("type", "string")
                        put("description", "Display name to keep after matching. Use title for the recording search.")
                    }
                    putJsonObject("search_allowed") {
                        put("type", "boolean")
                        put("description", "Keep false on unsupported references to skip a title search when retrying.")
                    }
                    putJsonObject("artist") { put("type", "string") }
                    putJsonObject("album") { put("type", "string") }
                    putJsonObject("duration_seconds") {
                        putJsonArray("type") {
                            add(JsonPrimitive("integer"))
                            add(JsonPrimitive("null"))
                        }
                        put("minimum", -1)
                        put("description", "Recording length in seconds. Zero, -1 or null means unknown.")
                        put("maximum", Int.MAX_VALUE)
                    }
                    putJsonObject("video_id") { put("type", "string") }
                }
            }
        }
    }

    private fun property(
        name: String,
        type: String,
        description: String,
    ) {
        objectProperty(name) {
            put("type", type)
            put("description", description)
        }
    }
}

internal fun objectSchema(
    required: List<String> = emptyList(),
    content: SchemaBuilder.() -> Unit,
): JsonObject {
    val builder = SchemaBuilder().apply(content)
    return buildJsonObject {
        put("type", "object")
        put("properties", JsonObject(builder.properties))
        if (required.isNotEmpty()) putJsonArray("required") { required.forEach { add(JsonPrimitive(it)) } }
    }
}
