/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.desktop.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import com.metrolist.desktop.utils.pickDesktopFile
import com.metrolist.shared.api.lyrics.MAX_LYRICS_FILE_BYTES
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.lyrics_editor_import
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

private val lyricsFileExtensions = listOf("ttml", "xml", "lrc", "json", "txt")

@Composable
internal fun rememberLyricsFilePicker(onPicked: (ByteArray?) -> Unit): () -> Unit {
    val scope = rememberCoroutineScope()
    val title = stringResource(Res.string.lyrics_editor_import)
    return {
        scope.launch {
            try {
                val file = pickDesktopFile(title, lyricsFileExtensions).getOrThrow() ?: return@launch
                val bytes = withContext(Dispatchers.IO) { file.inputStream().use { it.readNBytes(MAX_LYRICS_FILE_BYTES + 1) } }
                onPicked(bytes.takeIf { it.size <= MAX_LYRICS_FILE_BYTES })
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                onPicked(null)
            }
        }
    }
}
