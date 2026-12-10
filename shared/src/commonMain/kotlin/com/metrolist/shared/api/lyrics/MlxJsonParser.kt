/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.api.lyrics

import com.metrolist.shared.model.AgentInfo
import com.metrolist.shared.model.AgentType
import com.metrolist.shared.model.LyricsEntry
import com.metrolist.shared.model.MlxColors
import com.metrolist.shared.model.MlxDocument
import com.metrolist.shared.model.MlxMeta
import com.metrolist.shared.model.MlxSong
import com.metrolist.shared.model.MlxSongPart
import com.metrolist.shared.model.WordTimestamp
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject

internal object MlxJsonParser {
    private val json =
        Json {
            ignoreUnknownKeys = true
            prettyPrint = true
        }

    fun parse(text: String): MlxDocument? =
        runCatching {
            val source = json.decodeFromString<JsonMlx>(text)
            if (source.version != 2 || source.lines.isEmpty()) return null
            if (source.lines.size > MlxParser.MAX_LINES || source.parts.size > MlxParser.MAX_LINES ||
                source.agents.size > MlxParser.MAX_LINES
            ) {
                return null
            }
            var words = 0
            for (line in source.lines) {
                words += line.words.size + line.backgroundWords.size + line.romanizedWords.size
                if (line.backgroundWords.isEmpty() && !line.backgroundText.isNullOrBlank()) words++
                if (words > MlxParser.MAX_WORD_MARKERS) return null
                val chars =
                    line.text.length.toLong() + line.backgroundText.orEmpty().length +
                        line.romanizedText.orEmpty().length + line.translatedText.orEmpty().length +
                        line.words.sumOf { it.text.length.toLong() } + line.backgroundWords.sumOf { it.text.length.toLong() } +
                        line.romanizedWords.sumOf { it.text.length.toLong() }
                if (chars > MlxParser.MAX_LINE_CHARS) return null
            }
            val parts =
                source.parts.map {
                    MlxSongPart(
                        name = it.name,
                        startMs = it.startMs ?: 0,
                        endMs = it.endMs,
                    )
                }
            val lineStarts =
                source.lines
                    .mapNotNull { it.startMs }
                    .distinct()
                    .sorted()
            val lines =
                source.lines.map { line ->
                    // Untimed TTML paragraphs can inherit the song's end without a line start.
                    val lineEndMs = line.endMs?.takeIf { line.startMs != null }
                    val backgroundWords = line.backgroundWords.map { it.timestamp(background = true) }.toMutableList()
                    if (backgroundWords.isEmpty() && !line.backgroundText.isNullOrBlank()) {
                        backgroundWords +=
                            WordTimestamp(
                                text = line.backgroundText,
                                startTime = (line.startMs ?: 0) / 1000.0,
                                endTime = (lineEndMs ?: line.startMs ?: 0) / 1000.0,
                                hasTrailingSpace = false,
                                isBackground = true,
                                isLineTimed = true,
                            )
                    }
                    val words = (line.words.map { it.timestamp() } + backgroundWords).takeIf { it.isNotEmpty() }
                    val (resolvedText, isBackground) = resolveLineContent(line, backgroundWords.isNotEmpty())
                    LyricsEntry(
                        time = line.startMs ?: 0,
                        text = resolvedText,
                        words = words,
                        agent = line.agent,
                        endTime =
                            lineEndMs ?: words?.maxOfOrNull { (it.endTime * 1000).toLong() } ?: line.startMs?.let { start ->
                                lineStarts.getOrNull(lineStarts.binarySearch(start) + 1)
                                    ?: source.song.durationMs?.takeIf { it > start }
                            },
                        isBackground = isBackground,
                        translatedText = line.translatedText,
                        romanizedText = line.romanizedText,
                        romanizedWords = line.romanizedWords.map { it.timestamp() }.takeIf { it.isNotEmpty() },
                        songPart = line.part?.let(parts::getOrNull)?.name,
                        backgroundText = line.backgroundText,
                        backgroundTranslatedText = line.backgroundTranslatedText,
                        translationLanguage = source.song.translationLanguage,
                    )
                }
            MlxDocument(
                meta =
                    MlxMeta(
                        version = source.version.toString(),
                        ignoreRetiming = source.ignoreRetiming,
                        lyricSource = source.source?.name,
                        lastFetched = source.source?.lastFetched,
                        provider = source.provider,
                        subprovider = source.subprovider,
                        sourceFormat = source.sourceFormat,
                        syncType = source.syncType,
                        sourceId = source.source?.id,
                        curator = source.source?.curator,
                        lyricsCurator = source.source?.lyricsCurator,
                        lyricsCuratorId = source.source?.lyricsCuratorId,
                        copyright = source.source?.copyright,
                    ),
                song =
                    MlxSong(
                        title = source.song.title,
                        artist = source.song.artist,
                        youtubeId = source.song.youtubeId,
                        songwriters = source.song.songwriters,
                        album = source.song.album,
                        durationMs = source.song.durationMs,
                        isrc = source.song.isrc,
                        platformId = source.song.platformId,
                        language = source.song.language,
                        romanizationLanguage = source.song.romanizationLanguage,
                        translationLanguage = source.song.translationLanguage,
                    ),
                agents =
                    source.agents.mapValues { (id, agent) ->
                        AgentInfo(id, AgentType.fromString(agent.type), agent.name, agent.color)
                    },
                lines = lines,
                songParts = parts,
                colors = source.colors,
            )
        }.getOrNull()

