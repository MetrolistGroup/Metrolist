package com.metrolist.android.utils

import android.content.Context
import android.content.Intent

/** Opens the system share sheet for [text]. */
fun Context.shareText(
    text: String,
    chooserTitle: String? = null,
) {
    val intent =
        Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_TEXT, text)
        }
    startActivitySafely(Intent.createChooser(intent, chooserTitle).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
