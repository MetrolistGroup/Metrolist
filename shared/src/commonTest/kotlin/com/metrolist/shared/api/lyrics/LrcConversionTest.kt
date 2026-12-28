package com.metrolist.shared.api.lyrics

import com.metrolist.shared.model.LyricsEntry
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull

class LrcConversionTest {
    @Test
    fun enhancedLrcRetainsWordTimingThroughMlxConversion() {
        val mlx = assertNotNull(lrcToMlx("[00:01.000]<00:01.000>Hello <00:01.500>world<00:02.000>", null, null))
        val line = LyricsUtils.parseLyrics(mlx).single()
        assertEquals("Hello world", line.text)
        assertEquals(listOf(1.0, 1.5), line.words?.map { it.startTime })
        assertEquals(listOf(1.5, 2.0), line.words?.map { it.endTime })
    }

    @Test
    fun expandsWholeSecondAndRepeatedTimestampsInTimeOrder() {
        val mlx = assertNotNull(lrcToMlx("[ar:Artist]\n[00:12][00:03.5]Repeat\n[00:04.25]Next\n[01:00.123]Last", null, null))
        val lines = LyricsUtils.parseLyrics(mlx)
        assertEquals(listOf(3500L, 4250L, 12000L, 60123L), lines.map { it.time })
        assertEquals(listOf("Repeat", "Next", "Repeat", "Last"), lines.map { it.text })
    }

    @Test
    fun positiveOffsetMakesLyricsAppearSooner() {
        fun line(offset: String): LyricsEntry {
            val lrc = "[offset:$offset]\n[00:10.000]<00:10.000>Hello <00:10.500>world<00:11.000>"
            return LyricsUtils.parseLyrics(assertNotNull(lrcToMlx(lrc, null, null))).single()
        }

        val sooner = line("+500")
        assertEquals(9_500L, sooner.time)
        assertEquals(listOf(9.5, 10.0), sooner.words?.map { it.startTime })
        assertEquals(listOf(10.0, 10.5), sooner.words?.map { it.endTime })
        val later = line("-500")
        assertEquals(10_500L, later.time)
        assertEquals(listOf(10.5, 11.0), later.words?.map { it.startTime })
        assertEquals(listOf(11.0, 11.5), later.words?.map { it.endTime })
    }
}
