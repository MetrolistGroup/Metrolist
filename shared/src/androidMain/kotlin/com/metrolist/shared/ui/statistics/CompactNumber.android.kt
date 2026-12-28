package com.metrolist.shared.ui.statistics

import android.icu.text.CompactDecimalFormat
import java.util.Locale

internal actual fun formatCompactNumber(
    value: Long,
    locale: Locale,
): String =
    CompactDecimalFormat
        .getInstance(locale, CompactDecimalFormat.CompactStyle.SHORT)
        .apply { maximumSignificantDigits = COMPACT_NUMBER_DIGITS }
        .format(value)