    internal fun withTranslations(
        text: String,
        translations: List<String?>,
    ): String {
        val document = json.parseToJsonElement(text).jsonObject
        val lines =
            document.getValue("lines").jsonArray.mapIndexed { index, line ->
                translations[index]?.let { translation ->
                    JsonObject(line.jsonObject + ("translatedText" to JsonPrimitive(translation)))
                } ?: line
            }
        return json.encodeToString(JsonObject(document + ("lines" to JsonArray(lines))))
    }

    private val WHITESPACE_REGEX = Regex("""\s+""")
    private val TRAILING_CLAUSE_PUNCTUATION = setOf(',', ';', '-', '–', '—', '/', '&')

    private fun resolveLineContent(
        line: JsonLine,
        hasBackgroundWords: Boolean,
    ): Pair<String, Boolean> {
        val rawText = line.text
        val foregroundWordsText = line.words.joinToString("") { it.text }.trim()
        val backgroundCandidates =
            listOfNotNull(
                line.backgroundText?.trim()?.takeIf { it.isNotEmpty() },
                line.backgroundWords
                    .joinToString("") { it.text }
                    .trim()
                    .takeIf { it.isNotEmpty() },
            ).distinct()

        if (rawText.isBlank()) {
            val fallback = foregroundWordsText.ifBlank { backgroundCandidates.firstOrNull().orEmpty() }
            return fallback to (line.background || (line.words.isEmpty() && hasBackgroundWords))
        }

        if (line.background || backgroundCandidates.isEmpty()) {
            return rawText to line.background
        }

        if (line.words.isNotEmpty()) {
            val cleaned =
                if (rawText.collapseWhitespace() == foregroundWordsText.collapseWhitespace() ||
                    rawText.withoutWhitespace() == foregroundWordsText.withoutWhitespace()
                ) {
                    rawText
                } else {
                    stripBackgroundWithWords(rawText, foregroundWordsText, backgroundCandidates) ?: rawText
                }
            return cleaned to false
        }

        val trimmedRaw = rawText.trim()
        if (hasBalancedOuterParens(trimmedRaw)) {
            val innerNormalized = normalizeBgComparison(trimmedRaw)
            if (backgroundCandidates.any { normalizeBgComparison(it) == innerNormalized }) {
                return rawText to true
            }
        }
        return (stripBackgroundFromLineText(rawText, backgroundCandidates) ?: rawText) to false
    }

    private fun stripBackgroundWithWords(
        rawText: String,
        foregroundWordsText: String,
        backgroundCandidates: List<String>,
    ): String? {
        val targetNoWs = foregroundWordsText.withoutWhitespace()
        val ordered = backgroundCandidates.sortedByDescending { it.length }
        var current = rawText
        var changed = false

        for (candidate in ordered) {
            for ((regex, isDelimited) in backgroundPatterns(candidate)) {
                val updated = stripMatchingSegment(current, regex, isDelimited, targetNoWs)
                if (updated != null) {
                    current = updated
                    changed = true
                    if (current.withoutWhitespace() == targetNoWs) return current
                }
            }
        }

        if (changed && current.isNotBlank() && current.withoutWhitespace().contains(targetNoWs)) {
            return current
        }

        if (foregroundWordsText.isNotBlank() && remainderMatchesBackground(rawText, foregroundWordsText, ordered)) {
            return foregroundWordsText
        }
        return null
    }

