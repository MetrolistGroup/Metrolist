package com.metrolist.shared.api

import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.models.YouTubeClient
import com.metrolist.shared.api.YouTubeResponseParser.feedbackToken
import com.metrolist.shared.api.YouTubeResponseParser.findAllObjects
import com.metrolist.shared.api.YouTubeResponseParser.findFirstObject
import com.metrolist.shared.api.YouTubeResponseParser.parseItem
import com.metrolist.shared.api.YouTubeResponseParser.primitiveText
import com.metrolist.shared.api.YouTubeResponseParser.runText
import com.metrolist.shared.api.YouTubeSearchParser.parseCardShelfItem
import com.metrolist.shared.api.YouTubeSearchParser.parseSearchResponse
import com.metrolist.shared.auth.isDelegationInstallationOf
import com.metrolist.shared.auth.isVisitorPublicationOf
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.AlbumTiny
import com.metrolist.shared.model.ArtistItem
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.BrowseItem
import com.metrolist.shared.model.EpisodeItem
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.PodcastItem
import com.metrolist.shared.model.SearchContinuation
import com.metrolist.shared.model.SearchFilter
import com.metrolist.shared.model.SearchResultPage
import com.metrolist.shared.model.SearchSuggestions
import com.metrolist.shared.model.SearchSummary
import com.metrolist.shared.model.SearchSummaryPage
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.model.filterEpisodeSearchResults
import com.metrolist.shared.model.isVideoSong
import com.metrolist.shared.settings.BlockedContent
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.settings.SongBlockSnapshot
import com.metrolist.shared.ui.toYouTubeRequestError
import com.metrolist.shared.utils.Logger
import io.ktor.client.request.get
import io.ktor.client.statement.HttpResponse
import io.ktor.http.isSuccess
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlin.time.Duration.Companion.milliseconds

