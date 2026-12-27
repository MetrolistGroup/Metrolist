package com.metrolist.shared.ui.crash

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.crash_today
import com.metrolist.shared.generated.resources.crash_yesterday
import kotlinx.datetime.DatePeriod
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.minus
import kotlinx.datetime.toLocalDateTime
import org.jetbrains.compose.resources.stringResource
import kotlin.time.Clock
import kotlin.time.Instant

@Composable
internal fun crashTimeLabel(timestamp: Long): String {
    val daysAgo =
        remember(timestamp) {
            val zone = TimeZoneContext.System.currentTimeZone()
            val day = Instant.fromEpochMilliseconds(timestamp).toLocalDateTime(zone).date
            val today =
                Clock.System
                    .now()
                    .toLocalDateTime(zone)
                    .date
            when (day) {
                today -> 0
                today.minus(DatePeriod(days = 1)) -> 1
                else -> null
            }
        }
    val time = remember(timestamp, daysAgo) { formatCrashTime(timestamp, includeDate = daysAgo == null) }
    return when (daysAgo) {
        0 -> stringResource(Res.string.crash_today, time)
        1 -> stringResource(Res.string.crash_yesterday, time)
        else -> time
    }
}

/** Formats [timestamp] in the system time zone and locale. */
internal expect fun formatCrashTime(
    timestamp: Long,
    includeDate: Boolean,
): String
