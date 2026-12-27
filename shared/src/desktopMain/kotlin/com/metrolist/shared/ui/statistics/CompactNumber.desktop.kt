package com.metrolist.shared.ui.statistics

import java.math.BigDecimal
import java.math.MathContext
import java.math.RoundingMode
import java.text.NumberFormat
import java.util.Locale

internal actual fun formatCompactNumber(
    value: Long,
    locale: Locale,
): String =
    NumberFormat
        .getCompactNumberInstance(locale, NumberFormat.Style.SHORT)
        .apply {
            maximumFractionDigits = COMPACT_NUMBER_DIGITS - 1
            // Languages such as German write thousands out in full.
            isGroupingUsed = true
        }
        // A rounded BigDecimal has a negative scale, which makes the compact format drop the decimals.
        .format(BigDecimal(value).round(MathContext(COMPACT_NUMBER_DIGITS, RoundingMode.HALF_EVEN)).toLong())
