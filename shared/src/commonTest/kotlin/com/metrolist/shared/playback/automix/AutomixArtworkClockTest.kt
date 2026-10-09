package com.metrolist.shared.playback.automix

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AutomixArtworkClockTest {
    @Test
    fun pausingDoesNotRewindAnExtrapolatedPreparationOrFadeBoundary() {
        for (boundaryMs in listOf(27_400L, 30_000L, 44_000L)) {
            val sampleMs = boundaryMs - 50L
            val clock = AutomixArtworkClock(sampleMs)
            assertEquals(sampleMs.toFloat(), clock.positionAt(sampleMs, true, 1f, nanos(0L)))
            val crossedBoundary = clock.positionAt(sampleMs, true, 1f, nanos(80L))
            assertTrue(crossedBoundary > boundaryMs)

            assertEquals(crossedBoundary, clock.positionAt(sampleMs, false, 1f, nanos(90L)))
            assertEquals(crossedBoundary, clock.positionAt(sampleMs, false, 1f, nanos(5_000L)))
        }
    }

    @Test
    fun resumingDoesNotIncludePausedTimeOrRewindToAnOlderSample() {
        val clock = AutomixArtworkClock(10_000L)
        clock.positionAt(10_000L, true, 1f, nanos(0L))
        val beforePause = clock.positionAt(10_000L, true, 1f, nanos(80L))
        clock.positionAt(10_000L, false, 1f, nanos(90L))

        assertEquals(beforePause, clock.positionAt(10_000L, true, 1f, nanos(5_000L)))
        assertEquals(beforePause, clock.positionAt(10_000L, true, 1f, nanos(5_016L)))
        val advancing = clock.positionAt(10_100L, true, 1f, nanos(5_100L))
        assertTrue(advancing > beforePause)
        assertTrue(advancing <= 10_100f)
    }

    @Test
    fun ordinarySampleJitterCannotReverseTheArtworkClock() {
        val clock = AutomixArtworkClock(10_000L)
        clock.positionAt(10_000L, true, 1f, nanos(0L))
        val predicted = clock.positionAt(10_000L, true, 1f, nanos(100L))

        assertEquals(predicted, clock.positionAt(10_040L, true, 1f, nanos(116L)))
        val corrected = clock.positionAt(10_300L, true, 1f, nanos(132L))
        assertTrue(corrected > predicted)
        assertTrue(corrected < 10_300f)
    }

    @Test
    fun realForwardAndBackwardSeeksSnapDuringPlaybackAndPause() {
        val clock = AutomixArtworkClock(30_000L)
        clock.positionAt(30_000L, true, 1f, nanos(0L))
        assertEquals(40_000f, clock.positionAt(40_000L, true, 1f, nanos(16L)))
        assertEquals(5_000f, clock.positionAt(5_000L, true, 1f, nanos(32L)))
        clock.positionAt(5_000L, false, 1f, nanos(48L))

        assertEquals(20_000f, clock.positionAt(20_000L, false, 1f, nanos(64L)))
        assertEquals(2_000f, clock.positionAt(2_000L, false, 1f, nanos(80L)))
        assertEquals(2_000f, clock.positionAt(2_000L, false, 1f, nanos(5_000L)))
    }

    @Test
    fun stalledSamplesStopExtrapolatingAfterOneHundredFiftyMilliseconds() {
        val clock = AutomixArtworkClock(10_000L)
        clock.positionAt(10_000L, true, 2f, nanos(0L))
        assertEquals(10_200f, clock.positionAt(10_000L, true, 2f, nanos(100L)))
        assertEquals(10_300f, clock.positionAt(10_000L, true, 2f, nanos(150L)))
        assertEquals(10_300f, clock.positionAt(10_000L, true, 2f, nanos(5_000L)))
    }

    @Test
    fun nonPlayingCompletedClockDoesNotProjectBeyondItsInitialSample() {
        val clock = AutomixArtworkClock(44_000L)
        assertEquals(44_000f, clock.positionAt(44_000L, false, 1f, nanos(0L)))
        assertEquals(44_000f, clock.positionAt(44_000L, false, 1f, nanos(5_000L)))
    }

    private fun nanos(milliseconds: Long) = milliseconds * 1_000_000L
}
