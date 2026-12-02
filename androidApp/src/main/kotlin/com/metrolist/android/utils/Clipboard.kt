package com.metrolist.android.utils

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.widget.Toast

internal fun Context.copyToClipboard(
    label: String,
    text: String,
    copiedMessage: String? = null,
) {
    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    clipboard.setPrimaryClip(ClipData.newPlainText(label, text))
    copiedMessage?.let { Toast.makeText(this, it, Toast.LENGTH_SHORT).show() }
}
