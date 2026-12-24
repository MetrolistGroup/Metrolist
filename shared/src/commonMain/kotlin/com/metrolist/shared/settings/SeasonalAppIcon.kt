/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.settings

import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime
import kotlin.time.Clock

/**
 * First day the seasonal icon stops being the default, read in the device time zone.
 * The window is a fixed date, never counted from install time: move this one line to move it.
 */
internal val seasonalIconEndsOn = LocalDate(2027, 1, 25)

/** True while a device that never picked an icon should still show the seasonal one. */
internal fun isSeasonalIconDefault(): Boolean =
    Clock.System
        .now()
        .toLocalDateTime(TimeZone.currentSystemDefault())
        .date < seasonalIconEndsOn
