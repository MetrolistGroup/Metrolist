package com.metrolist.shared.api.lyrics

import com.metrolist.shared.model.LyricsTimingKind
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class MlxParserTest {
    @Test
    fun sparseLimusicRomanizationKeepsLongLyricsReadable() {
        val lines = (1..2499).joinToString(",") { """{"time_ms":${it * 1000},"text":"Line"}""" }
        val response =
            """
            {"video_id":"J42CQsVbEGU","lines":[
                $lines,{"time_ms":2500000,"text":"朝","romanized":"asa"}
            ]}
            """.trimIndent()
        val mlx = requireNotNull(limusicToMlx(response, "J42CQsVbEGU", "Song", "Artist", false))
        val parsed = MlxParser.parse(mlx).lines
        assertEquals(2500, parsed.size)
        assertEquals("asa", parsed.last().romanizedText)
    }

    @Test
    fun limusicKeepsSyllableTimingAndSeparatesBackingVocalsForTheExactVideo() {
        val response =
            """
            {
              "video_id":"J42CQsVbEGU","revision":2,"origin":"community","authors":["alex","sam"],
              "singers":{"v2":"Guest"},
              "lines":[
                {"time_ms":16977,"end_time_ms":18821,"agent":"v2","text":"Good morning Echo","words":[
                  {"text":"Good ","start_ms":16977,"end_ms":17194},
                  {"text":"morn","start_ms":17327,"end_ms":17577},
                  {"text":"ing","start_ms":17577,"end_ms":18821},
                  {"text":"Echo","start_ms":17113,"end_ms":17930,"bg":true}
                ]},
                {"time_ms":19600,"agent":"v2","text":"Next line"},
                {"time_ms":19600,"agent":"v1","text":"朝","romanized":"asa"},
                {"time_ms":101484,"end_time_ms":103997,"agent":"v1","text":"난 사탕을 Baby (Baby)","words":[
                  {"text":"난 ","start_ms":101484,"end_ms":101673},
                  {"text":"사탕을 ","start_ms":101673,"end_ms":102280},
                  {"text":"Baby ","start_ms":102847,"end_ms":103609},
                  {"text":"(Baby)","start_ms":103414,"end_ms":103997,"bg":true}
                ],"romanized":"nan sa tang eul Baby (Baby)","romanized_words":[
                  {"text":"nan ","start_ms":101484,"end_ms":101673},
                  {"text":"sa tang eul ","start_ms":101673,"end_ms":102280},
                  {"text":"Baby ","start_ms":102847,"end_ms":103609},
                  {"text":"(Baby)","start_ms":103414,"end_ms":103997,"bg":true}
                ]}
              ]
            }
            """.trimIndent()
        assertNull(limusicToMlx(response, "otherVideo1", "Song", "Artist", true))
        val mlx = requireNotNull(limusicToMlx(response, "J42CQsVbEGU", "Song", "Artist", true))
        val document = MlxParser.parse(mlx)
        assertTrue(document.meta.ignoreRetiming)
        assertEquals("alex, sam", document.meta.lyricsCurator)
        assertEquals("Guest", document.agents["v2"]?.name)
        val first = document.lines.first()
        assertEquals("v2", first.agent)
        assertEquals("Good morning", first.text)
        assertEquals("Echo", first.backgroundText)
        val words = requireNotNull(first.words)
        assertEquals(17.194, words.first().endTime)
        assertEquals(17.327, words[1].startTime)
        assertTrue(words.last().isBackground)
        assertEquals(19_600L, document.lines[2].time)
        assertEquals("v1", document.lines[2].agent)
        assertEquals(listOf(null, null, "asa", "nan sa tang eul Baby"), document.lines.map { it.romanizedText })
        val romanWords = requireNotNull(document.lines.last().romanizedWords)
        assertEquals(listOf("nan", "sa tang eul", "Baby", "(Baby)"), romanWords.map { it.text.trim() })
        assertEquals(101.673, romanWords[1].startTime)
        assertEquals(102.28, romanWords[1].endTime)
        assertTrue(romanWords.last().isBackground)
    }

    @Test
    fun rejectsKugouChineseTranslationInRomanizationWithoutChangingOtherFields() {
        for (translation in listOf("你好", "Hello 世界", "\uD840\uDC00", "\uFA11")) {
            val mlx =
                """
                {
                  "version":2,"provider":"LYPRIO","subprovider":"KUGOU","sourceFormat":"krc",
                  "song":{"title":"Song"},"agents":{"v1":{"type":"person"}},
                  "lines":[{
                    "startMs":1000,"endMs":2000,"text":"Hello","agent":"v1",
                    "words":[{"text":"Hello","startMs":1000,"endMs":2000}],
                    "backgroundText":"Echo","translatedText":"Bonjour",
                    "romanizedText":"$translation",
                    "romanizedWords":[{"text":"$translation","startMs":1000,"endMs":2000}]
                  }]
                }
                """.trimIndent()
            val unvalidated = requireNotNull(MlxJsonParser.parse(mlx))
            val expected = unvalidated.copy(lines = unvalidated.lines.map { it.copy(romanizedText = null, romanizedWords = null) })
            assertEquals(expected, MlxParser.parse(mlx))
            assertEquals(expected.lines, LyricsUtils.parseLyrics(mlx))
            assertEquals(expected, LyricsUtils.parseMlxDocument(mlx))
        }
    }

    @Test
    fun rejectsMalformedRomanizedWordsEvenWithoutMalformedLineText() {
        for (romanizedText in listOf("null", "\"Hello\"")) {
            val mlx =
                """
                {"version":2,"provider":"lyprio","subprovider":"kugou","lines":[{
                  "text":"Hello","romanizedText":$romanizedText,
                  "romanizedWords":[{"text":"你好","startMs":1000,"endMs":2000}]
                }]}
                """.trimIndent()
            val entry = MlxParser.parse(mlx).lines.single()
            assertNull(entry.romanizedText)
            assertNull(entry.romanizedWords)
        }
    }

    @Test
    fun preservesCorrectedKugouRomanizationAndOtherProviders() {
        val corrected =
            """
            {"version":2,"provider":"LYPRIO","subprovider":"KUGOU","lines":[
              {"text":"你好","romanizedText":"nǐ hǎo","translatedText":"Hello",
               "romanizedWords":[{"text":"nǐ hǎo","startMs":1000,"endMs":2000}]},
              {"text":"こんにちは","romanizedText":"konnichiwa","translatedText":"你好"},
              {"text":"Hello","translatedText":"你好"}
            ]}
            """.trimIndent()
        assertEquals(MlxJsonParser.parse(corrected), MlxParser.parse(corrected))
        for (metadata in listOf("\"provider\":\"OTHER\",\"subprovider\":\"KUGOU\",", "\"provider\":\"LYPRIO\",", "")) {
            val mlx = """{"version":2,$metadata"lines":[{"text":"Hello","romanizedText":"你好"}]}"""
            assertEquals(MlxJsonParser.parse(mlx), MlxParser.parse(mlx))
        }
    }

    @Test
    fun validatesLegacyKugouMlxRomanization() {
        val mlx =
            """
            [meta]
            provider=LYPRIO
            subprovider=KUGOU
            source_format=krc
            [lyrics]
            [00:01.000~00:02.000]<00:01.000>Hello<00:02.000>
            [00:02.000]こんにちは
            [romanLyrics]
            [00:01.000~00:02.000]<00:01.000>你好<00:02.000>
            [00:02.000]konnichiwa
            [translatedLyrics]
            [00:01.000]Bonjour
            [00:02.000]你好
            """.trimIndent()
        val document = MlxParser.parse(mlx)
        val original = MlxParser.parse(mlx.replace("provider=LYPRIO", "provider=OTHER"))
        assertEquals(original.lines[0].copy(romanizedText = null, romanizedWords = null), document.lines[0])
        assertEquals(original.lines[1], document.lines[1])
    }

    @Test
    fun jsonStructuralBudgetsRejectExcessLinesWordsAndLineText() {
        fun document(lines: String) = """{"version":2,"lines":[$lines]}"""
        val line = """{"text":"line"}"""
        val maxLines = MlxParser.MAX_LINES
        assertEquals(maxLines, MlxParser.parse(document(List(maxLines) { line }.joinToString(","))).lines.size)
        assertTrue(MlxParser.parse(document(List(maxLines + 1) { line }.joinToString(","))).lines.isEmpty())
        val word = """{"text":"x","startMs":0,"endMs":1}"""
        val wordsPerLine = 10_000
        val lineCount = MlxParser.MAX_WORD_MARKERS / wordsPerLine
        val words = List(wordsPerLine) { word }.joinToString(",")
        for (field in listOf("words", "backgroundWords", "romanizedWords")) {
            val wordLine = """{"$field":[$words]}"""
            val atBudget = List(lineCount) { wordLine }.joinToString(",")
            assertEquals(lineCount, MlxParser.parse(document(atBudget)).lines.size)
            val extraWord = """{"$field":[$word]}"""
            assertTrue(MlxParser.parse(document("$atBudget,$extraWord")).lines.isEmpty())
        }
        val mixedPerField = 10_000
        val mixedWords = List(mixedPerField) { word }.joinToString(",")
        val mixedLine =
            listOf("words", "backgroundWords", "romanizedWords").joinToString(",") { """{"$it":[$mixedWords]}""" }
        val extraMixed = """{"words":[${List(MlxParser.MAX_WORD_MARKERS % (mixedPerField * 3) + 1) { word }.joinToString(",")}]}"""
        val mixedGroups = MlxParser.MAX_WORD_MARKERS / (mixedPerField * 3)
        val mixedDoc = List(mixedGroups) { mixedLine }.joinToString(",") + "," + extraMixed
        assertTrue(MlxParser.parse(document(mixedDoc)).lines.isEmpty())
        val plainWordLine = """{"words":[$words]}"""
        val backgroundFallback = """{"backgroundText":"background","words":[$words]}"""
        val fallbackDoc = (List(lineCount - 1) { plainWordLine } + backgroundFallback).joinToString(",")
        assertTrue(MlxParser.parse(document(fallbackDoc)).lines.isEmpty())
        for (field in listOf("text", "backgroundText", "romanizedText", "translatedText")) {
            assertEquals(1, MlxParser.parse(document("""{"$field":"${"x".repeat(16384)}"}""")).lines.size)
            assertTrue(MlxParser.parse(document("""{"$field":"${"x".repeat(16385)}"}""")).lines.isEmpty())
        }
        val combined = """{"text":"${"x".repeat(10000)}","backgroundText":"${"x".repeat(10000)}"}"""
        assertTrue(MlxParser.parse(document(combined)).lines.isEmpty())
    }

    @Test
    fun longPodcastCaptionsIgnoreSeparatorEventsAndParsePastOldLineLimit() =
        runTest {
            val cueCount = 5_500
            val longSegment = "word ".repeat(512)
            val events =
                buildString {
                    append("""{"events":[""")
                    for (index in 0 until cueCount) {
                        if (index > 0) append(',')
                        val startMs = index * 1_000L
                        append("""{"tStartMs":$startMs,"dDurationMs":500,"segs":[{"utf8":"\n"}],"aAppend":1},""")
                        if (index == 0) {
                            append("""{"tStartMs":0,"dDurationMs":900,"segs":[""")
                            append("""{"utf8":"first "},{"utf8":"$longSegment","tOffsetMs":100},{"utf8":"last","tOffsetMs":800}]}""")
                        } else {
                            append("""{"tStartMs":$startMs,"dDurationMs":900,"segs":[{"utf8":"line $index"}]}""")
                        }
                    }
                    append("]}")
                }
            val playerJson =
                buildJsonObject {
                    put(
                        "captions",
                        buildJsonObject {
                            put(
                                "playerCaptionsTracklistRenderer",
                                buildJsonObject {
                                    put(
                                        "captionTracks",
                                        buildJsonArray {
                                            add(
                                                buildJsonObject {
                                                    put("baseUrl", "https://www.youtube.com/api/timedtext?v=test")
                                                    put("languageCode", "en")
                                                },
                                            )
                                        },
                                    )
                                },
                            )
                        },
                    )
                }
            val api =
                object : YouTubeLyricsApi {
                    override suspend fun watchNext(videoId: String): JsonObject = JsonObject(emptyMap())

                    override suspend fun browse(browseId: String): JsonObject = JsonObject(emptyMap())

                    override suspend fun player(videoId: String): JsonObject = playerJson

                    override suspend fun transcript(videoId: String): List<YouTubeTranscriptCue> = emptyList()

                    override suspend fun getText(url: String): String = events
                }
            val mlx = requireNotNull(YouTubeSubtitleLyricsProvider(api).getLyricsOrNull("podcast1234"))
            val parsed = MlxParser.parse(mlx).lines
            assertEquals(cueCount, parsed.size)
            assertEquals("first ${longSegment}last", parsed.first().text)
            assertTrue(parsed.first().words.isNullOrEmpty())
            assertEquals("line ${cueCount - 1}", parsed.last().text)
            assertEquals((cueCount - 1) * 1_000L, parsed.last().time)
        }

    @Test
    fun duplicateTimestampsMatchAuxiliaryLinesByOccurrence() {
        val document =
            MlxParser.parse(
                """
                [meta]
                [lyrics]
                [00:01.000]First
                [00:01.000]Second
                [romanlyrics]
                [00:01.000]Roman first
                [00:01.000]Roman second
                [translatedlyrics]
                [00:01.000]Translation first
                [00:01.000]Translation second
                """.trimIndent(),
            )
        assertEquals(listOf("Roman first", "Roman second"), document.lines.map { it.romanizedText })
        assertEquals(listOf("Translation first", "Translation second"), document.lines.map { it.translatedText })
    }

    @Test
    fun jsonDocumentLimitMatchesDownloadLimit() {
        val mlx = """{"version":2,"lines":[{"startMs":1000,"endMs":2000,"text":"Line"}]}""".padEnd(8 * 1024 * 1024)

        assertTrue(MlxParser.isMlxFormat(mlx))
        assertEquals(
            "Line",
            MlxParser
                .parse(mlx)
                .lines
                .single()
                .text,
        )
        assertFalse(MlxParser.isMlxFormat(mlx + " "))
        assertTrue(MlxParser.parse(mlx + " ").lines.isEmpty())
    }

    @Test
    fun parsesTextDocumentsAboveOldLimit() {
        val mlx = "[meta]\n[lyrics]\n" + ("[00:01.000]" + "x".repeat(1_000) + "\n").repeat(600)

        assertTrue(mlx.length > 512 * 1024)
        assertTrue(MlxParser.isMlxFormat(mlx))
        assertEquals(600, MlxParser.parse(mlx).lines.size)
    }

    @Test
    fun formatValidationRejectsDocumentsWithoutUsableParsedLyrics() {
        val documents =
            listOf(
                """{"version":2,"lines":[{}]}""",
                """{"version":1,"lines":[{"text":"Line"}]}""",
                "[meta]\n[lyrics]\n",
                "[meta]\n[lyrics]\n" + "x".repeat(16 * 1024 + 1),
            )

        for (mlx in documents) {
            assertFalse(MlxParser.isMlxFormat(mlx))
        }
    }

    @Test
    fun derivesVisibleTextFromBackgroundContentWhenForegroundIsAbsent() {
        val lines =
            """
            [
              {"background":true,"backgroundText":"Echo"},
              {"background":true,"backgroundWords":[{"text":"Echo ","startMs":1000,"endMs":1500},{"text":"again","startMs":1500,"endMs":2000}]},
              {"text":"Lead","backgroundText":"Echo"},
              {"words":[{"text":"Lead","startMs":1000,"endMs":2000}],"backgroundText":"Echo"},
              {"backgroundText":"Unmarked echo"}
            ]
            """.trimIndent()
        val mlx = """{"version":2,"lines":$lines}"""

        assertTrue(MlxParser.isMlxFormat(mlx))
        assertEquals(listOf("Echo", "Echo again", "Lead", "Lead", "Unmarked echo"), MlxParser.parse(mlx).lines.map { it.text })
        assertTrue(
            MlxParser
                .parse(mlx)
                .lines
                .last()
                .isBackground,
        )
    }

    @Test
    fun untimedBackgroundTextDoesNotCountAsWordTiming() {
        for (foreground in listOf("", "Lead")) {
            val mlx =
                """{"version":2,"lines":[{"startMs":1000,"endMs":2000,"text":"$foreground","backgroundText":"Echo"}]}"""
            val lines = MlxParser.parse(mlx).lines
            val backgroundWord =
                lines
                    .single()
                    .words
                    .orEmpty()
                    .single()

            assertEquals("Echo", backgroundWord.text)
            assertEquals(1.0, backgroundWord.startTime)
            assertEquals(2.0, backgroundWord.endTime)
            assertTrue(backgroundWord.isBackground)
            assertTrue(backgroundWord.isLineTimed)
            assertEquals(LyricsTimingKind.LINE_SYNCED, lyricsTimingKind(lines))
        }

        val timedBackground =
            """{"version":2,"lines":[{"startMs":1000,"endMs":2000,"backgroundWords":[{"text":"Echo","startMs":1000,"endMs":2000}]}]}"""
        assertEquals(LyricsTimingKind.WORD_SYNCED, lyricsTimingKind(MlxParser.parse(timedBackground).lines))
    }

    @Test
    fun backgroundRowsKeepPrimaryAndNestedWordGroupsSeparate() {
        val document =
            MlxParser.parse(
                """
                [meta]
                [lyrics]
                [00:01.000~00:02.000]{bg}<00:01.000>你好<00:02.000> [bg:<00:01.000>Oh<00:02.000>]
                [romanlyrics]
                [00:01.000~00:02.000]<00:01.000>ni hao<00:02.000>
                """.trimIndent(),
            )
        val entry = document.lines.single()
        assertTrue(entry.isBackground)
        assertEquals(listOf(false, true), entry.words.orEmpty().map { it.isBackground })
        assertEquals(
            "Oh",
            entry.words
                .orEmpty()
                .last()
                .text,
        )
        assertTrue(entry.romanizedWords.orEmpty().none { it.isBackground })
    }
}
