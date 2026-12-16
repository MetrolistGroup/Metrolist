package com.metrolist.android.ui.tv

import android.view.View
import android.widget.ImageView
import android.widget.TextView
import coil3.imageLoader
import coil3.request.ImageRequest
import coil3.request.crossfade
import coil3.request.target
import com.metrolist.android.R
import com.metrolist.shared.viewmodels.PlayerViewModel

/** The now-playing bar under the content. Center opens the player. It is hidden while nothing is queued. */
internal class TvMiniPlayer(
    private val root: View,
    onOpen: () -> Unit,
) {
    private val artwork: ImageView = root.findViewById(R.id.tv_mini_artwork)
    private val title: TextView = root.findViewById(R.id.tv_mini_title)
    private val artist: TextView = root.findViewById(R.id.tv_mini_artist)
    private val state: ImageView = root.findViewById(R.id.tv_mini_state)
    private var artworkUrl: String? = null

    init {
        artwork.clipToOutline = true
        root.setOnClickListener { onOpen() }
    }

    fun render(ui: PlayerViewModel.PlayerUiState) {
        val song = ui.currentSong
        root.visibility = if (song == null) View.GONE else View.VISIBLE
        if (song == null) return
        title.text = song.title
        artist.text = song.artists.joinToString { it.name }
        state.setImageResource(if (ui.isPlaying) R.drawable.ic_tv_pause else R.drawable.ic_tv_play)
        val url = song.displayThumbnail
        if (url != artworkUrl) {
            artworkUrl = url
            artwork.loadTvArtwork(url)
        }
    }
}

/** Loads [url] into this view with the app's Coil loader. A null URL clears the view. */
internal fun ImageView.loadTvArtwork(url: String?) {
    if (url == null) {
        setImageDrawable(null)
        return
    }
    context.imageLoader.enqueue(
        ImageRequest
            .Builder(context)
            .data(url)
            .crossfade(true)
            .target(this)
            .build(),
    )
}
