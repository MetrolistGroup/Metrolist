package com.metrolist.shared.musiclink

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Hands a playlist link opened from search to the import screen, which loads it once it can start a load. */
object PendingPlaylistImport {
    class Request internal constructor(
        internal val links: List<String>,
    )

    private val queue = MutableStateFlow<Request?>(null)
    val url: StateFlow<Request?> = queue.asStateFlow()

    fun open(url: String) {
        queue.update { Request(it?.links.orEmpty() + url) }
    }

    /** Consume only the queue observed by this screen. A changed queue will retrigger its effect. */
    fun take(observed: Request? = queue.value): String? {
        val links = observed?.links ?: return null
        val remaining = if (links.size == 1) null else Request(links.drop(1))
        return links.first().takeIf { queue.compareAndSet(observed, remaining) }
    }
}
