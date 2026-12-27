package com.metrolist.shared.ui.crash

import platform.Foundation.NSDate
import platform.Foundation.NSDateFormatter
import platform.Foundation.NSDateFormatterMediumStyle
import platform.Foundation.NSDateFormatterNoStyle
import platform.Foundation.NSDateFormatterShortStyle
import platform.Foundation.dateWithTimeIntervalSince1970

internal actual fun formatCrashTime(
    timestamp: Long,
    includeDate: Boolean,
): String =
    NSDateFormatter()
        .apply {
            dateStyle = if (includeDate) NSDateFormatterMediumStyle else NSDateFormatterNoStyle
            timeStyle = NSDateFormatterShortStyle
        }.stringFromDate(NSDate.dateWithTimeIntervalSince1970(timestamp / 1000.0))
