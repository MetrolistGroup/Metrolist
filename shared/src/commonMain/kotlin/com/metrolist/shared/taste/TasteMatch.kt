/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.taste

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlin.io.encoding.Base64
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** One listener's taste, ranked by listening time. Small enough to travel inside a QR code. */
@Serializable
data class TasteSnapshot(
    @SerialName("a") val artists: List<String>,
    @SerialName("t") val trackIds: List<String>,
    @SerialName("v") val version: Int = 1,
) {
    val isEmpty: Boolean get() = artists.isEmpty() && trackIds.isEmpty()
}

data class TasteComparison(
    val percentage: Int,
    val sharedArtists: List<String>,
    val sharedTrackIds: List<String>,
    /** Artists the other listener plays that are missing from this listener's top list. */
    val contrastingArtists: List<String>,
    /** Shared tracks first, then both listeners' favourites in turns. */
    val blendTrackIds: List<String>,
)

object TasteMatch {
    const val MAX_ARTISTS = 25
    const val MAX_TRACKS = 30
    private const val MAX_BLEND_TRACKS = 40
    private const val MAX_NAME_LENGTH = 100
    private const val MAX_LINK_LENGTH = 8_000
    private const val LINK_PREFIX = "metrolist://taste?d="

    private val json = Json { ignoreUnknownKeys = true }
    private val base64 = Base64.UrlSafe.withPadding(Base64.PaddingOption.ABSENT_OPTIONAL)
    private val videoId = Regex("[A-Za-z0-9_-]{11}")
    private val linkPattern = Regex(Regex.escape(LINK_PREFIX) + "([A-Za-z0-9_-]+)")

    /** A code that was scanned or opened from outside and still has to be shown. */
    val pendingLink = MutableStateFlow<String?>(null)

    fun isTrackId(id: String): Boolean = videoId.matches(id)

    fun encode(snapshot: TasteSnapshot): String =
        LINK_PREFIX + base64.encode(json.encodeToString(TasteSnapshot.serializer(), snapshot).encodeToByteArray())

    /** Reads a code written by [encode], also when it is surrounded by other text. The input is untrusted. */
    fun decode(text: String): TasteSnapshot? {
        if (text.length > MAX_LINK_LENGTH) return null
        val payload = linkPattern.find(text)?.groupValues?.get(1) ?: return null
        val snapshot =
            runCatching { json.decodeFromString(TasteSnapshot.serializer(), base64.decode(payload).decodeToString()) }
                .getOrNull() ?: return null
        if (snapshot.version != 1) return null
        return TasteSnapshot(
            artists =
                snapshot.artists
                    .map { it.trim().take(MAX_NAME_LENGTH) }
                    .filter(String::isNotEmpty)
                    .distinctBy(::normalize)
                    .take(MAX_ARTISTS),
            trackIds =
                snapshot.trackIds
                    .filter(::isTrackId)
                    .distinct()
                    .take(MAX_TRACKS),
        ).takeUnless { it.isEmpty }
    }

    fun compare(
        mine: TasteSnapshot,
        theirs: TasteSnapshot,
    ): TasteComparison {
        val myArtists = mine.artists.map(::normalize)
        val theirArtists = theirs.artists.map(::normalize)
        val score = 0.6 * similarity(myArtists, theirArtists) + 0.4 * similarity(mine.trackIds, theirs.trackIds)
        val sharedTracks = mine.trackIds.filter(theirs.trackIds.toSet()::contains)
        val turns =
            (0 until maxOf(mine.trackIds.size, theirs.trackIds.size)).flatMap { rank ->
                listOfNotNull(theirs.trackIds.getOrNull(rank), mine.trackIds.getOrNull(rank))
            }
        return TasteComparison(
            percentage = (score * 100).roundToInt().coerceIn(0, 100),
            sharedArtists = mine.artists.filter { normalize(it) in theirArtists },
            sharedTrackIds = sharedTracks,
            contrastingArtists = theirs.artists.filterNot { normalize(it) in myArtists },
            blendTrackIds = (sharedTracks + turns).distinct().take(MAX_BLEND_TRACKS),
        )
    }

    private fun normalize(name: String): String = name.trim().lowercase()

    // Cosine similarity of the two rankings, so agreeing on favourites counts more than agreeing on the tail.
    private fun similarity(
        first: List<String>,
        second: List<String>,
    ): Double {
        if (first.isEmpty() || second.isEmpty()) return 0.0

        fun weights(ranked: List<String>) = ranked.withIndex().associate { (rank, key) -> key to 1.0 / sqrt(rank + 1.0) }

        val left = weights(first)
        val right = weights(second)
        val dot = left.entries.sumOf { (key, weight) -> weight * (right[key] ?: 0.0) }
        return dot / (sqrt(left.values.sumOf { it * it }) * sqrt(right.values.sumOf { it * it }))
    }
}
