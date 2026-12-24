package com.metrolist.android.utils

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import java.io.File

/** The name the document provider reports for [uri], if any. */
internal fun Context.displayName(uri: Uri): String? =
    contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
        if (cursor.moveToFirst()) cursor.getString(0) else null
    }

internal fun File.calculateDirectorySize(): Long =
    listFiles().orEmpty().sumOf { file ->
        if (file.isDirectory) file.calculateDirectorySize() else file.length()
    }
