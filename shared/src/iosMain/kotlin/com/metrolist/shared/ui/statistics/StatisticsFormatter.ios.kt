package com.metrolist.shared.ui.statistics

import kotlinx.cinterop.ExperimentalForeignApi
import kotlinx.datetime.DayOfWeek
import kotlinx.datetime.LocalDate
import kotlinx.datetime.TimeZoneContext
import kotlinx.datetime.TransitionHandler
import kotlinx.datetime.atTime
import kotlinx.datetime.toInstant
import platform.Foundation.NSCalendar
import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSLocale
import platform.Foundation.NSNumber
import platform.Foundation.NSNumberFormatter
import platform.Foundation.NSNumberFormatterDecimalStyle
import platform.Foundation.currentLocale
import platform.Foundation.dateWithTimeIntervalSince1970
import platform.Foundation.localeIdentifier

/** Shortens numbers with Swift's `FormatStyle`, which has no Objective-C API for Kotlin to call. */
interface IosCompactNumberProvider {
    fun format(
        value: Long,
        localeIdentifier: String,
    ): String
}

object IosCompactNumbers {
    internal var provider: IosCompactNumberProvider? = null
        private set

    fun register(provider: IosCompactNumberProvider) {
        this.provider = provider
    }
}

@OptIn(ExperimentalForeignApi::class)
internal actual class StatisticsFormatter actual constructor(
    languageTag: String?,
) {
    private val selectedLocale = languageTag?.let { NSLocale(localeIdentifier = it) } ?: NSLocale.currentLocale
    private val numbers =
        NSNumberFormatter().apply {
            locale = selectedLocale
            numberStyle = NSNumberFormatterDecimalStyle
            maximumFractionDigits = 0u
        }

    private fun formatter(template: String) =
        NSDateFormatter().apply {
            locale = selectedLocale
            setLocalizedDateFormatFromTemplate(template)
        }

    private val dates = formatter("yMMMMEEEEd")
    private val weekdays = formatter("EEE")
    private val months = formatter("LLL")
    private val hours = formatter("jm")

    actual fun number(value: Long): String = requireNotNull(numbers.stringFromNumber(NSNumber(longLong = value)))

    actual fun compactNumber(value: Long): String =
        IosCompactNumbers.provider?.format(value, selectedLocale.localeIdentifier) ?: number(value)

    actual fun date(value: LocalDate): String = dates.stringFromDate(value.nativeDate())

    actual fun weekday(value: LocalDate): String = weekdays.stringFromDate(value.nativeDate())

    actual fun month(value: LocalDate): String = months.stringFromDate(value.nativeDate())

    actual fun hour(value: Int): String = hours.stringFromDate(LocalDate(2000, 1, 1).nativeDate(value))

    private fun LocalDate.nativeDate(hour: Int = 12): NSDate {
        val instant = atTime(hour, 0).toInstant(TimeZoneContext.System.currentTimeZone(), TransitionHandler.USE_OFFSET_BEFORE)
        return NSDate.dateWithTimeIntervalSince1970(instant.epochSeconds.toDouble())
    }
}

@OptIn(ExperimentalForeignApi::class)
internal actual fun statisticsFirstDayOfWeek(): DayOfWeek = DayOfWeek.entries[(NSCalendar.currentCalendar.firstWeekday.toInt() + 5) % 7]
