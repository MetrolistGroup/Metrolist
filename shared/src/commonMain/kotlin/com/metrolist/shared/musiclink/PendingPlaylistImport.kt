package com.metrolist.shared.musiclink

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Hands a playlist link opened from search to the import screen, which loads it once it can start a load. */
object PendingPlaylistImport {
    private val _url = MutableStateFlow<String?>(null)
    val url: StateFlow<String?> = _url.asStateFlow()

    fun open(url: String) {
        _url.value = url
    }

    /** Returns the waiting link and clears it, so leaving and reopening the screen does not load it again. */
    fun take(): String? {
        val url = _url.value
        _url.value = null
        return url
    }
}
