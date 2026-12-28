/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.api.concerts

import com.metrolist.shared.network.QuietHttpFailures
import com.metrolist.shared.network.bodyAsTextLimited
import com.metrolist.shared.utils.normalizeForSearch
import io.ktor.client.HttpClient
import io.ktor.client.request.parameter
import io.ktor.client.request.prepareGet
import io.ktor.http.HttpStatusCode
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

data class Concert(
    val id: String,
    val name: String,
    val url: String?,
    /** Venue-local date as yyyy-MM-dd, or null while it is to be announced. */
    val date: String?,
    val time: String?,
    val venue: String?,
    val city: String?,
    val status: String?,
    val artists: List<String>,
)

class TicketmasterException(
    val status: Int,
) : Exception("Ticketmaster request failed (HTTP $status)")

object TicketmasterConcerts {
    private const val EVENTS_URL = "https://app.ticketmaster.com/discovery/v2/events.json"
    private const val MAX_RESPONSE_BYTES = 4 * 1024 * 1024
    private const val PAGE_SIZE = 100

    // The API serves no results past the thousandth.
    private const val MAX_PAGES = 10

    // The free quota allows five requests per second.
    const val REQUEST_INTERVAL_MS = 250L

    /** Upcoming music events in [countryCode] whose line-up includes [artist]. */
    suspend fun upcoming(
        client: HttpClient,
        apiKey: String,
        artist: String,
        countryCode: String,
        city: String,
    ): List<Concert> {
        val found = mutableListOf<Concert>()
        var page = 0
        var pageCount: Int
        do {
            if (page > 0) delay(REQUEST_INTERVAL_MS)
            val body = fetch(client, apiKey, artist, countryCode, city, page)
            found += parse(body, artist)
            pageCount = pageCount(body)
            page++
        } while (page < minOf(pageCount, MAX_PAGES))
        return found
    }

    private suspend fun fetch(
        client: HttpClient,
        apiKey: String,
        artist: String,
        countryCode: String,
        city: String,
        page: Int,
    ): String {
        repeat(2) {
            val (status, body) = request(client, apiKey, artist, countryCode, city, page)
            if (status == HttpStatusCode.OK && body != null) return body
            if (status != HttpStatusCode.TooManyRequests) throw TicketmasterException(status.value)
            delay(1_000)
        }
        throw TicketmasterException(HttpStatusCode.TooManyRequests.value)
    }

    private fun pageCount(body: String): Int =
        Json
            .parseToJsonElement(body)
            .jsonObject
            .child("page")
            ?.text("totalPages")
            ?.toIntOrNull() ?: 1

    // The key travels in the query string, so these requests stay out of the failure log.
    private suspend fun request(
        client: HttpClient,
        apiKey: String,
        artist: String,
        countryCode: String,
        city: String,
        page: Int,
    ): Pair<HttpStatusCode, String?> =
        withContext(QuietHttpFailures) {
            client
                .prepareGet(EVENTS_URL) {
                    parameter("apikey", apiKey)
                    parameter("keyword", artist)
                    parameter("countryCode", countryCode)
                    if (city.isNotBlank()) parameter("city", city)
                    parameter("classificationName", "music")
                    parameter("sort", "date,asc")
                    parameter("size", PAGE_SIZE)
                    parameter("page", page)
                }.execute { it.status to it.bodyAsTextLimited(MAX_RESPONSE_BYTES) }
        }

    internal fun parse(
        body: String,
        artist: String,
    ): List<Concert> {
        val wanted = artist.normalizeForSearch()
        val events =
            Json
                .parseToJsonElement(body)
                .jsonObject
                .child("_embedded")
                ?.objects("events")
                .orEmpty()
        return events.mapNotNull { event ->
            val embedded = event.child("_embedded")
            // The keyword also matches tributes and event titles, so require the artist on the line-up.
            if (embedded?.objects("attractions").orEmpty().none { it.text("name")?.normalizeForSearch() == wanted }) {
                return@mapNotNull null
            }
            val venue = embedded?.objects("venues")?.firstOrNull()
            val start = event.child("dates")?.child("start")
            Concert(
                id = event.text("id") ?: return@mapNotNull null,
                name = event.text("name") ?: return@mapNotNull null,
                url = event.text("url")?.takeIf { it.startsWith("https://") },
                date = start?.text("localDate"),
                time = start?.text("localTime")?.take(5),
                venue = venue?.text("name"),
                city = venue?.child("city")?.text("name"),
                status = event.child("dates")?.child("status")?.text("code"),
                artists = listOf(artist),
            )
        }
    }

    /** Joins events that several artists play, such as festivals, and orders them by date. */
    fun merge(concerts: List<Concert>): List<Concert> =
        concerts
            .groupBy { it.id }
            .map { (_, same) -> same.first().copy(artists = same.flatMap { it.artists }.distinct()) }
            .sortedWith(compareBy<Concert, String?>(nullsLast()) { it.date }.thenBy { it.time }.thenBy { it.name })

    private fun JsonObject.child(key: String): JsonObject? = get(key) as? JsonObject

    private fun JsonObject.objects(key: String): List<JsonObject> = get(key)?.jsonArray?.map(JsonElement::jsonObject).orEmpty()

    private fun JsonObject.text(key: String): String? = get(key)?.jsonPrimitive?.content?.takeIf { it.isNotBlank() }
}