    private fun stripMatchingSegment(
        text: String,
        regex: Regex,
        isDelimited: Boolean,
        targetNoWs: String,
    ): String? {
        val matches = regex.findAll(text).toList()
        if (matches.isEmpty()) return null

        for (match in matches.asReversed()) {
            if (!isDelimited && !hasWordBoundaryAround(text, match.range)) continue
            val candidate = removeRangeAndNormalizeGap(text, match.range)
            if (candidate.isNotBlank() && candidate.withoutWhitespace() == targetNoWs) {
                return candidate
            }
        }

        if (matches.size > 1) {
            val bounded = matches.filter { isDelimited || hasWordBoundaryAround(text, it.range) }
            if (bounded.size > 1) {
                var remaining = text
                for (match in bounded.asReversed()) {
                    remaining = removeRangeAndNormalizeGap(remaining, match.range)
                }
                if (remaining.isNotBlank() && remaining.withoutWhitespace() == targetNoWs) {
                    return remaining
                }
            }
        }

        val trimmedEndLast = text.trimEnd().lastIndex
        val trimmedStartFirst = text.indexOfFirst { !it.isWhitespace() }
        val boundaryMatch =
            matches.lastOrNull { it.range.last == trimmedEndLast }
                ?: matches.firstOrNull { it.range.first == trimmedStartFirst }
        if (boundaryMatch != null && (isDelimited || hasWordBoundaryAround(text, boundaryMatch.range))) {
            val candidate = removeRangeAndNormalizeGap(text, boundaryMatch.range)
            if (candidate.isNotBlank() && candidate.withoutWhitespace().contains(targetNoWs)) {
                return candidate
            }
        }
        return null
    }

    private fun hasWordBoundaryAround(
        text: String,
        range: IntRange,
    ): Boolean {
        val beforeOk = range.first == 0 || text[range.first - 1].isWhitespace()
        val afterOk = range.last == text.lastIndex || text[range.last + 1].isWhitespace()
        return beforeOk && afterOk
    }

    private fun removeRangeAndNormalizeGap(
        text: String,
        range: IntRange,
    ): String {
        val before = text.substring(0, range.first).trimEnd()
        val after = text.substring(range.last + 1).trimStart()
        return when {
            before.isEmpty() -> after
            after.isEmpty() -> before
            else -> "$before $after"
        }
    }

    private fun remainderMatchesBackground(
        rawText: String,
        foregroundWordsText: String,
        backgroundCandidates: List<String>,
    ): Boolean {
        val rawNoWs = rawText.withoutWhitespace()
        val wordsNoWs = foregroundWordsText.withoutWhitespace()
        val remainder =
            when {
                rawNoWs.startsWith(wordsNoWs) -> rawNoWs.substring(wordsNoWs.length)
                rawNoWs.endsWith(wordsNoWs) -> rawNoWs.substring(0, rawNoWs.length - wordsNoWs.length)
                else -> return false
            }
        if (remainder.isEmpty()) return false
        val normalizedRemainder = unwrapOuterParens(remainder).lowercase()
        val joinedNormalized =
            backgroundCandidates
                .joinToString("")
                .withoutWhitespace()
                .let(::unwrapOuterParens)
                .lowercase()
        return backgroundCandidates.any { unwrapOuterParens(it).withoutWhitespace().lowercase() == normalizedRemainder } ||
            joinedNormalized == normalizedRemainder
    }

    private fun stripBackgroundFromLineText(
        rawText: String,
        backgroundCandidates: List<String>,
    ): String? {
        val trimmed = rawText.trim()
        for (candidate in backgroundCandidates.sortedByDescending { it.length }) {
            for ((regex, isDelimited) in backgroundPatterns(candidate)) {
                stripBoundaryMatch(
                    trimmed,
                    regex,
                    requireTrailingWs = !isDelimited && !candidate.startsWith('('),
                    requireLeadingWs = !isDelimited && !candidate.endsWith(')'),
                )?.let { return it }
            }
        }
        return null
    }

    private fun stripBoundaryMatch(
        text: String,
        regex: Regex,
        requireTrailingWs: Boolean,
        requireLeadingWs: Boolean,
    ): String? {
        val matches = regex.findAll(text).toList()
        val trailing = matches.lastOrNull { it.range.last == text.lastIndex }
        if (trailing != null && trailing.range.first > 0) {
            val before = text.substring(0, trailing.range.first)
            val hasWsBoundary = before.last().isWhitespace()
            val trimmedBefore = before.trimEnd()
            if (trimmedBefore.isNotEmpty() &&
                (!requireTrailingWs || (hasWsBoundary && trimmedBefore.last() !in TRAILING_CLAUSE_PUNCTUATION))
            ) {
                return trimmedBefore
            }
        }

        val leading = matches.firstOrNull { it.range.first == 0 }
        if (leading != null && leading.range.last < text.lastIndex) {
            val after = text.substring(leading.range.last + 1)
            val hasWsBoundary = after.first().isWhitespace()
            val trimmedAfter = after.trimStart()
            if (trimmedAfter.isNotEmpty() &&
                (!requireLeadingWs || (hasWsBoundary && trimmedAfter.first() !in TRAILING_CLAUSE_PUNCTUATION))
            ) {
                return trimmedAfter
            }
        }
        return null
    }

