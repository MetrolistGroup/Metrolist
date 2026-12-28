package com.metrolist.shared.ui.utils

import androidx.compose.ui.platform.ClipEntry
import androidx.compose.ui.platform.Clipboard

internal expect fun textClipEntry(text: String): ClipEntry

/** A clipboard that can refuse an entry. It tells the user about a failed copy itself. */
interface ReportingClipboard : Clipboard {
    /** Returns whether the clipboard took [clipEntry]. */
    suspend fun trySetClipEntry(clipEntry: ClipEntry?): Boolean
}

/** Returns false when a [ReportingClipboard] refused the text, so that callers do not confirm the copy. */
suspend fun Clipboard.setText(text: String): Boolean {
    val entry = textClipEntry(text)
    if (this is ReportingClipboard) return trySetClipEntry(entry)
    setClipEntry(entry)
    return true
}
