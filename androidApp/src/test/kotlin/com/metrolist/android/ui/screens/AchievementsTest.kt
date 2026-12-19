package com.metrolist.android.ui.screens

import com.metrolist.android.data.HistoryEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class AchievementsTest {
    private val zone = ZoneId.systemDefault()
    private val today: LocalDate = LocalDate.now(zone)

    private fun entry(
        id: Long,
        songId: String,
        daysAgo: Long = 0,
    ) = HistoryEntry(
        id = id,
        songId = songId,
        title = "t",
        artists = "a",
        album = null,
        duration = null,
        playTimeMs = 60_000L,
        thumbnailUrl = null,
        playedAt = today.minusDays(daysAgo).atTime(12, 0).atZone(zone).toInstant().toEpochMilli(),
        source = "test",
        remoteFeedbackToken = null,
    )

    private fun stats(
        longest: Int = 0,
        days: Int = 0,
        perDay: Int = 0,
        songs: Int = 0,
        recovered: Boolean = false,
    ) = AchievementStats(longest, days, perDay, songs, recovered)

    @Test
    fun emptyHistoryUnlocksNothing() {
        val result = computeAchievementStats(emptyList(), ListeningStreak(0, 0, 0), emptyList(), zone)
        assertEquals(stats(), result)
        assertTrue(Achievement.entries.none { it.isUnlocked(result) })
    }

    @Test
    fun maxPlaysInDayUsesTheBusiestDay() {
        val history =
            List(3) { entry(it.toLong(), "a$it", daysAgo = 0) } +
                List(5) { entry(10L + it, "b$it", daysAgo = 1) }
        assertEquals(5, computeAchievementStats(history, ListeningStreak(0, 0, 0), emptyList(), zone).maxPlaysInDay)
    }

    @Test
    fun distinctSongsIgnoresRepeats() {
        val history = listOf(entry(1, "x"), entry(2, "x"), entry(3, "y"))
        assertEquals(2, computeAchievementStats(history, ListeningStreak(0, 0, 0), emptyList(), zone).distinctSongs)
    }

    @Test
    fun recoveryUnlocksComeback() {
        val recovery = StreakRecovery(today, listOf(today.minusDays(1)))
        val result = computeAchievementStats(emptyList(), ListeningStreak(0, 0, 0), listOf(recovery), zone)
        assertTrue(Achievement.COMEBACK.isUnlocked(result))
    }

    @Test
    fun streakBadgesUnlockAtTheirThreshold() {
        assertFalse(Achievement.STREAK_7.isUnlocked(stats(longest = 6)))
        assertTrue(Achievement.STREAK_7.isUnlocked(stats(longest = 7)))
        assertFalse(Achievement.STREAK_30.isUnlocked(stats(longest = 29)))
        assertTrue(Achievement.STREAK_30.isUnlocked(stats(longest = 30)))
        assertTrue(Achievement.STREAK_365.isUnlocked(stats(longest = 365)))
    }

    @Test
    fun volumeBadgesUnlockAtTheirThreshold() {
        assertFalse(Achievement.DAY_25.isUnlocked(stats(perDay = 24)))
        assertTrue(Achievement.DAY_25.isUnlocked(stats(perDay = 25)))
        assertTrue(Achievement.SONGS_100.isUnlocked(stats(songs = 100)))
        assertFalse(Achievement.SONGS_1000.isUnlocked(stats(songs = 999)))
        assertTrue(Achievement.DAYS_50.isUnlocked(stats(days = 50)))
    }
}
