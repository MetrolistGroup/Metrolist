package com.metrolist.android.update

import android.icu.text.RelativeDateTimeFormatter
import android.icu.text.RelativeDateTimeFormatter.Direction
import android.icu.text.RelativeDateTimeFormatter.RelativeUnit
import java.time.Duration
import java.time.Instant
import java.time.format.DateTimeParseException

internal fun formatReleaseAge(
    publishedAt: String?,
    now: Instant,
    formatter: RelativeDateTimeFormatter,
): String? {
    val published =
        try {
            Instant.parse(publishedAt ?: return null)
        } catch (_: DateTimeParseException) {
            return null
        }
    if (published > now) return null

    val days = Duration.between(published, now).toDays()
    return formatter.format(days.toDouble(), Direction.LAST, RelativeUnit.DAYS)
}
