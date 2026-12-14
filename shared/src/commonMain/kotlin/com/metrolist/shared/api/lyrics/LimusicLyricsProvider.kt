package com.metrolist.shared.api.lyrics

import com.metrolist.shared.model.AgentType
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

internal class LimusicLyricsProvider(
    private val httpClient: HttpClient,
) {
    suspend fun getLyrics(
        videoId: String,
        title: String,
        artist: String,
        isVideoContext: Boolean,
    ): String? {
        if (!videoIdPattern.matches(videoId)) return null
        val body =
            httpClient
                .prepareGet("https://lyrics.limusic.app/v1/lyrics/$videoId") {
                    expectMissingLyrics()
                    header("User-Agent", "Metrolist (https://github.com/MetrolistGroup/Metrolist)")
                }.readLyricsText() ?: return null
        return limusicToMlx(body, videoId, title, artist, isVideoContext)
    }
}

private val videoIdPattern = Regex("[A-Za-z0-9_-]{11}")
private val limusicJson = Json { ignoreUnknownKeys = true }

internal fun limusicToMlx(
    body: String,
    videoId: String,
    title: String,
    artist: String,
    isVideoContext: Boolean,
): String? {
    val result = limusicJson.decodeFromString<LimusicLyrics>(body)
    if (result.videoId != videoId || result.instrumental || result.lines.isEmpty()) return null
    val authors =
        result.authors
            .filter(String::isNotBlank)
            .joinToString(", ")
            .ifBlank { null }
    val builder =
        MlxBuilder()
            .meta("Limusic", sourceId = videoId, ignoreRetiming = isVideoContext, lyricsCurator = authors)
            .song(title, artist, videoId)
    for ((id, name) in result.singers) {
        builder.agent(id, if (id == "v1000") AgentType.GROUP else AgentType.PERSON, name)
    }
    val skippedReadings = mutableMapOf<Long, Int>()
    for (line in result.lines) {
        val words = line.words.orEmpty()
        val start = line.start ?: words.minOfOrNull { it.start }
        val end = line.end ?: words.maxOfOrNull { it.end }
        if (start == null && line.text.isBlank()) continue
        check(start == null || (start >= 0 && (end == null || end >= start))) { "Invalid Limusic line timing" }
        check(words.all { it.start >= 0 && it.end >= it.start }) { "Invalid Limusic word timing" }
        when {
            start == null -> {
                builder.unsyncedLine(line.text)
            }

            end == null -> {
                builder.line(start, line.text, line.agent)
            }

            words.isEmpty() -> {
                builder.line(start, end, line.text, line.agent)
            }

            else -> {
                val (backing, lead) = words.partition { it.bg }
                builder.line(
                    start,
                    end,
                    line.agent,
                    words = lead.ifEmpty { backing }.map { it.toMlxWord() },
                    backgroundWords = backing.takeIf { lead.isNotEmpty() }?.map { it.toMlxWord() },
                    isBackground = lead.isEmpty(),
                )
            }
        }
        // MLX pairs simultaneous lines by occurrence. Only pad earlier gaps at this timestamp.
        val time = start ?: 0L
        val romanWords = line.romanizedWords.orEmpty()
        check(romanWords.all { it.start >= 0 && it.end >= it.start }) { "Invalid Limusic romanized word timing" }
        if (line.romanized.isNullOrBlank() && romanWords.isEmpty()) {
            skippedReadings[time] = (skippedReadings[time] ?: 0) + 1
        } else {
            repeat(skippedReadings.remove(time) ?: 0) { builder.romanLine(time, "") }
            if (start != null && end != null && romanWords.isNotEmpty()) {
                val (backing, lead) = romanWords.partition { it.bg }
                builder.romanLine(
                    start,
                    end,
                    line.agent,
                    words = lead.ifEmpty { backing }.map { it.toMlxWord() },
                    backgroundWords = backing.takeIf { lead.isNotEmpty() }?.map { it.toMlxWord() },
                )
            } else {
                builder.romanLine(time, line.romanized?.takeIf(String::isNotBlank) ?: romanWords.joinToString("") { it.text })
            }
        }
    }
    return builder.build()
}

@Serializable
private data class LimusicLyrics(
    @SerialName("video_id") val videoId: String,
    val authors: List<String> = emptyList(),
    val singers: Map<String, String> = emptyMap(),
    val instrumental: Boolean = false,
    val lines: List<LimusicLine>,
)

@Serializable
private data class LimusicLine(
    val text: String,
    @SerialName("time_ms") val start: Long? = null,
    @SerialName("end_time_ms") val end: Long? = null,
    val words: List<LimusicWord>? = null,
    val agent: String? = null,
    val romanized: String? = null,
    @SerialName("romanized_words") val romanizedWords: List<LimusicWord>? = null,
)

@Serializable
private data class LimusicWord(
    val text: String,
    @SerialName("start_ms") val start: Long,
    @SerialName("end_ms") val end: Long,
    val bg: Boolean = false,
) {
    fun toMlxWord() = MlxWord(text, start, end, hasTrailingSpace = false)
}
