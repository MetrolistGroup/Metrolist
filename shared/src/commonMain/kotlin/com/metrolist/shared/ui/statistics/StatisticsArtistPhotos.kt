package com.metrolist.shared.ui.statistics

import androidx.compose.runtime.Stable
import androidx.compose.runtime.mutableStateMapOf
import com.metrolist.shared.db.HistoryArtistStatistic
import kotlinx.coroutines.CancellationException

/** Artist photos looked up on YouTube Music. Song credits carry none, so statistics show a song cover until one loads. */
@Stable
class StatisticsArtistPhotos {
    private val photos = mutableStateMapOf<String, String>()
    private val searched = mutableSetOf<String>()

    fun applyTo(artists: List<HistoryArtistStatistic>): List<HistoryArtistStatistic> =
        artists.map { artist -> photos[artist.rankingKey]?.let { artist.copy(thumbnailUrl = it) } ?: artist }

    suspend fun load(artist: HistoryArtistStatistic) {
        if (artist.rankingKey in searched) return
        val photo =
            try {
                artist.findArtist(allowOfflineFallback = false)?.thumbnail
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Try again the next time the artist is shown.
                return
            }
        searched += artist.rankingKey
        photo?.let { photos[artist.rankingKey] = it }
    }
}
