package com.metrolist.android.utils

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import android.os.PersistableBundle
import android.widget.Toast

private const val SENSITIVE_EXTRA = "android.content.extra.IS_SENSITIVE"

internal fun Context.copyToClipboard(
    label: String,
    text: String,
    copiedMessage: String? = null,
    sensitive: Boolean = false,
) {
    val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
    val clip = ClipData.newPlainText(label, text)
    if (sensitive) {
        // The constant arrived in API 33, but keyboards on 31 and 32 already read the same extra by name.
        val flag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) ClipDescription.EXTRA_IS_SENSITIVE else SENSITIVE_EXTRA
        clip.description.extras = PersistableBundle().apply { putBoolean(flag, true) }
    }
    clipboard.setPrimaryClip(clip)
    copiedMessage?.let { Toast.makeText(this, it, Toast.LENGTH_SHORT).show() }
}
