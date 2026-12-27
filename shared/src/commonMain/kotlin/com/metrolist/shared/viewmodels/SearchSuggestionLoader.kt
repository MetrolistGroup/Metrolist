package com.metrolist.shared.viewmodels

import com.metrolist.shared.model.SearchSuggestions
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.TimeSource

/**
 * Loads suggestions while the user types, starting at most one request per [REQUEST_INTERVAL]. Text typed in between
 * is skipped, except for the latest text, which always gets its own request. Failures lengthen the interval.
 *
 * Call it from the thread that [scope] dispatches to.
 */
internal class SearchSuggestionLoader(
    private val scope: CoroutineScope,
    private val fetch: suspend (String) -> SearchSuggestions?,
    private val onLoaded: (SearchSuggestions) -> Unit,
) {
    private val cache = mutableMapOf<String, SearchSuggestions>()
    private val activeRequests = mutableListOf<Job>()
    private var query = ""
    private var latestFailed = false
    private var pendingRequest: Job? = null
    private var nextRequestAt = TimeSource.Monotonic.markNow()
    private var failures = 0
    private var lastRequestId = 0
    private var shownRequestId = 0

    fun load(newQuery: String) {
        if (newQuery == query && !latestFailed) return
        query = newQuery
        latestFailed = false
        pendingRequest?.cancel()
        val cached = cache[newQuery]
        if (cached != null) {
            shownRequestId = ++lastRequestId
            onLoaded(cached)
            return
        }
        pendingRequest =
            scope.launch {
                awaitRequestSlot()
                // A separate job, so that the next keystroke cancels only a request that has not started.
                activeRequests += scope.launch { request(newQuery, ++lastRequestId) }
            }
    }

    /** Ends the typing session. The request interval stays in force for the next one. */
    fun stop() {
        query = ""
        pendingRequest?.cancel()
        activeRequests.forEach(Job::cancel)
        activeRequests.clear()
        cache.clear()
    }

    private suspend fun awaitRequestSlot() {
        while (true) {
            activeRequests.removeAll(Job::isCompleted)
            val wait = -nextRequestAt.elapsedNow()
            when {
                wait.isPositive() -> delay(wait)
                activeRequests.size >= MAX_ACTIVE_REQUESTS -> select { activeRequests.forEach { request -> request.onJoin {} } }
                else -> break
            }
        }
        delayNextRequest()
    }

    private suspend fun request(
        requestedQuery: String,
        id: Int,
    ) {
        val suggestions = withTimeoutOrNull(REQUEST_TIMEOUT) { fetch(requestedQuery) }
        if (suggestions == null) {
            failures++
            delayNextRequest()
            if (query == requestedQuery) latestFailed = true
            return
        }
        failures = 0
        cache[requestedQuery] = suggestions
        val isRelated = query.startsWith(requestedQuery, ignoreCase = true) || requestedQuery.startsWith(query, ignoreCase = true)
        if (id > shownRequestId && isRelated) {
            shownRequestId = id
            onLoaded(suggestions)
        }
    }

    private fun delayNextRequest() {
        nextRequestAt = TimeSource.Monotonic.markNow() + REQUEST_INTERVAL * (1 shl failures.coerceAtMost(MAX_BACKOFF_STEPS))
    }

    private companion object {
        val REQUEST_INTERVAL = 300.milliseconds
        val REQUEST_TIMEOUT = 10.seconds
        const val MAX_ACTIVE_REQUESTS = 2
        const val MAX_BACKOFF_STEPS = 5
    }
}
