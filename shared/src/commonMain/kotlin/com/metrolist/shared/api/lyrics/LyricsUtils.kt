/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.api.lyrics

import androidx.compose.ui.text.style.TextAlign
import com.metrolist.shared.api.musicvideo.MusicVideoMatcher
import com.metrolist.shared.model.AgentInfo
import com.metrolist.shared.model.AgentType
import com.metrolist.shared.model.LyricsEntry
import com.metrolist.shared.model.LyricsTimingKind
import com.metrolist.shared.model.MlxDocument

object LyricsUtils {
    const val FINAL_DYNAMIC_LINE_DURATION_MS = 5_000L

    fun parseLyrics(lyrics: String): List<LyricsEntry> {
        if (lyrics.isBlank()) return emptyList()
        return try {
            MlxParser.parse(lyrics).lines
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun parseMlxDocument(lyrics: String): MlxDocument? {
        if (lyrics.isBlank()) return null
        return try {
            MlxParser.parse(lyrics)
        } catch (_: Exception) {
            null
        }
    }

    fun lyricsForEditing(
        rawLyrics: String?,
        entries: List<LyricsEntry>,
    ): String {
        val raw = rawLyrics.orEmpty()
        if (raw.isBlank()) return raw
        // Translation tags are matched to the source timestamps before the file offset is applied.
        val original =
            try {
                MlxParser.parseWithoutLrcOffset(raw).lines
            } catch (_: Exception) {
                return raw
            }
        if (original.size != entries.size || original.indices.any { original[it].text != entries[it].text }) return raw
        val translations =
            original.mapIndexed { index, line ->
                line.translatedText?.takeIf { it.isNotBlank() } ?: entries[index].translatedText?.takeIf { it.isNotBlank() }
            }
        if (original.indices.none { translations[it] != original[it].translatedText && translations[it] != null }) return raw
        return if (raw.trimStart().startsWith('{')) {
            MlxJsonParser.withTranslations(raw, translations)
        } else {
            MlxParser.withTranslations(raw, original, translations)
        }
    }

    fun toPlainText(lines: List<LyricsEntry>): String =
        lines.joinToString("\n") { line ->
            listOfNotNull(line.text, line.backgroundText?.takeIf { it.isNotBlank() }).joinToString("\n")
        }

    fun isCustomLyricsQuery(
        queryTitle: String,
        queryArtist: String,
        songTitle: String,
        songArtist: String,
    ): Boolean =
        MusicVideoMatcher.normalizeTitle(queryTitle) != MusicVideoMatcher.normalizeTitle(songTitle) ||
            MusicVideoMatcher.normalizeName(queryArtist) != MusicVideoMatcher.normalizeName(songArtist)

    fun lyricsArtistsMatch(
        requestedArtist: String,
        resultArtist: String,
    ): Boolean {
        val requested = lyricsArtistNames(requestedArtist)
        val result = lyricsArtistNames(resultArtist)
        if (requested.isEmpty() || result.isEmpty()) return true
        // Romanized and native-script spellings of one artist cannot be compared by spelling.
        if ((requested + result).any { name -> name.any { it.isLetter() && it.code > LAST_LATIN_LETTER } }) return true
        return requested.any { name -> result.any { MusicVideoMatcher.levenshteinSimilarity(name, it) >= ARTIST_NAME_SIMILARITY } }
    }

    private fun lyricsArtistNames(artist: String): Set<String> =
        artist
            .split(ARTIST_SEPARATOR)
            .map { MusicVideoMatcher.normalizeName(it).removePrefix("the ").trim() }
            .filter { it.isNotEmpty() }
            .toSet()

    private val ARTIST_SEPARATOR =
        Regex("""\s*(?:,|&|\+|/|;|\bx\b|\band\b|\bfeat\.?|\bft\.?|\bfeaturing\b|\bwith\b|\bvs\.?)\s*""", RegexOption.IGNORE_CASE)
    private const val LAST_LATIN_LETTER = 0x24F
    private const val ARTIST_NAME_SIMILARITY = 0.8

    fun combinedLyricsOffsetMs(
        songOffsetMs: Int,
        globalOffsetMs: Int,
    ): Int = (songOffsetMs.toLong() + globalOffsetMs).coerceIn(Int.MIN_VALUE.toLong(), Int.MAX_VALUE.toLong()).toInt()

    fun lyricsPositionForOffset(
        playbackPositionMs: Long,
        offsetMs: Int,
    ): Long = playbackPositionMs + offsetMs

    fun lyricsSeekPositionForOffset(
        lyricPositionMs: Long,
        offsetMs: Int,
    ): Long = (lyricPositionMs - offsetMs).coerceAtLeast(0L)

    fun hasPlaybackTiming(lines: List<LyricsEntry>): Boolean = lyricsTimingKind(lines) != LyricsTimingKind.UNSYNCED

    internal const val LINE_SELECTION_LOOK_AHEAD_MS = 100L

    fun findCurrentLineIndex(
        lines: List<LyricsEntry>,
        position: Long,
    ): Int {
        for (index in lines.indices) {
            if (lines[index].time >= position + LINE_SELECTION_LOOK_AHEAD_MS) return index - 1
        }
        return lines.lastIndex
    }

    fun getLineEndTime(
        line: LyricsEntry,
        nextLine: LyricsEntry?,
        finalLineDurationMs: Long? = null,
    ): Long {
        val words = line.words
        val wordsEnd = words?.maxOfOrNull { (it.endTime * 1000).toLong() }
        return when {
            line.endTime != null || wordsEnd != null -> {
                maxOf(line.endTime ?: Long.MIN_VALUE, wordsEnd ?: Long.MIN_VALUE)
            }

            nextLine != null -> {
                nextLine.time
            }

            finalLineDurationMs != null -> {
                if (line.time > Long.MAX_VALUE - finalLineDurationMs.coerceAtLeast(0L)) {
                    Long.MAX_VALUE - 2_000L
                } else {
                    (line.time + finalLineDurationMs.coerceAtLeast(0L)).coerceAtMost(Long.MAX_VALUE - 2_000L)
                }
            }

            else -> {
                Long.MAX_VALUE
            }
        }.coerceAtMost(Long.MAX_VALUE - 2_000L)
    }

    fun textAlignment(lyricsTextPosition: String): TextAlign =
        when (lyricsTextPosition.uppercase()) {
            "LEFT" -> TextAlign.Start
            "RIGHT" -> TextAlign.End
            else -> TextAlign.Center
        }

    private fun agentType(
        singerId: String,
        agents: Map<String, AgentInfo>,
    ): String {
        val agentInfo = agents[singerId]
        return when {
            agentInfo?.type == AgentType.GROUP -> "group"
            agentInfo?.type == AgentType.OTHER -> "other"
            agentInfo != null -> "person"
            singerId == "v1000" || singerId.startsWith("g") -> "group"
            singerId == "v2000" || singerId.startsWith("o") -> "other"
            else -> "person"
        }
    }

    /**
     * True only when at least two distinct, non-group singers actually sing lines, which is the only case where
     * lines are placed on opposite sides and need the extra opposite-side inset.
     */
    fun hasDuetLayout(
        lyrics: List<LyricsEntry>,
        agents: Map<String, AgentInfo> = emptyMap(),
        respectAgentPositioning: Boolean = true,
    ): Boolean =
        respectAgentPositioning &&
            lyrics
                .mapNotNull { it.agent }
                .filter { agentType(it, agents) != "group" }
                .distinct()
                .size > 1

    fun assignLineAlignments(
        lyrics: List<LyricsEntry>,
        agents: Map<String, AgentInfo> = emptyMap(),
        respectAgentPositioning: Boolean = true,
        lyricsTextPosition: String = "CENTER",
    ): Map<Int, TextAlign> {
        val base = textAlignment(lyricsTextPosition)
        val assignments = mutableMapOf<Int, TextAlign>()
        // Without a real duet every line follows the user's alignment setting. Previously a single-agent song, or
        // one set to RIGHT, was treated like a duet and silently flipped to the left.
        if (!respectAgentPositioning || !hasDuetLayout(lyrics, agents, respectAgentPositioning)) {
            lyrics.indices.forEach { index ->
                val singerId = lyrics[index].agent
                val type = if (respectAgentPositioning && singerId != null) agentType(singerId, agents) else null
                assignments[index] =
                    when (type) {
                        "group" -> TextAlign.Center
                        // A lone background/"other" voice keeps its own side instead of the user's base alignment.
                        "other" -> TextAlign.Start
                        else -> base
                    }
            }
            return assignments
        }

        // A singer keeps the same side for the whole song. Toggling on every singer change moved the same singer
        // between sides as soon as a third voice appeared.
        val sideBySinger = mutableMapOf<String, Boolean>()
        var lastSideIsLeft: Boolean? = null
        val agentDriven = mutableSetOf<Int>()
        val unassigned = mutableListOf<Int>()
        var previous: TextAlign? = null

        lyrics.forEachIndexed { index, line ->
            val singerId = line.agent
            val align: TextAlign? =
                if (singerId == null) {
                    // No singer on this line: continue the previous line instead of jumping to the user default.
                    previous
                } else {
                    val type = agentType(singerId, agents)
                    if (type == "group") {
                        TextAlign.Center
                    } else {
                        val isLeft =
                            sideBySinger.getOrPut(singerId) {
                                val last = lastSideIsLeft
                                if (last == null) type != "other" else !last
                            }
                        lastSideIsLeft = isLeft
                        agentDriven += index
                        if (isLeft) TextAlign.Start else TextAlign.End
                    }
                }
            if (align == null) {
                unassigned += index
            } else {
                assignments[index] = align
                previous = align
            }
        }

        // Leading lines before the first singer take the side of the first assigned line.
        val firstAssigned = assignments.entries.minByOrNull { it.key }?.value ?: base
        unassigned.forEach { assignments[it] = firstAssigned }

        val rightCount = agentDriven.count { assignments[it] == TextAlign.End }
        if (agentDriven.isNotEmpty() && rightCount.toFloat() / agentDriven.size >= 0.85f) {
            assignments.keys.toList().forEach { idx ->
                assignments[idx] =
                    when (assignments[idx]) {
                        TextAlign.Start -> TextAlign.End
                        TextAlign.End -> TextAlign.Start
                        else -> assignments[idx]!!
                    }
            }
        }

        return assignments
    }
}

internal fun lyricsTimingKind(entries: List<LyricsEntry>): LyricsTimingKind {
    if (entries.any { entry -> entry.words.orEmpty().any { !it.isLineTimed && it.endTime > it.startTime } }) {
        return LyricsTimingKind.WORD_SYNCED
    }
    val lines = entries.filter { it.text.isNotBlank() || !it.backgroundText.isNullOrBlank() || !it.words.isNullOrEmpty() }
    val hasLineTiming =
        if (lines.size == 1) {
            lines.single().let { it.time > 0L || (it.endTime ?: 0L) > 0L }
        } else {
            lines.any { it.time != lines.first().time }
        }
    return if (hasLineTiming) LyricsTimingKind.LINE_SYNCED else LyricsTimingKind.UNSYNCED
}
