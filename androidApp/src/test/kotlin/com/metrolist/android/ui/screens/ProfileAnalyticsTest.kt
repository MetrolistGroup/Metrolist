package com.metrolist.android.ui.screens

import com.metrolist.android.data.HistoryEntry
import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class ProfileAnalyticsTest {
    private val zone = ZoneId.systemDefault()
    private val today: LocalDate = LocalDate.now(zone)

    private fun entry(id: Long, songId: String, artists: String = "Artist A", album: String? = "Album 1", daysAgo: Long = 0, playTimeMs: Long? = 60_000L) =
        HistoryEntry(id, songId, "Song $songId", artists, album, null, playTimeMs, null,
            today.minusDays(daysAgo).atTime(12, 0).atZone(zone).toInstant().toEpochMilli(), "test", null)

    @Test
    fun rankingCountsRepeatsAndFiltersBlank() {
        val h = listOf(entry(1, "s1", "Nadin, Hindia", "A"), entry(2, "s1", "Nadin", null), entry(3, "s2", " ", " "))
        assertEquals(listOf("s1", "s2"), rankSongs(h, 2).map { it.key })
        assertEquals(2, rankSongs(h, 2).first().plays)
        assertEquals(listOf("Nadin"), rankArtists(h, 5).map { it.key })
        assertEquals(listOf("A"), rankAlbums(h, 5).map { it.key })
    }

    @Test
    fun streaksAndRecoveryRules() {
        val played = listOf(entry(1, "a", daysAgo = 0).playedAt, entry(2, "b", daysAgo = 1).playedAt, entry(3, "c", daysAgo = 3).playedAt)
        assertEquals(ListeningStreak(2, 2, 3), computeStreaks(played))
        assertEquals(ListeningStreak(4, 4, 4), computeStreaks(played, setOf(today.minusDays(2))))

        val rec = listOf(StreakRecovery(today, listOf(today.minusDays(1))))
        assertEquals(rec, parseStreakRecoveries("${encodeStreakRecoveries(rec)};bad"))

        val gap = listOf(entry(1, "old", daysAgo = 3), entry(2, "now", daysAgo = 0, playTimeMs = STREAK_RECOVERY_MIN_LISTEN_MS))
        assertTrue(computeStreakRecovery(gap, emptyList()).canRecover)
        assertFalse(computeStreakRecovery(gap, List(STREAK_RECOVERY_LIMIT_PER_MONTH) { StreakRecovery(today, emptyList()) }).canRecover)
    }
}
