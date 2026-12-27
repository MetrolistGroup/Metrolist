package com.metrolist.shared.ui.mobile

import androidx.compose.runtime.Composable
import androidx.compose.runtime.rememberCoroutineScope
import com.metrolist.shared.api.lyrics.MAX_LYRICS_FILE_BYTES
import com.metrolist.shared.ui.settings.IosNativeFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.IO
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import platform.UIKit.UIViewController

@Composable
internal fun rememberIosLyricsFilePicker(
    presenter: UIViewController,
    onPicked: (ByteArray?) -> Unit,
): () -> Unit {
    val scope = rememberCoroutineScope()
    return {
        // iOS has no type identifier for LRC or TTML, so the picker must offer every file.
        IosNativeFiles.pickDocument(presenter, listOf("public.data")) { url ->
            if (url != null) {
                scope.launch {
                    onPicked(
                        withContext(Dispatchers.IO) {
                            runCatching { IosNativeFiles.readPickedFile(url, MAX_LYRICS_FILE_BYTES.toLong()) }.getOrNull()
                        },
                    )
                }
            }
        }
    }
}
