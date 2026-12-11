package com.metrolist.android.playlistimport

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import androidx.core.content.IntentCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** A playlist handed to Metrolist by another app or a script through an open or share intent. */
sealed interface IncomingPlaylistImport {
    data class File(
        val uri: Uri,
    ) : IncomingPlaylistImport

    data class Text(
        val text: String,
        val title: String?,
    ) : IncomingPlaylistImport
}

/** Holds an incoming playlist until the import screen picks it up. */
object IncomingPlaylistImportQueue {
    private val _pending = MutableStateFlow<IncomingPlaylistImport?>(null)
    val pending: StateFlow<IncomingPlaylistImport?> = _pending.asStateFlow()

    fun submit(request: IncomingPlaylistImport) {
        _pending.value = request
    }

    /** Drops [request] once it has been handed over, leaving a newer request pending. */
    fun acknowledge(request: IncomingPlaylistImport) {
        _pending.compareAndSet(request, null)
    }
}

// Other VIEW filters only accept web and app link schemes, so a content URI came through the playlist file filter.
// File paths are refused because the app cannot read them without storage access.
fun Intent.incomingPlaylistFile(): IncomingPlaylistImport.File? {
    val uri =
        when (action) {
            Intent.ACTION_VIEW -> {
                data?.takeIf { it.scheme.equals(ContentResolver.SCHEME_CONTENT, ignoreCase = true) }
            }

            Intent.ACTION_SEND -> {
                IntentCompat
                    .getParcelableExtra(this, Intent.EXTRA_STREAM, Uri::class.java)
                    ?.takeIf { it.scheme.equals(ContentResolver.SCHEME_CONTENT, ignoreCase = true) }
            }

            else -> {
                null
            }
        }
    return uri?.let(IncomingPlaylistImport::File)
}

fun Intent.incomingPlaylistText(): IncomingPlaylistImport.Text? {
    if (action != Intent.ACTION_SEND || type != "text/plain") return null
    val text =
        getCharSequenceExtra(Intent.EXTRA_TEXT)
            ?.toString()
            ?.trim()
            ?.takeIf(String::isNotEmpty) ?: return null
    val title =
        getCharSequenceExtra(Intent.EXTRA_SUBJECT)
            ?.toString()
            ?.trim()
            ?.takeIf(String::isNotEmpty)
    return IncomingPlaylistImport.Text(text, title)
}