internal class YouTubeSearchOperations(
    private val innerTube: InnerTube,
    private val resolveSongAlbum: (suspend (SongItem) -> AlbumTiny?)? = null,
) {
    private companion object {
        const val MAX_SEARCH_HISTORY_CLEAR_PAGES = 100
        const val MAX_STALE_SEARCH_HISTORY_READS = 5
        const val ACCOUNT_FALLBACK_TIMEOUT_MS = 3_000L
        const val TOP_RESULT_ALBUM_TIMEOUT_MS = 3_000L
    }

    private val pendingHistoryWrites = MutableStateFlow(0)

    suspend fun awaitPendingHistoryWrites() {
        pendingHistoryWrites.first { it == 0 }
    }

    suspend fun search(
        query: String,
        recordSearchHistory: Boolean,
    ): List<YTItem>? =
        withContext(responseDecodeDispatcher) {
            try {
                val response = requestSearch(query, recordSearchHistory).body
                BlockedContent.filterItems(parseSearchResponse(response, ::withTopResultAlbum))
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
        }

    private class SearchResponse(
        val body: JsonObject,
        val authenticated: Boolean,
    ) {
        fun continuation(
            token: String,
            previous: SearchContinuation?,
        ): SearchContinuation {
            val visitor = (body["responseContext"] as? JsonObject)?.get("visitorData").primitiveText()?.takeIf { it.isNotBlank() }
            return SearchContinuation(token, authenticated, if (authenticated) null else visitor ?: previous?.visitorData)
        }
    }

    private suspend fun requestSearch(
        query: String,
        recordSearchHistory: Boolean,
        filter: SearchFilter? = null,
        continuation: SearchContinuation? = null,
    ): SearchResponse {
        suspend fun InnerTube.request(login: Boolean): HttpResponse =
            search(
                YouTubeClient.WEB_REMIX,
                query = query.takeIf { continuation == null },
                params = filter?.value?.takeIf { continuation == null },
                continuation = continuation?.token,
                setLogin = login,
            ).also { check(it.status.isSuccess()) { "Search failed with HTTP ${it.status.value}" } }

        val session = innerTube.sessionSnapshot()
        val useAccount = recordSearchHistory && !session.cookie.isNullOrBlank()
        if ((filter != null && filter != SearchFilter.SONG) || continuation?.authenticated == true) {
            ensureVisitorForAuthenticatedSearch(recordSearchHistory)
            return SearchResponse(innerTube.request(recordSearchHistory).bodyLimited(FEED_RESPONSE_LIMIT), useAccount)
        }
        if (session.cookie.isNullOrBlank() && continuation == null) {
            return SearchResponse(innerTube.request(false).bodyLimited(FEED_RESPONSE_LIMIT), authenticated = false)
        }

        // Signed-in results can omit original recordings even with a fresh account visitor.
        suspend fun catalog(): SearchResponse {
            val guest = innerTube.createIsolatedSession(includeAccount = false)
            try {
                guest.visitorData = continuation?.visitorData
                return SearchResponse(guest.request(false).bodyLimited(FEED_RESPONSE_LIMIT), authenticated = false)
            } finally {
                guest.close()
            }
        }

        if (!useAccount || continuation != null) return catalog()
        currentCoroutineContext().ensureActive()
        // Start on this account before suspending. InnerTube cancels the request on session changes.
        val history =
            innerTube.httpClient.async(start = CoroutineStart.UNDISPATCHED) {
                pendingHistoryWrites.update { it + 1 }
                try {
                    innerTube.request(true)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Logger.w("YouTubeSearch", "Search history request failed type=${e::class.simpleName}")
                    null
                } finally {
                    pendingHistoryWrites.update { it - 1 }
                }
            }
        return try {
            catalog()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // A slow fallback can stop blocking results while history deletion still waits for the write.
            val fallback = withTimeoutOrNull(ACCOUNT_FALLBACK_TIMEOUT_MS) { history.await() } ?: throw e
            SearchResponse(fallback.bodyLimited(FEED_RESPONSE_LIMIT), authenticated = true)
        }
    }

    private suspend fun ensureVisitorForAuthenticatedSearch(recordSearchHistory: Boolean) {
        if (!recordSearchHistory) return
        val session = innerTube.sessionSnapshot()
        if (!session.visitorData.isNullOrBlank() || session.cookie.isNullOrBlank()) return
        try {
            val visitor = innerTube.fetchFreshVisitorData(session)?.takeIf { it.isNotBlank() } ?: return
            if (Settings.shared.visitorData.isBlank()) {
                Settings.shared.visitorData = visitor
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Logger.w("YouTubeSearch", "Visitor bootstrap before search failed type=${e::class.simpleName}")
        }
    }

    // Top result song cards carry only the song type, artist and duration, so fetch the album a Songs row would show.
    // The album is optional, so a slow lookup must not hold back the search results.
    private suspend fun withTopResultAlbum(item: YTItem): YTItem {
        val resolve = resolveSongAlbum ?: return item
        if (item !is SongItem || item.album != null || item.isVideoSong) return item
        val album =
            try {
                withTimeoutOrNull(TOP_RESULT_ALBUM_TIMEOUT_MS) { resolve(item) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.w("YouTubeSearch", "Top result album lookup failed type=${e::class.simpleName}")
                null
            }
        return album?.let { item.copy(album = it) } ?: item
    }

    suspend fun getSearchSummary(
        query: String,
        recordSearchHistory: Boolean,
    ): SearchSummaryPage? =
        withContext(responseDecodeDispatcher) {
            try {
                val response = requestSearch(query, recordSearchHistory).body
                // Merge inferred and API shelves by title to avoid duplicate LazyColumn header keys.
                val blockSnapshot = lazy { BlockedContent.snapshot() }
                val summaries = LinkedHashMap<String, MutableList<YTItem>>()

                val sectionList =
                    response["contents"]
                        ?.jsonObject
                        ?.get("tabbedSearchResultsRenderer")
                        ?.jsonObject
                        ?.get("tabs")
                        ?.jsonArray
                        ?.getOrNull(0)
                        ?.jsonObject
                        ?.get("tabRenderer")
                        ?.jsonObject
                        ?.get("content")
                        ?.jsonObject
                        ?.get("sectionListRenderer")
                        ?.jsonObject
                        ?.get("contents")
                        ?.jsonArray
                        ?: response["contents"]
                            ?.jsonObject
                            ?.get("sectionListRenderer")
                            ?.jsonObject
                            ?.get("contents")
                            ?.jsonArray

                val allItems = mutableListOf<Pair<YTItem, String?>>()
                val shelfSummaries = mutableListOf<Pair<String, List<YTItem>>>()

                sectionList?.forEach { sectionElement ->
                    val sectionObj = sectionElement.jsonObject

                    val cardShelf = sectionObj["musicCardShelfRenderer"]?.jsonObject
                    if (cardShelf != null) {
                        val cardItem = parseCardShelfItem(cardShelf)?.let { withTopResultAlbum(it) }
                        if (cardItem != null) {
                            allItems.add(cardItem to "Top result")
                        }
                        cardShelf["contents"]?.jsonArray?.forEach { item ->
                            val itemObj = item.jsonObject
                            val ytItem =
                                parseItem(
                                    itemObj["musicResponsiveListItemRenderer"]?.jsonObject
                                        ?: itemObj["musicTwoRowItemRenderer"]?.jsonObject
                                        ?: itemObj,
                                )
                            if (ytItem is SongItem && ytItem.artists.isEmpty() && cardItem is ArtistItem) {
                                allItems.add(
                                    ytItem.copy(
                                        artists =
                                            listOf(
                                                ArtistTiny(
                                                    id = cardItem.id,
                                                    name = cardItem.title,
                                                    thumbnail = cardItem.thumbnail,
                                                ),
                                            ),
                                    ) to "Top result related",
                                )
                            } else if (ytItem != null) {
                                allItems.add(ytItem to "Top result related")
                            }
                        }
                        return@forEach
                    }

                    val itemSection = sectionObj["itemSectionRenderer"]?.jsonObject
                    val actualContents =
                        itemSection?.get("contents")?.jsonArray
                            ?: JsonArray(listOf(sectionElement))

                    actualContents.forEach { contentElement ->
                        val contentObj = contentElement.jsonObject

                        val oldShelf = contentObj["musicShelfRenderer"]?.jsonObject
                        if (oldShelf != null) {
                            val title =
                                oldShelf["title"]
                                    ?.jsonObject
                                    ?.get("runs")
                                    ?.jsonArray
                                    ?.getOrNull(0)
                                    ?.jsonObject
                                    ?.get("text")
                                    ?.jsonPrimitive
                                    ?.contentOrNull
                                    ?: ""
                            val items = mutableListOf<YTItem>()
                            oldShelf["contents"]?.jsonArray?.forEach { item ->
                                val itemObj = item.jsonObject
                                parseItem(
                                    itemObj["musicResponsiveListItemRenderer"]?.jsonObject
                                        ?: itemObj["musicTwoRowItemRenderer"]?.jsonObject
                                        ?: itemObj,
                                )?.let { items.add(it) }
                            }
                            if (items.isNotEmpty() && !title.equals("Profiles", ignoreCase = true)) {
                                shelfSummaries.add(title to items)
                            }
                            return@forEach
                        }

                        val typeLabel =
                            contentObj["musicResponsiveListItemRenderer"]
                                ?.jsonObject
                                ?.get("flexColumns")
                                ?.jsonArray
                                ?.getOrNull(1)
                                ?.jsonObject
                                ?.get("musicResponsiveListItemFlexColumnRenderer")
                                ?.jsonObject
                                ?.get("text")
                                ?.jsonObject
                                ?.get("runs")
                                ?.jsonArray
                                ?.getOrNull(0)
                                ?.jsonObject
                                ?.get("text")
                                ?.jsonPrimitive
                                ?.contentOrNull

                        val ytItem =
                            parseItem(
                                contentObj["musicResponsiveListItemRenderer"]?.jsonObject
                                    ?: contentObj["musicTwoRowItemRenderer"]?.jsonObject
                                    ?: contentObj,
                            )
                        if (ytItem != null) {
                            if (typeLabel != "Profile") {
                                allItems.add(ytItem to typeLabel)
                            }
                        }
                    }
                }

                val topItems = mutableListOf<YTItem>()
                val unlabeledItems = mutableListOf<YTItem>()
                val categoryItems = mutableMapOf<String, MutableList<YTItem>>()
                for ((item, label) in allItems) {
                    when (label) {
                        "Top result", "Top result related" -> topItems.add(item)
                        "Single" -> categoryItems.getOrPut("Album") { mutableListOf() }.add(item)
                        null -> unlabeledItems.add(item)
                        else -> categoryItems.getOrPut(label) { mutableListOf() }.add(item)
                    }
                }

                if (topItems.isNotEmpty()) {
                    mergeSummary(blockSnapshot, summaries, "", topItems)
                }

                shelfSummaries.forEach { (title, items) ->
                    mergeSummary(blockSnapshot, summaries, title, items)
                }

                if (unlabeledItems.isNotEmpty()) {
                    groupItemsByType(unlabeledItems).forEach { mergeSummary(blockSnapshot, summaries, it.title, it.items) }
                }
                val categoryOrder = listOf("Song", "Video", "Album", "Artist", "Playlist", "Podcast", "Episode")
                val categoryTitles =
                    mapOf(
                        "Song" to "Songs",
                        "Video" to "Videos",
                        "Album" to "Albums",
                        "Artist" to "Artists",
                        "Playlist" to "Playlists",
                        "Podcast" to "Podcasts",
                        "Episode" to "Episodes",
                    )
                for (type in categoryOrder) {
                    val items = categoryItems.remove(type)
                    if (items != null) {
                        mergeSummary(blockSnapshot, summaries, categoryTitles[type] ?: type, items)
                    }
                }
                categoryItems.forEach { (label, items) ->
                    mergeSummary(blockSnapshot, summaries, label, items)
                }

                SearchSummaryPage(
                    summaries.map { (title, items) ->
                        SearchSummary(title, items.toList(), isTopResult = title.isEmpty() && topItems.isNotEmpty())
                    },
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Logger.e("YouTubeSearch", "Search summary failed", e)
                SearchSummaryPage(
                    emptyList(),
                    onlineSearchFailed = true,
                    onlineSearchError = e.toYouTubeRequestError(),
                )
            }
        }

    private fun mergeSummary(
        blockSnapshot: Lazy<SongBlockSnapshot>,
        summaries: LinkedHashMap<String, MutableList<YTItem>>,
        title: String,
        items: List<YTItem>,
    ) {
        if (items.isEmpty()) return
        val visibleItems = BlockedContent.filterItems(items, blockSnapshot.value)
        if (visibleItems.isEmpty()) return
        val bucket = summaries.getOrPut(title) { mutableListOf() }
        val seen = HashSet<String>(bucket.size + visibleItems.size).apply { addAll(bucket.map { it.id }) }
        for (item in visibleItems) {
            if (seen.add(item.id)) bucket.add(item)
        }
    }

    private fun groupItemsByType(items: List<YTItem>): List<SearchSummary> {
        val grouped =
            items.groupBy { item ->
                when (item) {
                    is EpisodeItem -> {
                        "Episodes"
                    }

                    is PodcastItem -> {
                        "Podcasts"
                    }

                    is AlbumItem -> {
                        "Albums"
                    }

                    is ArtistItem -> {
                        if (item.subscribers != null && item.subscribers.contains("Verified")) "Verified Artists" else "Artists"
                    }

                    is PlaylistItem -> {
                        "Playlists"
                    }

                    is BrowseItem -> {
                        "Browse"
                    }

                    is SongItem -> {
                        when {
                            item.isVideoSong -> "Videos"
                            else -> "Songs"
                        }
                    }
                }
            }
        val sectionOrder =
            listOf(
                "Songs",
                "Videos",
                "Albums",
                "Artists",
                "Verified Artists",
                "Playlists",
                "Podcasts",
                "Episodes",
                "Browse",
            )
        return sectionOrder.mapNotNull { sectionName ->
            grouped[sectionName]?.takeIf { it.isNotEmpty() }?.let { groupItems ->
                SearchSummary(title = sectionName, items = groupItems)
            }
        }
    }

    suspend fun getSearchSuggestions(query: String): SearchSuggestions? =
        try {
            val response =
                innerTube
                    .getSearchSuggestions(YouTubeClient.WEB_REMIX, query, setLogin = false)
                    .bodyLimited<JsonObject>(SMALL_RESPONSE_LIMIT)
            val contents = response["contents"]?.jsonArray

            val queries =
                contents
                    ?.getOrNull(0)
                    ?.jsonObject
                    ?.get("searchSuggestionsSectionRenderer")
                    ?.jsonObject
                    ?.get("contents")
                    ?.jsonArray
                    ?.mapNotNull { content ->
                        content.jsonObject["searchSuggestionRenderer"]
                            ?.jsonObject
                            ?.get("suggestion")
                            ?.jsonObject
                            ?.get("runs")
                            ?.jsonArray
                            ?.joinToString("") { it.jsonObject["text"]?.jsonPrimitive?.contentOrNull ?: "" }
                    }.orEmpty()

            val items =
                contents
                    ?.getOrNull(1)
                    ?.jsonObject
                    ?.get("searchSuggestionsSectionRenderer")
                    ?.jsonObject
                    ?.get("contents")
                    ?.jsonArray
                    ?.mapNotNull { content ->
                        parseItem(content.jsonObject["musicResponsiveListItemRenderer"]?.jsonObject)
                    }.orEmpty()

            SearchSuggestions(queries = queries, recommendedItems = BlockedContent.filterItems(items, BlockedContent.feedSnapshot()))
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

    suspend fun getSearchHistory(): List<YouTubeSearchHistoryEntry>? {
        if (!innerTube.hasSapCookieAuth()) return null
        return try {
            val response =
                innerTube
                    .getSearchSuggestions(YouTubeClient.WEB_REMIX, input = "", setLogin = true)
                    .also { check(it.status.isSuccess()) { "Search history read failed with HTTP ${it.status.value}" } }
                    .bodyLimited<JsonObject>(SMALL_RESPONSE_LIMIT)
            val currentRenderers = response.findAllObjects("historySuggestionRenderer").map { it to true }
            val legacyRenderers = response.findAllObjects("searchSuggestionRenderer").map { it to false }
            (currentRenderers + legacyRenderers)
                .mapNotNull { (renderer, isHistoryRenderer) ->
                    val feedbackToken =
                        renderer["serviceEndpoint"]?.jsonObject.feedbackToken()
                            ?: renderer["defaultServiceEndpoint"]?.jsonObject.feedbackToken()
                            ?: renderer["toggledServiceEndpoint"]?.jsonObject.feedbackToken()
                            ?: renderer
                                .findFirstObject("feedbackEndpoint")
                                ?.get("feedbackToken")
                                ?.jsonPrimitive
                                ?.contentOrNull
                    val iconType =
                        renderer["icon"]
                            ?.jsonObject
                            ?.get("iconType")
                            ?.jsonPrimitive
                            ?.contentOrNull
                    if (!isHistoryRenderer && iconType != "HISTORY" && iconType != "SEARCH_HISTORY" && feedbackToken == null) {
                        return@mapNotNull null
                    }
                    val query =
                        renderer["suggestion"]?.jsonObject.runText()
                            ?: renderer["navigationEndpoint"]
                                ?.jsonObject
                                ?.get("searchEndpoint")
                                ?.jsonObject
                                ?.get("query")
                                ?.jsonPrimitive
                                ?.contentOrNull
                    query
                        ?.trim()
                        ?.takeIf(String::isNotEmpty)
                        ?.let { YouTubeSearchHistoryEntry(it, feedbackToken) }
                }.distinctBy { it.query.lowercase() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    suspend fun removeSearchHistoryItems(feedbackTokens: List<String>) {
        val tokens = feedbackTokens.filter(String::isNotBlank).distinct()
        if (tokens.isEmpty()) return
        val response = innerTube.feedback(YouTubeClient.WEB_REMIX, tokens)
        check(response.status.isSuccess()) { "Search history removal failed with HTTP ${response.status.value}" }
    }

    suspend fun clearSearchHistory(
        initialFeedbackTokens: List<String>,
        onProgress: (Int) -> Unit,
    ) {
        val session = innerTube.sessionSnapshot()
        if (!innerTube.hasSapCookieAuth(session)) return
        val requestTube = innerTube.createIsolatedSession(true)
        requestTube.replaceSession(
            session.cookie,
            session.visitorData,
            session.dataSyncId,
            session.authUser,
            session.useLoginForBrowse,
            session.delegatedSessionId,
        )

        suspend fun ensureSession() {
            currentCoroutineContext().ensureActive()
            val current = innerTube.sessionSnapshot()
            if (current != session && !current.isDelegationInstallationOf(session) && !current.isVisitorPublicationOf(session)) {
                throw CancellationException("InnerTube session changed")
            }
        }
        try {
            awaitPendingHistoryWrites()
            val requestOperations = YouTubeSearchOperations(requestTube)
            var tokens = initialFeedbackTokens.filter(String::isNotBlank).distinct()
            val removedTokens = mutableSetOf<String>()
            var staleReads = 0
            repeat(MAX_SEARCH_HISTORY_CLEAR_PAGES) {
                ensureSession()
                if (tokens.isEmpty()) {
                    tokens =
                        checkNotNull(requestOperations.getSearchHistory().also { ensureSession() }) { "Could not load search history" }
                            .mapNotNull(YouTubeSearchHistoryEntry::feedbackToken)
                    if (tokens.isEmpty()) return
                }
                val pending = tokens.filter { it.isNotBlank() && it !in removedTokens }
                if (pending.isEmpty()) {
                    if (++staleReads >= MAX_STALE_SEARCH_HISTORY_READS) error("Search history removal made no progress")
                } else {
                    ensureSession()
                    requestOperations.removeSearchHistoryItems(pending)
                    ensureSession()
                    removedTokens += pending
                    onProgress(removedTokens.size)
                    staleReads = 0
                }
                tokens = emptyList()
                delay(200.milliseconds)
            }
            error("Search history exceeds the clear limit")
        } finally {
            requestTube.close()
        }
    }

    suspend fun searchFiltered(
        query: String,
        filter: SearchFilter,
        continuation: SearchContinuation?,
        recordSearchHistory: Boolean,
        throwOnFailure: Boolean = false,
        applyContentFilters: Boolean = true,
    ): SearchResultPage? =
        withContext(responseDecodeDispatcher) {
            searchFilteredOnCaller(query, filter, continuation, recordSearchHistory, throwOnFailure, applyContentFilters)
        }

    private suspend fun searchFilteredOnCaller(
        query: String,
        filter: SearchFilter,
        continuation: SearchContinuation?,
        recordSearchHistory: Boolean,
        throwOnFailure: Boolean = false,
        applyContentFilters: Boolean = true,
    ): SearchResultPage? =
        try {
            val page = requestSearch(query, recordSearchHistory, filter, continuation)
            val response = page.body
            val items = mutableListOf<YTItem>()

            val continuationShelf = response.searchContinuationShelf()
            continuationShelf?.items?.forEach { item ->
                parseItem(item)?.let(items::add)
            }

            val contents =
                response["contents"]
                    ?.jsonObject
                    ?.get("tabbedSearchResultsRenderer")
                    ?.jsonObject
                    ?.get("tabs")
                    ?.jsonArray
                    ?.getOrNull(0)
                    ?.jsonObject
                    ?.get("tabRenderer")
                    ?.jsonObject
                    ?.get("content")
                    ?.jsonObject
                    ?.get("sectionListRenderer")
                    ?.jsonObject
                    ?.get("contents")
                    ?.jsonArray
                    ?: response["contents"]
                        ?.jsonObject
                        ?.get("sectionListRenderer")
                        ?.jsonObject
                        ?.get("contents")
                        ?.jsonArray

            val shelves =
                contents
                    ?.flatMap { section ->
                        val sectionObj = section.jsonObject
                        buildList {
                            sectionObj["musicShelfRenderer"]?.jsonObject?.let(::add)
                            sectionObj["musicPlaylistShelfRenderer"]?.jsonObject?.let(::add)
                            sectionObj["musicCarouselShelfRenderer"]?.jsonObject?.let(::add)
                            sectionObj["itemSectionRenderer"]
                                ?.jsonObject
                                ?.get("contents")
                                ?.jsonArray
                                ?.forEach { nested ->
                                    val nestedObj = nested.jsonObject
                                    nestedObj["musicShelfRenderer"]?.jsonObject?.let(::add)
                                    nestedObj["musicPlaylistShelfRenderer"]?.jsonObject?.let(::add)
                                    nestedObj["musicCarouselShelfRenderer"]?.jsonObject?.let(::add)
                                }
                        }
                    }?.distinct()
                    .orEmpty()

            shelves.forEach { shelf ->
                shelf["contents"]?.jsonArray?.forEach { item ->
                    parseItem(item.jsonObject)?.let { items.add(it) }
                }
            }

            if (shelves.isEmpty()) {
                contents?.forEach { section ->
                    val sectionObj = section.jsonObject
                    sectionObj["itemSectionRenderer"]
                        ?.jsonObject
                        ?.get("contents")
                        ?.jsonArray
                        ?.forEach { item ->
                            parseItem(item.jsonObject)?.let(items::add)
                        }
                }
            }

            // Profiles and Podcasts can nest result renderers under extra itemSection or carousel wrappers.
            if (items.isEmpty() || filter in setOf(SearchFilter.PODCAST, SearchFilter.EPISODE, SearchFilter.PROFILE)) {
                fun collectNested(element: JsonElement) {
                    when (element) {
                        is JsonObject -> {
                            if (element.keys.any { it.endsWith("Renderer") }) {
                                parseItem(element)?.let(items::add)
                            }
                            element.values.forEach(::collectNested)
                        }

                        is JsonArray -> {
                            element.forEach(::collectNested)
                        }

                        else -> {}
                    }
                }
                collectNested(response)
            }

            val nextContinuation =
                continuationShelf?.continuation
                    ?: shelves
                        .lastOrNull()
                        ?.get("continuations")
                        ?.jsonArray
                        ?.getOrNull(0)
                        ?.jsonObject
                        ?.get("nextContinuationData")
                        ?.jsonObject
                        ?.get("continuation")
                        ?.jsonPrimitive
                        ?.contentOrNull
                    ?: response["continuationContents"]
                        ?.jsonObject
                        ?.get("musicShelfContinuation")
                        ?.jsonObject
                        ?.get("continuations")
                        ?.jsonArray
                        ?.getOrNull(0)
                        ?.jsonObject
                        ?.get("nextContinuationData")
                        ?.jsonObject
                        ?.get("continuation")
                        ?.jsonPrimitive
                        ?.contentOrNull

            val results = items.distinctBy { it.id }.filterEpisodeSearchResults(filter)
            SearchResultPage(
                if (applyContentFilters) BlockedContent.filterItems(results) else results,
                nextContinuation?.let { page.continuation(it, continuation) },
            )
        } catch (e: CancellationException) {
            throw e
        } catch (error: Exception) {
            if (throwOnFailure) throw error
            SearchResultPage(
                emptyList(),
                onlineSearchFailed = true,
                onlineSearchError = error.toYouTubeRequestError(),
            )
        }
}
