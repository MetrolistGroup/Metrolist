package com.metrolist.android.streak

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

class StreakReminderWorkerTest {
    private val hourMs = 60 * 60 * 1000L

    @Test
    fun waitsUntilLaterTodayWhenTheHourHasNotPassed() {
        val now = LocalDateTime.of(2026, 12, 19, 18, 0)
        assertEquals(2 * hourMs, StreakReminderWorker.delayUntilNext(20, now))
    }

    @Test
    fun rollsToTomorrowWhenTheHourHasPassed() {
        val now = LocalDateTime.of(2026, 12, 19, 21, 0)
        assertEquals(23 * hourMs, StreakReminderWorker.delayUntilNext(20, now))
    }

    @Test
    fun rollsToTomorrowWhenItIsExactlyTheHour() {
        val now = LocalDateTime.of(2026, 12, 19, 20, 0)
        assertEquals(24 * hourMs, StreakReminderWorker.delayUntilNext(20, now))
    }
}
