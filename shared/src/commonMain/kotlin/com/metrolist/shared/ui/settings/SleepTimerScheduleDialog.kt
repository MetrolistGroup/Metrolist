/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:OptIn(
    ExperimentalMaterial3Api::class,
    ExperimentalMaterial3ExpressiveApi::class,
)
@file:Suppress("FunctionName", "ktlint:standard:no-wildcard-imports")

package com.metrolist.shared.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ScrollField
import androidx.compose.material3.ScrollFieldDefaults
import androidx.compose.material3.ScrollFieldState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberScrollFieldState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.*
import com.metrolist.shared.playback.SLEEP_TIMER_DAY_COUNT
import com.metrolist.shared.playback.SleepTimerRange
import com.metrolist.shared.playback.SleepTimerRepeat
import com.metrolist.shared.playback.SleepTimerSchedule
import com.metrolist.shared.playback.formatSleepTimerTime
import com.metrolist.shared.ui.components.ExpressiveFilterChip
import com.metrolist.shared.ui.components.ExpressiveSwitch
import kotlinx.datetime.LocalTime
import org.jetbrains.compose.resources.stringResource

private enum class ScheduleMode {
    DAILY,
    WEEKDAYS_WEEKENDS,
    CUSTOM,
}

private sealed interface TimeTarget {
    val isStart: Boolean

    data object DailyStart : TimeTarget {
        override val isStart = true
    }

    data object DailyEnd : TimeTarget {
        override val isStart = false
    }

    data object WeekdayStart : TimeTarget {
        override val isStart = true
    }

    data object WeekdayEnd : TimeTarget {
        override val isStart = false
    }

    data object WeekendStart : TimeTarget {
        override val isStart = true
    }

    data object WeekendEnd : TimeTarget {
        override val isStart = false
    }

    data class DayStart(
        val dayIndex: Int,
    ) : TimeTarget {
        override val isStart = true
    }

    data class DayEnd(
        val dayIndex: Int,
    ) : TimeTarget {
        override val isStart = false
    }
}

