package com.metrolist.shared.playback

import kotlinx.datetime.LocalDateTime
import kotlinx.datetime.LocalTime
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

const val SLEEP_TIMER_DAY_COUNT = 7

val SLEEP_TIMER_DEFAULT_START = LocalTime(22, 0)
val SLEEP_TIMER_DEFAULT_END = LocalTime(6, 0)
val SLEEP_TIMER_DEFAULT_CUSTOM_DAYS = setOf(0, 1, 2, 3, 4)

enum class SleepTimerRepeat(
    val storageValue: String,
) {
    DAILY("daily"),
    WEEKDAYS("weekdays"),
    WEEKENDS("weekends"),
    WEEKDAYS_WEEKENDS("weekdays_weekends"),
    CUSTOM("custom"),
    ;

    companion object {
        fun fromStorage(value: String): SleepTimerRepeat = entries.firstOrNull { it.storageValue == value } ?: DAILY
    }
}

data class SleepTimerRange(
    val start: LocalTime = SLEEP_TIMER_DEFAULT_START,
    val end: LocalTime = SLEEP_TIMER_DEFAULT_END,
) {
    fun isActiveDuringDay(time: LocalTime): Boolean =
        when {
            start < end -> time >= start && time < end
            start > end -> time >= start
            else -> false
        }

    fun isActiveAfterMidnight(time: LocalTime): Boolean = start > end && time < end
}

data class SleepTimerSchedule(
    val repeat: SleepTimerRepeat = SleepTimerRepeat.DAILY,
    val startTime: LocalTime = SLEEP_TIMER_DEFAULT_START,
    val endTime: LocalTime = SLEEP_TIMER_DEFAULT_END,
    val customDays: Set<Int> = SLEEP_TIMER_DEFAULT_CUSTOM_DAYS,
    val dayTimes: Map<Int, SleepTimerRange> = emptyMap(),
) {
    fun isActiveAt(now: LocalDateTime): Boolean {
        val dayIndex = now.dayOfWeek.ordinal
        val previousDayIndex = (dayIndex + SLEEP_TIMER_DAY_COUNT - 1) % SLEEP_TIMER_DAY_COUNT
        if (allows(dayIndex) && rangeFor(dayIndex).isActiveDuringDay(now.time)) return true
        return allows(previousDayIndex) && rangeFor(previousDayIndex).isActiveAfterMidnight(now.time)
    }

    private fun rangeFor(dayIndex: Int): SleepTimerRange =
        if (repeat == SleepTimerRepeat.DAILY) {
            SleepTimerRange(startTime, endTime)
        } else {
            dayTimes[dayIndex] ?: SleepTimerRange(startTime, endTime)
        }

    private fun allows(dayIndex: Int): Boolean =
        when (repeat) {
            SleepTimerRepeat.DAILY -> true
            SleepTimerRepeat.WEEKDAYS -> dayIndex in 0..4
            SleepTimerRepeat.WEEKENDS -> dayIndex in 5..6
            SleepTimerRepeat.WEEKDAYS_WEEKENDS -> true
            SleepTimerRepeat.CUSTOM -> dayIndex in customDays
        }
}

data class AutomaticSleepTimerStart(
    val durationMs: Long,
    val fadeOut: Boolean,
    val finishCurrentSong: Boolean,
)

fun automaticSleepTimerStart(
    enabled: Boolean,
    timerActive: Boolean,
    schedule: SleepTimerSchedule,
    defaults: SleepTimerDefaults,
    now: LocalDateTime = Clock.System.now().toLocalDateTime(TimeZoneContext.System.currentTimeZone()),
): AutomaticSleepTimerStart? {
    if (!enabled || timerActive || defaults.durationMinutes <= 0 || !schedule.isActiveAt(now)) return null
    return AutomaticSleepTimerStart(
        durationMs = defaults.durationMinutes.toLong() * 60_000L,
        fadeOut = defaults.fadeOut,
        finishCurrentSong = defaults.finishCurrentSong,
    )
}

fun parseSleepTimerSchedule(
    repeatValue: String,
    startTimeValue: String,
    endTimeValue: String,
    customDaysValue: String,
    dayTimesValue: String,
): SleepTimerSchedule =
    SleepTimerSchedule(
        repeat = SleepTimerRepeat.fromStorage(repeatValue),
        startTime = parseSleepTimerTime(startTimeValue) ?: SLEEP_TIMER_DEFAULT_START,
        endTime = parseSleepTimerTime(endTimeValue) ?: SLEEP_TIMER_DEFAULT_END,
        customDays = decodeSleepTimerDays(customDaysValue),
        dayTimes = decodeSleepTimerDayTimes(dayTimesValue),
    )

fun parseSleepTimerTime(value: String): LocalTime? {
    val parts = value.trim().split(":")
    if (parts.size != 2) return null
    val hour = parts[0].toIntOrNull() ?: return null
    val minute = parts[1].toIntOrNull() ?: return null
    if (hour !in 0..23 || minute !in 0..59) return null
    return LocalTime(hour, minute)
}

fun formatSleepTimerTime(time: LocalTime): String = "${time.hour.toString().padStart(2, '0')}:${time.minute.toString().padStart(2, '0')}"

fun decodeSleepTimerDays(raw: String): Set<Int> =
    if (raw.isBlank()) {
        emptySet()
    } else {
        raw
            .split(",")
            .mapNotNull { it.trim().toIntOrNull() }
            .filterTo(mutableSetOf()) { it in 0 until SLEEP_TIMER_DAY_COUNT }
    }

fun encodeSleepTimerDays(days: Set<Int>): String = days.filter { it in 0 until SLEEP_TIMER_DAY_COUNT }.sorted().joinToString(",")

fun decodeSleepTimerDayTimes(raw: String): Map<Int, SleepTimerRange> {
    if (raw.isBlank()) return emptyMap()
    return raw
        .split(";")
        .mapNotNull { entry ->
            val parts = entry.split("=", limit = 2)
            if (parts.size != 2) return@mapNotNull null
            val dayIndex = parts[0].toIntOrNull()?.takeIf { it in 0 until SLEEP_TIMER_DAY_COUNT } ?: return@mapNotNull null
            val times = parts[1].split("-", limit = 2)
            if (times.size != 2) return@mapNotNull null
            val start = parseSleepTimerTime(times[0]) ?: return@mapNotNull null
            val end = parseSleepTimerTime(times[1]) ?: return@mapNotNull null
            dayIndex to SleepTimerRange(start, end)
        }.toMap()
}

fun encodeSleepTimerDayTimes(dayTimes: Map<Int, SleepTimerRange>): String =
    dayTimes.entries
        .filter { it.key in 0 until SLEEP_TIMER_DAY_COUNT }
        .sortedBy { it.key }
        .joinToString(";") { (day, range) ->
            "$day=${formatSleepTimerTime(range.start)}-${formatSleepTimerTime(range.end)}"
        }
