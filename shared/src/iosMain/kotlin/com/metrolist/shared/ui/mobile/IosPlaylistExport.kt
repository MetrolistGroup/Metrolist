package com.metrolist.shared.ui.mobile

import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.playlist
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.ui.settings.IosNativeFiles
import com.metrolist.shared.utils.CollectionExportFormat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString
import platform.UIKit.UIViewController

/** Returns false when the user cancels the save dialog. */
internal suspend fun exportIosPlaylist(
    presenter: UIViewController,
    title: String,
    format: CollectionExportFormat,
    songs: List<SongItem>,
): Boolean {
    val stem = exportFileStem(title, format.extension).ifEmpty { getString(Res.string.playlist) }
    val text = withContext(Dispatchers.Default) { format.render(songs) }
    return IosNativeFiles.saveTextFile(presenter, "$stem.${format.extension}", text)
}

private fun exportFileStem(
    title: String,
    extension: String,
): String {
    val sanitized =
        title
            .map { if (it.isISOControl() || it in "\\/:*?\"<>|") '_' else it }
            .joinToString("")
            .trim()
            // Files hides names that start with a dot.
            .let { if (it.startsWith('.')) "_" + it.drop(1) else it }
    val budget = MAX_FILENAME_UTF8_BYTES - 1 - extension.length
    val encoded = sanitized.encodeToByteArray()
    if (encoded.size <= budget) return sanitized
    var end = budget
    // Step back over UTF-8 continuation bytes so the cut never splits a character.
    while ((encoded[end].toInt() and 0xC0) == 0x80) end--
    return encoded.decodeToString(endIndex = end).trimEnd()
}

private const val MAX_FILENAME_UTF8_BYTES = 255
