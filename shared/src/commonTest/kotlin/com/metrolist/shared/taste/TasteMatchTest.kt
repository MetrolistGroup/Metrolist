/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.taste

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class TasteMatchTest {
    private val snapshot = TasteSnapshot(artists = listOf("Björk", "Muse"), trackIds = listOf("dQw4w9WgXcQ", "9bZkp7q19f0"))

    @Test
    fun codeSurvivesSurroundingText() {
        assertEquals(snapshot, TasteMatch.decode("Compare with me: ${TasteMatch.encode(snapshot)} thanks"))
    }

    @Test
    fun unreadableCodesAreRejected() {
        assertNull(TasteMatch.decode("metrolist://taste?d=notACode"))
        assertNull(TasteMatch.decode("metrolist://taste?d=" + "A".repeat(10_000)))
    }

    @Test
    fun identicalTasteMatchesCompletelyAndBlendHasNoDuplicates() {
        val comparison = TasteMatch.compare(snapshot, snapshot)

        assertEquals(100, comparison.percentage)
        assertEquals(snapshot.trackIds, comparison.blendTrackIds)
    }
}
