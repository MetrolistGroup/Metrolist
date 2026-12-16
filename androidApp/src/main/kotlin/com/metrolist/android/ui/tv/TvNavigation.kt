package com.metrolist.android.ui.tv

import androidx.fragment.app.Fragment
import com.metrolist.shared.model.AlbumItem
import com.metrolist.shared.model.ArtistItem
import com.metrolist.shared.model.PlaylistItem
import com.metrolist.shared.model.PodcastItem
import com.metrolist.shared.model.YTItem
import com.metrolist.shared.ui.components.CollectionPreviews

/** A detail screen that can be pushed on top of the current TV screen. */
sealed interface TvDetailTarget {
    data class Album(
        val id: String,
    ) : TvDetailTarget

    data class Artist(
        val id: String,
    ) : TvDetailTarget

    data class Playlist(
        val id: String,
        val thumbnail: String? = null,
    ) : TvDetailTarget

    data class Podcast(
        val id: String,
    ) : TvDetailTarget

    data object History : TvDetailTarget
}

/** Implemented by the activity that hosts TV screens. */
interface TvNavigator {
    /** Pushes [target] on the back stack. Back pops it and returns focus to the view that opened it. */
    fun open(target: TvDetailTarget)
}

internal fun TvDetailTarget.createFragment(): Fragment =
    when (this) {
        is TvDetailTarget.Album -> TvAlbumFragment.newInstance(id)
        is TvDetailTarget.Artist -> TvArtistFragment.newInstance(id)
        is TvDetailTarget.Playlist -> TvPlaylistFragment.newInstance(id, thumbnail)
        is TvDetailTarget.Podcast -> TvPodcastFragment.newInstance(id)
        TvDetailTarget.History -> TvHistoryFragment()
    }

/** Opens [target] above the current screen. Does nothing when the host is not a [TvNavigator]. */
fun Fragment.openTvDetail(target: TvDetailTarget) {
    (activity as? TvNavigator)?.open(target)
}

/**
 * Opens the detail screen of an album, artist, playlist or podcast. Returns false for items without
 * one (songs, episodes and browse items), so the caller can handle them.
 */
fun Fragment.openTvItem(item: YTItem): Boolean {
    val target =
        when (item) {
            is AlbumItem -> TvDetailTarget.Album(item.id)
            is ArtistItem -> TvDetailTarget.Artist(item.id)
            is PlaylistItem -> TvDetailTarget.Playlist(item.id, item.thumbnail)
            is PodcastItem -> TvDetailTarget.Podcast(item.id)
            else -> return false
        }
    CollectionPreviews.record(item)
    openTvDetail(target)
    return true
}
