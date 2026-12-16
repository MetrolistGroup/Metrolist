package com.metrolist.android.ui.tv

import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.ArtistItem
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.BrowseItem
import com.metrolist.shared.model.EpisodeItem
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.PodcastItem
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.model.isAvailableOffline
import com.metrolist.shared.state.SongMetadataState
import com.metrolist.shared.ui.screens.HomeShelf

private const val SUBTITLE_SEPARATOR = " • "

/** Maps Home shelves to TV rows. [cachedSongIds] is non-null while offline and limits playable items to cached ones. */
internal fun List<HomeShelf>.toTvShelves(cachedSongIds: Set<String>?): List<TvShelf> =
    map { shelf ->
        TvShelf(
            id = shelf.key,
            title = shelf.title.takeIf(String::isNotBlank),
            cards = shelf.items.toTvCards(cachedSongIds),
        )
    }

/** Maps items to cards with ids that are unique within the list. A non-null [cachedSongIds] dims items that are not cached. */
internal fun List<YTItem>.toTvCards(cachedSongIds: Set<String>?): List<TvCard> {
    val seen = HashSet<String>()
    return map { item ->
        val base = item.tvCardId()
        val id = if (seen.add(base)) base else "${base}_${seen.size}".also(seen::add)
        item.toTvCard(id, enabled = !item.isUnavailable && (cachedSongIds == null || item.isAvailableOffline(cachedSongIds)))
    }
}

private fun YTItem.toTvCard(
    id: String,
    enabled: Boolean,
): TvCard {
    val displayed = (this as? SongItem)?.let(SongMetadataState::apply) ?: this
    return TvCard(
        id = id,
        title = displayed.title,
        subtitle = displayed.tvSubtitle(),
        imageUrl = displayed.thumbnail,
        enabled = enabled,
        payload = this,
    )
}

private fun YTItem.tvCardId(): String =
    when (this) {
        is SongItem -> "song_$id"
        is AlbumItem -> "album_$id"
        is ArtistItem -> "artist_$id"
        is PlaylistItem -> "playlist_$id"
        is PodcastItem -> "podcast_$id"
        is EpisodeItem -> "episode_$id"
        is BrowseItem -> "browse_${id}_${params.orEmpty()}"
    }

private fun List<ArtistTiny>.names(): String? = joinToString(", ") { it.name }.takeIf(String::isNotBlank)

private fun YTItem.tvSubtitle(): String? =
    when (this) {
        is SongItem -> artists.names()
        is AlbumItem -> listOfNotNull(artists.names(), year).joinToString(SUBTITLE_SEPARATOR)
        is ArtistItem -> subscribers
        is PlaylistItem -> subtitle ?: author
        is PodcastItem -> listOfNotNull(author, episodeCount).joinToString(SUBTITLE_SEPARATOR)
        is EpisodeItem -> listOfNotNull(author?.name, subtitle).joinToString(SUBTITLE_SEPARATOR)
        is BrowseItem -> subtitle
    }?.takeIf(String::isNotBlank)
