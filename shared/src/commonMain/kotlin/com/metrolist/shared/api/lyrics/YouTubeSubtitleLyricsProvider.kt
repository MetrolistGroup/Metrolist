/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.api.lyrics

import com.metrolist.shared.state.GlobalYouTube
import com.metrolist.shared.utils.WHITESPACE_REGEX
import com.metrolist.shared.utils.runCatchingCancellable
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class YouTubeSubtitleLyricsProvider(
    private val youtubeLyricsApi: YouTubeLyricsApi,
) {
    val name: String = "YouTube Subtitle"

    suspend fun getLyrics(videoId: String): Result<String> =
        runCatchingCancellable {
            getLyricsOrNull(videoId) ?: error("No transcript lyrics returned")
        }

    internal suspend fun getLyricsOrNull(videoId: String): String? {
        val captions = runCatchingCancellable { getCaptionTrackLyrics(videoId) }
        captions.getOrNull()?.let { return it }
        val transcript = runCatchingCancellable { getInnertubeTranscriptLyrics(videoId) }
        transcript.getOrNull()?.let { return it }
        captions.exceptionOrNull()?.let { throw it }
        transcript.exceptionOrNull()?.let { throw it }
        return null
    }

    suspend fun getAllTranscriptCueTracks(videoId: String): List<List<YouTubeTranscriptCue>> {
        val tracks = mutableListOf<List<YouTubeTranscriptCue>>()

        val captionTracks =
            runCatchingCancellable {
                val playerResponse = youtubeLyricsApi.player(videoId)
                playerResponse["captions"]
                    ?.jsonObject
                    ?.get("playerCaptionsTracklistRenderer")
                    ?.jsonObject
                    ?.get("captionTracks")
                    ?.jsonArray
                    .orEmpty()
            }.getOrNull()
                .orEmpty()

        val sortedTracks =
            captionTracks
                .take(MAX_ADVERTISED_TRACKS)
                .sortedBy { trackElement ->
                    val trackObj = trackElement.jsonObject
                    val kind = trackObj["kind"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val vssId = trackObj["vssId"]?.jsonPrimitive?.contentOrNull.orEmpty()
                    val isAsr = kind.equals("asr", ignoreCase = true) || vssId.startsWith("a.", ignoreCase = true)
                    if (isAsr) 1 else 0
                }.take(MAX_CAPTION_TRACKS)

        // Reserve only the space the default transcript needs, but keep it last in scoring order.
        val defaultCues =
            runCatchingCancellable { youtubeLyricsApi.transcript(videoId) }
                .getOrNull()
                .orEmpty()
                .asSequence()
                .filter { it.text.length <= MAX_CUE_TEXT_LENGTH }
                .take(MAX_RETIMING_INPUTS)
                .toList()
        var remaining = MAX_TOTAL_CUES - defaultCues.size
        for (trackElement in sortedTracks) {
            if (remaining == 0) break
            val trackObj = trackElement.jsonObject
            val baseUrl = trackObj["baseUrl"]?.jsonPrimitive?.contentOrNull ?: continue
            val cues = runCatchingCancellable { parseCaptionTrackUrl(baseUrl, maxEvents = MAX_RETIMING_INPUTS) }.getOrNull()
            if (!cues.isNullOrEmpty()) {
                val candidate = cues.take(remaining)
                tracks.add(candidate)
                remaining -= candidate.size
            }
        }
        if (defaultCues.isNotEmpty()) tracks.add(defaultCues)

        return tracks
    }

    private suspend fun parseCaptionTrackUrl(
        baseUrl: String,
        maxEvents: Int = Int.MAX_VALUE,
    ): List<YouTubeTranscriptCue>? =
        runCatchingCancellable {
            val captionUrl =
                if (Regex("[?&]fmt=").containsMatchIn(baseUrl)) {
                    baseUrl.replace(Regex("([?&])fmt=[^&]*"), "$1fmt=json3")
                } else {
                    "$baseUrl&fmt=json3"
                }
            val captions = youtubeLyricsApi.getText(captionUrl)
            val response =
                Json
                    .parseToJsonElement(captions)
                    .jsonObject
            val events = response["events"]?.jsonArray.orEmpty()
            var totalTextLength = 0
            var totalWords = 0
            buildList {
                for ((index, event) in events.withIndex()) {
                    if (index >= maxEvents || size >= MAX_CUES_PER_TRACK) break
                    val obj = event.jsonObject
                    val startMs = obj["tStartMs"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: continue
                    val durationMs = obj["dDurationMs"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L
                    val segs = obj["segs"]?.jsonArray
                    if (segs.isNullOrEmpty() || segs.size > MAX_SEGMENTS_PER_CUE) continue

                    val hasWordOffsets =
                        segs.size > 1 &&
                            segs.any {
                                (
                                    it.jsonObject["tOffsetMs"]
                                        ?.jsonPrimitive
                                        ?.contentOrNull
                                        ?.toLongOrNull() ?: 0L
                                ) > 0L
                            }

                    var words = if (hasWordOffsets) mutableListOf<YouTubeTranscriptWord>() else null
                    val textBuilder = StringBuilder()
                    var cueTooLarge = false

                    for (segElement in segs) {
                        val segObj = segElement.jsonObject
                        val segUtf8 = segObj["utf8"]?.jsonPrimitive?.contentOrNull.orEmpty()
                        if (textBuilder.length + segUtf8.length > MAX_CUE_TEXT_LENGTH ||
                            totalTextLength + textBuilder.length + segUtf8.length > MAX_TEXT_CHARS_PER_TRACK
                        ) {
                            cueTooLarge = true
                            break
                        }
                        textBuilder.append(segUtf8)

                        val cueWords = words
                        if (cueWords != null) {
                            val tOffsetMs = segObj["tOffsetMs"]?.jsonPrimitive?.contentOrNull?.toLongOrNull() ?: 0L
                            val wordStartMs = startMs + tOffsetMs
                            val cleanSeg = segUtf8.replace('\n', ' ').trim()
                            if (cleanSeg.isNotBlank() && cleanSeg != "♪" && cleanSeg != "♫") {
                                val splitWords = cleanSeg.split(WHITESPACE_REGEX).filter { it.isNotBlank() }
                                if (splitWords.isNotEmpty()) {
                                    val remainingWords =
                                        minOf(MAX_WORDS_PER_CUE - cueWords.size, MAX_WORDS_PER_TRACK - totalWords)
                                    if (remainingWords < splitWords.size) {
                                        // Fall back to line-synced text instead of truncating a cue mid-sentence.
                                        totalWords -= cueWords.size
                                        words = null
                                    } else {
                                        splitWords.forEach { w ->
                                            cueWords.add(
                                                YouTubeTranscriptWord(
                                                    text = w,
                                                    startMs = wordStartMs,
                                                    durationMs = 0L,
                                                ),
                                            )
                                            totalWords++
                                        }
                                    }
                                }
                            }
                        }
                    }
                    if (cueTooLarge) continue

                    val text =
                        textBuilder
                            .toString()
                            .replace('\n', ' ')
                            .trim('♪')
                            .trim()
                            .takeIf { it.isNotBlank() }
                            ?: continue

                    totalTextLength += text.length
                    add(
                        YouTubeTranscriptCue(
                            text = text,
                            startMs = startMs,
                            durationMs = durationMs,
                            words = words?.takeIf { it.isNotEmpty() },
                        ),
                    )
                }
            }
        }.getOrThrow()

    private companion object {
        const val MAX_ADVERTISED_TRACKS = 64
        const val MAX_CAPTION_TRACKS = 8
        const val MAX_CUES_PER_TRACK = 20_000
        // Retiming uses the original raw event prefix so separators cannot expand alignment work.
        const val MAX_RETIMING_INPUTS = 5_000
        const val MAX_TOTAL_CUES = 20_000
        const val MAX_SEGMENTS_PER_CUE = 256
        const val MAX_WORDS_PER_CUE = 512
        const val MAX_WORDS_PER_TRACK = 50_000
        const val MAX_CUE_TEXT_LENGTH = 4_096
        const val MAX_TEXT_CHARS_PER_TRACK = 1024 * 1024
    }

    private suspend fun getInnertubeTranscriptLyrics(videoId: String): String? =
        runCatchingCancellable {
            val cues = youtubeLyricsApi.transcript(videoId)
            buildMlxFromCues(videoId, cues)
        }.getOrThrow()

    private suspend fun getCaptionTrackLyrics(videoId: String): String? =
        runCatchingCancellable {
            val playerResponse = youtubeLyricsApi.player(videoId)
            val captionTracks =
                playerResponse["captions"]
                    ?.jsonObject
                    ?.get("playerCaptionsTracklistRenderer")
                    ?.jsonObject
                    ?.get("captionTracks")
                    ?.jsonArray
                    .orEmpty()
            val preferredLang = GlobalYouTube.contentLocale.hl
            val primaryLang = preferredLang.substringBefore('-').takeIf(String::isNotBlank)
            val track =
                captionTracks.firstOrNull { track ->
                    track.jsonObject["languageCode"]
                        ?.jsonPrimitive
                        ?.contentOrNull
                        ?.equals(preferredLang, ignoreCase = true) == true &&
                        track.jsonObject["kind"]?.jsonPrimitive?.contentOrNull != "asr"
                } ?: captionTracks.firstOrNull { track ->
                    track.jsonObject["languageCode"]
                        ?.jsonPrimitive
                        ?.contentOrNull
                        ?.substringBefore('-')
                        ?.equals(primaryLang, ignoreCase = true) == true &&
                        track.jsonObject["kind"]?.jsonPrimitive?.contentOrNull != "asr"
                } ?: captionTracks.firstOrNull { track ->
                    track.jsonObject["kind"]?.jsonPrimitive?.contentOrNull != "asr"
                } ?: captionTracks.firstOrNull { track ->
                    track.jsonObject["languageCode"]
                        ?.jsonPrimitive
                        ?.contentOrNull
                        ?.equals(preferredLang, ignoreCase = true) == true
                } ?: captionTracks.firstOrNull { track ->
                    track.jsonObject["languageCode"]
                        ?.jsonPrimitive
                        ?.contentOrNull
                        ?.substringBefore('-')
                        ?.equals(primaryLang, ignoreCase = true) == true
                } ?: captionTracks.firstOrNull()

            val baseUrl =
                track
                    ?.jsonObject
                    ?.get("baseUrl")
                    ?.jsonPrimitive
                    ?.contentOrNull ?: return@runCatchingCancellable null

            val cues = parseCaptionTrackUrl(baseUrl) ?: return@runCatchingCancellable null
            buildMlxFromCues(videoId, cues)
        }.getOrThrow()

    private fun buildMlxFromCues(
        videoId: String,
        cues: List<YouTubeTranscriptCue>,
    ): String? {
        val builder =
            MlxBuilder()
                .meta(source = name)
                .song(youtubeId = videoId)
        var hasLyrics = false
        var totalTextLength = 0
        for (cue in cues.take(MAX_CUES_PER_TRACK)) {
            if (cue.text.length > MAX_CUE_TEXT_LENGTH) continue
            if (totalTextLength + cue.text.length > MAX_TEXT_CHARS_PER_TRACK) break
            val cueEndMs = (cue.startMs + cue.durationMs).coerceAtLeast(cue.startMs + 1L)
            val timedWords = cue.words?.takeIf { it.isNotEmpty() }?.toMlxWords(cue.startMs, cueEndMs)
            if (!timedWords.isNullOrEmpty()) {
                builder.line(startMs = cue.startMs, endMs = cueEndMs, words = timedWords)
            } else if (cue.durationMs > 0L) {
                builder.line(cue.startMs, cueEndMs, cue.text)
            } else {
                builder.line(cue.startMs, cue.text)
            }
            hasLyrics = true
            totalTextLength += cue.text.length
        }
        return builder.build().takeIf { hasLyrics }
    }

    private fun List<YouTubeTranscriptWord>.toMlxWords(
        cueStartMs: Long,
        cueEndMs: Long,
    ): List<MlxWord> {
        val words =
            flatMap { word ->
                word.text.trim().split(WHITESPACE_REGEX).filter(String::isNotBlank).map { text ->
                    text to word.startMs.coerceIn(cueStartMs, (cueEndMs - 1L).coerceAtLeast(cueStartMs))
                }
            }
        if (words.isEmpty()) return emptyList()

        return buildList(words.size) {
            var groupStartIndex = 0
            while (groupStartIndex < words.size) {
                val groupStartMs = words[groupStartIndex].second
                var groupEndIndex = groupStartIndex + 1
                while (groupEndIndex < words.size && words[groupEndIndex].second == groupStartMs) groupEndIndex++
                val nextGroupStartMs = words.getOrNull(groupEndIndex)?.second ?: cueEndMs
                val groupEndMs = nextGroupStartMs.coerceAtLeast(groupStartMs + 1L).coerceAtMost(cueEndMs)
                val groupSize = groupEndIndex - groupStartIndex
                val groupDurationMs = (groupEndMs - groupStartMs).coerceAtLeast(groupSize.toLong())

                for (index in groupStartIndex until groupEndIndex) {
                    val offset = index - groupStartIndex
                    val startMs = groupStartMs + groupDurationMs * offset / groupSize
                    val endMs = (groupStartMs + groupDurationMs * (offset + 1) / groupSize).coerceAtLeast(startMs + 1L)
                    add(
                        MlxWord(
                            text = words[index].first,
                            startMs = startMs,
                            endMs = endMs,
                            hasTrailingSpace = index < words.lastIndex,
                        ),
                    )
                }
                groupStartIndex = groupEndIndex
            }
        }
    }
}