@Composable
fun SleepTimerScheduleDialog(
    schedule: SleepTimerSchedule,
    onDismiss: () -> Unit,
    onConfirm: (SleepTimerSchedule) -> Unit,
) {
    val initialRange = remember(schedule) { SleepTimerRange(schedule.startTime, schedule.endTime) }
    var mode by remember(schedule) {
        mutableStateOf(
            when (schedule.repeat) {
                SleepTimerRepeat.DAILY -> ScheduleMode.DAILY

                SleepTimerRepeat.WEEKDAYS,
                SleepTimerRepeat.WEEKENDS,
                SleepTimerRepeat.WEEKDAYS_WEEKENDS,
                -> ScheduleMode.WEEKDAYS_WEEKENDS

                SleepTimerRepeat.CUSTOM -> ScheduleMode.CUSTOM
            },
        )
    }
    var dailyRange by remember(schedule) { mutableStateOf(initialRange) }
    var weekdaysEnabled by remember(schedule) {
        mutableStateOf(schedule.repeat in listOf(SleepTimerRepeat.WEEKDAYS, SleepTimerRepeat.WEEKDAYS_WEEKENDS))
    }
    var weekendsEnabled by remember(schedule) {
        mutableStateOf(schedule.repeat in listOf(SleepTimerRepeat.WEEKENDS, SleepTimerRepeat.WEEKDAYS_WEEKENDS))
    }
    var weekdayRange by remember(schedule) { mutableStateOf(schedule.dayTimes[0] ?: initialRange) }
    var weekendRange by remember(schedule) { mutableStateOf(schedule.dayTimes[5] ?: initialRange) }
    var customDays by remember(schedule) { mutableStateOf(schedule.customDays) }
    var customRanges by remember(schedule) { mutableStateOf(schedule.dayTimes) }
    var timeTarget by remember { mutableStateOf<TimeTarget?>(null) }

    val dayLabels =
        listOf(
            Res.string.sleep_timer_monday,
            Res.string.sleep_timer_tuesday,
            Res.string.sleep_timer_wednesday,
            Res.string.sleep_timer_thursday,
            Res.string.sleep_timer_friday,
            Res.string.sleep_timer_saturday,
            Res.string.sleep_timer_sunday,
        )
    val canConfirm = mode != ScheduleMode.WEEKDAYS_WEEKENDS || weekdaysEnabled || weekendsEnabled

    SettingsDialogSurface(onDismiss) {
        Column(
            modifier =
                Modifier
                    .padding(24.dp)
                    .heightIn(max = 640.dp)
                    .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(stringResource(Res.string.sleep_timer), style = MaterialTheme.typography.headlineSmall)
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                ExpressiveFilterChip(
                    selected = mode == ScheduleMode.DAILY,
                    onClick = { mode = ScheduleMode.DAILY },
                    label = { Text(stringResource(Res.string.sleep_timer_daily)) },
                )
                ExpressiveFilterChip(
                    selected = mode == ScheduleMode.WEEKDAYS_WEEKENDS,
                    onClick = {
                        mode = ScheduleMode.WEEKDAYS_WEEKENDS
                        if (!weekdaysEnabled && !weekendsEnabled) weekdaysEnabled = true
                    },
                    label = { Text(stringResource(Res.string.sleep_timer_weekdays_weekends)) },
                )
                ExpressiveFilterChip(
                    selected = mode == ScheduleMode.CUSTOM,
                    onClick = { mode = ScheduleMode.CUSTOM },
                    label = { Text(stringResource(Res.string.sleep_timer_custom)) },
                )
            }

            when (mode) {
                ScheduleMode.DAILY -> {
                    ScheduleCard {
                        TimeRangeRow(
                            range = dailyRange,
                            onStartClick = { timeTarget = TimeTarget.DailyStart },
                            onEndClick = { timeTarget = TimeTarget.DailyEnd },
                        )
                    }
                }

                ScheduleMode.WEEKDAYS_WEEKENDS -> {
                    ScheduleCard {
                        Column(Modifier.fillMaxWidth()) {
                            ScheduleToggleRow(
                                label = stringResource(Res.string.sleep_timer_weekdays),
                                checked = weekdaysEnabled,
                                onCheckedChange = { weekdaysEnabled = it },
                            )
                            if (weekdaysEnabled) {
                                TimeRangeRow(
                                    range = weekdayRange,
                                    onStartClick = { timeTarget = TimeTarget.WeekdayStart },
                                    onEndClick = { timeTarget = TimeTarget.WeekdayEnd },
                                )
                            }
                            HorizontalDivider(Modifier.padding(vertical = 4.dp))
                            ScheduleToggleRow(
                                label = stringResource(Res.string.sleep_timer_weekends),
                                checked = weekendsEnabled,
                                onCheckedChange = { weekendsEnabled = it },
                            )
                            if (weekendsEnabled) {
                                TimeRangeRow(
                                    range = weekendRange,
                                    onStartClick = { timeTarget = TimeTarget.WeekendStart },
                                    onEndClick = { timeTarget = TimeTarget.WeekendEnd },
                                )
                            }
                        }
                    }
                }

                ScheduleMode.CUSTOM -> {
                    ScheduleCard {
                        Column(Modifier.fillMaxWidth()) {
                            for (dayIndex in 0 until SLEEP_TIMER_DAY_COUNT) {
                                if (dayIndex > 0) HorizontalDivider(Modifier.padding(vertical = 4.dp))
                                val selected = dayIndex in customDays
                                ScheduleToggleRow(
                                    label = stringResource(dayLabels[dayIndex]),
                                    checked = selected,
                                    onCheckedChange = { checked ->
                                        customDays =
                                            if (checked) {
                                                customDays + dayIndex
                                            } else {
                                                customDays - dayIndex
                                            }
                                    },
                                )
                                if (selected) {
                                    val range = customRanges[dayIndex] ?: dailyRange
                                    TimeRangeRow(
                                        range = range,
                                        onStartClick = { timeTarget = TimeTarget.DayStart(dayIndex) },
                                        onEndClick = { timeTarget = TimeTarget.DayEnd(dayIndex) },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (!canConfirm) {
                Text(
                    text = stringResource(Res.string.sleep_timer_select_day),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.error,
                )
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(Res.string.cancel))
                }
                Button(
                    onClick = {
                        if (!canConfirm) return@Button
                        val updated: SleepTimerSchedule? =
                            when (mode) {
                                ScheduleMode.DAILY -> {
                                    schedule.copy(
                                        repeat = SleepTimerRepeat.DAILY,
                                        startTime = dailyRange.start,
                                        endTime = dailyRange.end,
                                        customDays = customDays,
                                        dayTimes = customRanges,
                                    )
                                }

                                ScheduleMode.WEEKDAYS_WEEKENDS -> {
                                    if (!weekdaysEnabled && !weekendsEnabled) {
                                        null
                                    } else {
                                        val repeat =
                                            when {
                                                weekdaysEnabled && weekendsEnabled -> SleepTimerRepeat.WEEKDAYS_WEEKENDS
                                                weekdaysEnabled -> SleepTimerRepeat.WEEKDAYS
                                                else -> SleepTimerRepeat.WEEKENDS
                                            }
                                        val dayTimes =
                                            buildMap {
                                                if (weekdaysEnabled) {
                                                    for (dayIndex in 0..4) put(dayIndex, weekdayRange)
                                                }
                                                if (weekendsEnabled) {
                                                    for (dayIndex in 5..6) put(dayIndex, weekendRange)
                                                }
                                            }
                                        schedule.copy(
                                            repeat = repeat,
                                            startTime = dailyRange.start,
                                            endTime = dailyRange.end,
                                            customDays = customDays,
                                            dayTimes = dayTimes,
                                        )
                                    }
                                }

                                ScheduleMode.CUSTOM -> {
                                    schedule.copy(
                                        repeat = SleepTimerRepeat.CUSTOM,
                                        startTime = dailyRange.start,
                                        endTime = dailyRange.end,
                                        customDays = customDays,
                                        dayTimes = customRanges,
                                    )
                                }
                            }
                        updated?.let(onConfirm)
                    },
                    enabled = canConfirm,
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(stringResource(Res.string.done))
                }
            }
        }
    }

    timeTarget?.let { target ->
        val initialTime =
            when (target) {
                TimeTarget.DailyStart -> dailyRange.start
                TimeTarget.DailyEnd -> dailyRange.end
                TimeTarget.WeekdayStart -> weekdayRange.start
                TimeTarget.WeekdayEnd -> weekdayRange.end
                TimeTarget.WeekendStart -> weekendRange.start
                TimeTarget.WeekendEnd -> weekendRange.end
                is TimeTarget.DayStart -> customRanges[target.dayIndex]?.start ?: dailyRange.start
                is TimeTarget.DayEnd -> customRanges[target.dayIndex]?.end ?: dailyRange.end
            }
        SleepTimerTimePickerDialog(
            title = stringResource(if (target.isStart) Res.string.sleep_timer_start_time else Res.string.sleep_timer_end_time),
            initialTime = initialTime,
            onDismiss = { timeTarget = null },
            onConfirm = { time ->
                when (target) {
                    TimeTarget.DailyStart -> {
                        dailyRange = dailyRange.copy(start = time)
                    }

                    TimeTarget.DailyEnd -> {
                        dailyRange = dailyRange.copy(end = time)
                    }

                    TimeTarget.WeekdayStart -> {
                        weekdayRange = weekdayRange.copy(start = time)
                    }

                    TimeTarget.WeekdayEnd -> {
                        weekdayRange = weekdayRange.copy(end = time)
                    }

                    TimeTarget.WeekendStart -> {
                        weekendRange = weekendRange.copy(start = time)
                    }

                    TimeTarget.WeekendEnd -> {
                        weekendRange = weekendRange.copy(end = time)
                    }

                    is TimeTarget.DayStart -> {
                        val range = customRanges[target.dayIndex] ?: dailyRange
                        customRanges = customRanges + (target.dayIndex to range.copy(start = time))
                    }

                    is TimeTarget.DayEnd -> {
                        val range = customRanges[target.dayIndex] ?: dailyRange
                        customRanges = customRanges + (target.dayIndex to range.copy(end = time))
                    }
                }
                timeTarget = null
            },
        )
    }
}

@Composable
private fun ScheduleCard(content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
    ) {
        content()
    }
}

@Composable
private fun ScheduleToggleRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Row(
        modifier =
            Modifier
                .fillMaxWidth()
                .clickable { onCheckedChange(!checked) }
                .padding(horizontal = 16.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
        ExpressiveSwitch(checked = checked, onCheckedChange = onCheckedChange)
    }
}

@Composable
private fun TimeRangeRow(
    range: SleepTimerRange,
    onStartClick: () -> Unit,
    onEndClick: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        ScheduleTimeButton(
            label = stringResource(Res.string.sleep_timer_start_time),
            time = range.start,
            onClick = onStartClick,
            modifier = Modifier.weight(1f),
        )
        ScheduleTimeButton(
            label = stringResource(Res.string.sleep_timer_end_time),
            time = range.end,
            onClick = onEndClick,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun ScheduleTimeButton(
    label: String,
    time: LocalTime,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    FilledTonalButton(onClick = onClick, shapes = ButtonDefaults.shapes(), modifier = modifier) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, style = MaterialTheme.typography.labelSmall)
            Text(formatSleepTimerTime(time), style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun SleepTimerTimePickerDialog(
    title: String,
    initialTime: LocalTime,
    onDismiss: () -> Unit,
    onConfirm: (LocalTime) -> Unit,
) {
    val hours = rememberScrollFieldState(itemCount = 24, index = initialTime.hour)
    val minutes = rememberScrollFieldState(itemCount = 60, index = initialTime.minute)
    SettingsDialogSurface(onDismiss) {
        Column(
            modifier = Modifier.padding(24.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Text(title, style = MaterialTheme.typography.headlineSmall)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ScheduleTimeField(hours, stringResource(Res.string.sleep_timer_hour), Modifier.weight(1f))
                Text(
                    stringResource(Res.string.sleep_timer_separator),
                    style = MaterialTheme.typography.displayMedium,
                )
                ScheduleTimeField(minutes, stringResource(Res.string.sleep_timer_minute), Modifier.weight(1f))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) {
                    Text(stringResource(Res.string.cancel))
                }
                Button(
                    onClick = { onConfirm(LocalTime(hours.selectedOption, minutes.selectedOption)) },
                    shapes = ButtonDefaults.shapes(),
                ) {
                    Text(stringResource(Res.string.done))
                }
            }
        }
    }
}

@Composable
private fun ScheduleTimeField(
    state: ScrollFieldState,
    label: String,
    modifier: Modifier = Modifier,
) {
    ScrollField(
        state = state,
        contentDescription = label,
        modifier = modifier.height(ScrollFieldDefaults.ScrollFieldHeight),
    )
}