    private fun backgroundPatterns(candidate: String): List<Pair<Regex, Boolean>> =
        buildList {
            val inner = unwrapOuterParens(candidate)
            if (inner.isNotEmpty()) {
                add(Regex("""\(\s*${whitespaceFlexiblePattern(inner)}\s*\)""", RegexOption.IGNORE_CASE) to true)
            }
            if (!hasBalancedOuterParens(candidate)) {
                add(Regex(whitespaceFlexiblePattern(candidate), RegexOption.IGNORE_CASE) to false)
            }
        }

    private fun whitespaceFlexiblePattern(text: String): String =
        text
            .trim()
            .split(WHITESPACE_REGEX)
            .filter { it.isNotEmpty() }
            .joinToString("""\s+""") { Regex.escape(it) }

    private fun hasBalancedOuterParens(text: String): Boolean {
        if (text.length < 2 || text.first() != '(' || text.last() != ')') return false
        var depth = 0
        for (index in 1 until text.lastIndex) {
            when (text[index]) {
                '(' -> depth++
                ')' -> if (--depth < 0) return false
            }
        }
        return depth == 0
    }

    private fun unwrapOuterParens(text: String): String {
        val trimmed = text.trim()
        return if (hasBalancedOuterParens(trimmed)) trimmed.substring(1, trimmed.lastIndex).trim() else trimmed
    }

    private fun normalizeBgComparison(text: String): String = unwrapOuterParens(text).collapseWhitespace().lowercase()

    private fun String.collapseWhitespace(): String = trim().replace(WHITESPACE_REGEX, " ")

    private fun String.withoutWhitespace(): String = filterNot(Char::isWhitespace)

    private fun JsonWord.timestamp(background: Boolean = false): WordTimestamp =
        WordTimestamp(
            text = text.removeSuffix(" "),
            startTime = startMs / 1000.0,
            endTime = endMs / 1000.0,
            hasTrailingSpace = text.endsWith(' '),
            isBackground = background,
            isLineTimed = isLineTimed,
        )
}

@Serializable
private data class JsonMlx(
    val version: Int,
    val ignoreRetiming: Boolean = false,
    val provider: String? = null,
    val subprovider: String? = null,
    val sourceFormat: String? = null,
    val syncType: String? = null,
    val source: JsonSource? = null,
    val song: JsonSong = JsonSong(),
    val colors: MlxColors? = null,
    val agents: Map<String, JsonAgent> = emptyMap(),
    val parts: List<JsonPart> = emptyList(),
    val lines: List<JsonLine> = emptyList(),
)

@Serializable
private data class JsonSource(
    val name: String? = null,
    val id: String? = null,
    val curator: String? = null,
    val lyricsCurator: String? = null,
    val lyricsCuratorId: String? = null,
    val copyright: String? = null,
    val lastFetched: String? = null,
)

@Serializable
private data class JsonSong(
    val title: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val durationMs: Long? = null,
    val youtubeId: String? = null,
    val isrc: String? = null,
    val platformId: String? = null,
    val language: String? = null,
    val songwriters: List<String> = emptyList(),
    val romanizationLanguage: String? = null,
    val translationLanguage: String? = null,
)

@Serializable
private data class JsonAgent(
    val type: String = "person",
    val name: String? = null,
    val color: String? = null,
)

@Serializable
private data class JsonPart(
    val name: String,
    val startMs: Long? = null,
    val endMs: Long? = null,
)

@Serializable
private data class JsonLine(
    val startMs: Long? = null,
    val endMs: Long? = null,
    val text: String = "",
    val background: Boolean = false,
    val agent: String? = null,
    val part: Int? = null,
    val words: List<JsonWord> = emptyList(),
    val backgroundWords: List<JsonWord> = emptyList(),
    val backgroundText: String? = null,
    val backgroundTranslatedText: String? = null,
    val romanizedText: String? = null,
    val romanizedWords: List<JsonWord> = emptyList(),
    val translatedText: String? = null,
)

@Serializable
private data class JsonWord(
    val text: String,
    val isLineTimed: Boolean = false,
    val startMs: Long,
    val endMs: Long,
)
