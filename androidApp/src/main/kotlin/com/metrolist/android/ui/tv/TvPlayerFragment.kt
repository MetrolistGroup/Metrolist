package com.metrolist.android.ui.tv

import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.widget.SeekBar
import android.widget.TextView
import androidx.annotation.DrawableRes
import androidx.fragment.app.Fragment
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.LinearSmoothScroller
import androidx.recyclerview.widget.RecyclerView
import com.metrolist.android.R
import com.metrolist.shared.api.lyrics.LyricsUtils
import com.metrolist.shared.utils.formatDuration
import com.metrolist.shared.viewmodels.PlayerViewModel
import com.metrolist.shared.viewmodels.PlayerViewModel.PlayerUiState
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject

/**
 * Full-screen TV player: large artwork, title and artist, a seek bar and a labeled controls row. The
 * lyrics button swaps the artist area for large lyrics that follow playback. Everything goes through
 * the phone's [PlayerViewModel], so playback, likes and lyrics providers match the other screens.
 *
 * With the seek bar focused, Left and Right seek by the seek duration, and holding a key seeks by
 * larger steps.
 */
class TvPlayerFragment : Fragment(R.layout.tv_player_fragment) {
    private val viewModel: PlayerViewModel by inject()
    private val seeker: TvSeeker get() = (requireActivity() as TvActivity).seeker

    private lateinit var artwork: TvSquareImageView
    private lateinit var title: TextView
    private lateinit var artist: TextView
    private lateinit var elapsed: TextView
    private lateinit var durationText: TextView
    private lateinit var seekBar: SeekBar
    private lateinit var lyricsList: RecyclerView
    private lateinit var lyricsStatus: TextView
    private lateinit var playPause: TextView
    private lateinit var repeat: TextView
    private lateinit var shuffle: TextView
    private lateinit var like: TextView
    private lateinit var lyricsButton: TextView
    private lateinit var defaultFocus: TvDefaultFocus
    private val lyricsAdapter = TvLyricsAdapter()

    // Kept on the fragment so they survive the view being recreated when the queue screen is shown.
    private var lyricsVisible = false
    private var focusedControl = R.id.tv_control_play_pause
    private var lyricsRequestedFor: String? = null
    private var artworkUrl: String? = null

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        artwork = view.findViewById(R.id.tv_player_artwork)
        title = view.findViewById(R.id.tv_player_title)
        artist = view.findViewById(R.id.tv_player_artist)
        elapsed = view.findViewById(R.id.tv_player_elapsed)
        durationText = view.findViewById(R.id.tv_player_duration)
        seekBar = view.findViewById(R.id.tv_player_seek)
        lyricsList = view.findViewById(R.id.tv_player_lyrics)
        lyricsStatus = view.findViewById(R.id.tv_player_lyrics_status)
        playPause = view.findViewById(R.id.tv_control_play_pause)
        repeat = view.findViewById(R.id.tv_control_repeat)
        shuffle = view.findViewById(R.id.tv_control_shuffle)
        like = view.findViewById(R.id.tv_control_like)
        lyricsButton = view.findViewById(R.id.tv_control_lyrics)
        defaultFocus = TvDefaultFocus(view)
        artwork.clipToOutline = true
        artworkUrl = null

        lyricsList.layoutManager = LinearLayoutManager(requireContext())
        lyricsList.adapter = lyricsAdapter
        lyricsList.itemAnimator = null

        bindControls(view)
        seekBar.setOnKeyListener(::onSeekKey)

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                launch { viewModel.uiState.collect(::render) }
                launch {
                    viewModel.currentPosition.collect { renderPosition(it) }
                }
            }
        }
    }

    private fun bindControls(root: View) {
        val controls =
            listOf<Pair<Int, () -> Unit>>(
                R.id.tv_control_previous to viewModel::previous,
                R.id.tv_control_play_pause to viewModel::togglePlayPause,
                R.id.tv_control_next to viewModel::next,
                R.id.tv_control_repeat to viewModel::toggleRepeat,
                R.id.tv_control_shuffle to viewModel::toggleShuffle,
                R.id.tv_control_like to viewModel::toggleLike,
                R.id.tv_control_queue to { (requireActivity() as TvActivity).openQueue() },
                R.id.tv_control_lyrics to ::toggleLyrics,
            )
        controls.forEach { (id, action) ->
            root.findViewById<View>(id).apply {
                setOnClickListener { action() }
                setOnFocusChangeListener { _, hasFocus -> if (hasFocus) focusedControl = id }
            }
        }
        defaultFocus.onDataArrived(hasData = true) { root.findViewById(focusedControl) }
    }

    private fun toggleLyrics() {
        lyricsVisible = !lyricsVisible
        lyricsRequestedFor = null
        render(viewModel.uiState.value)
    }

    private fun render(state: PlayerUiState) {
        val song = state.currentSong
        if (song == null) {
            (requireActivity() as TvActivity).closeOverlay()
            return
        }
        title.text = song.title
        artist.text = song.artists.joinToString { it.name }
        val url = song.displayThumbnail
        if (url != artworkUrl) {
            artworkUrl = url
            artwork.loadTvArtwork(url)
        }
        playPause.setLabel(if (state.isPlaying) R.string.pause else R.string.play, iconFor(state.isPlaying))
        repeat.setLabel(
            when (state.repeatMode) {
                1 -> R.string.repeat_mode_one
                2 -> R.string.repeat_mode_all
                else -> R.string.repeat_mode_off
            },
            if (state.repeatMode == 1) R.drawable.ic_tv_repeat_one else R.drawable.ic_tv_repeat,
        )
        repeat.alpha = if (state.repeatMode == 0) INACTIVE_ALPHA else 1f
        shuffle.alpha = if (state.isShuffleOn) 1f else INACTIVE_ALPHA
        like.setLabel(
            if (song.isLiked) R.string.unlike else R.string.action_like,
            if (song.isLiked) R.drawable.ic_tv_favorite else R.drawable.ic_tv_favorite_border,
        )
        lyricsButton.alpha = if (lyricsVisible) 1f else INACTIVE_ALPHA
        durationText.text = if (state.duration > 0L) formatDuration(state.duration) else ""
        seekBar.max = state.duration.coerceIn(0L, Int.MAX_VALUE.toLong()).toInt()
        seekBar.isEnabled = state.duration > 0L && !state.isLive
        renderLyrics(state, song.id)
    }

    private fun renderLyrics(
        state: PlayerUiState,
        songId: String,
    ) {
        val song = state.currentSong ?: return
        artist.visibility = if (lyricsVisible) View.GONE else View.VISIBLE
        if (!lyricsVisible) {
            lyricsList.visibility = View.GONE
            lyricsStatus.visibility = View.GONE
            return
        }
        if (lyricsRequestedFor != songId) {
            lyricsRequestedFor = songId
            viewModel.loadLyrics(song)
        }
        val synced = LyricsUtils.hasPlaybackTiming(state.lyrics)
        lyricsAdapter.submit(state.lyrics)
        val hasLines = state.lyrics.isNotEmpty()
        lyricsList.visibility = if (hasLines) View.VISIBLE else View.GONE
        // Plain lyrics have no active line, so the list takes focus to be scrolled with Up and Down.
        lyricsList.isFocusable = hasLines && !synced
        val message =
            when {
                hasLines -> null
                state.isLyricsLoading -> R.string.loading
                else -> R.string.no_lyrics_for_this_track
            }
        lyricsStatus.visibility = if (message == null) View.GONE else View.VISIBLE
        if (message != null) lyricsStatus.setText(message)
        renderPosition(viewModel.currentPosition.value)
    }

    private fun renderPosition(positionMs: Long) {
        val shown = seeker.pendingPosition() ?: positionMs
        elapsed.text = formatDuration(shown)
        seekBar.progress = shown.coerceIn(0L, seekBar.max.toLong()).toInt()
        if (!lyricsVisible) return
        val state = viewModel.uiState.value
        if (!LyricsUtils.hasPlaybackTiming(state.lyrics)) {
            lyricsAdapter.setActive(TvLyricsAdapter.NO_ACTIVE_LINE)
            return
        }
        val index = LyricsUtils.findCurrentLineIndex(state.lyrics, LyricsUtils.lyricsPositionForOffset(shown, state.lyricsOffsetMs))
        if (lyricsAdapter.setActive(index) && index >= 0) centerLine(index)
    }

    private fun centerLine(index: Int) {
        val scroller =
            object : LinearSmoothScroller(requireContext()) {
                override fun calculateDtToFit(
                    viewStart: Int,
                    viewEnd: Int,
                    boxStart: Int,
                    boxEnd: Int,
                    snapPreference: Int,
                ) = (boxStart + (boxEnd - boxStart) / 2) - (viewStart + (viewEnd - viewStart) / 2)
            }
        scroller.targetPosition = index
        lyricsList.layoutManager?.startSmoothScroll(scroller)
    }

    private fun onSeekKey(
        view: View,
        keyCode: Int,
        event: KeyEvent,
    ): Boolean {
        val direction =
            when (keyCode) {
                KeyEvent.KEYCODE_DPAD_LEFT -> -1
                KeyEvent.KEYCODE_DPAD_RIGHT -> 1
                else -> return false
            }
        if (event.action == KeyEvent.ACTION_DOWN) {
            seeker.seek(direction, event.repeatCount)?.let { renderPosition(it) }
        }
        return true
    }

    private fun TextView.setLabel(
        label: Int,
        @DrawableRes icon: Int,
    ) {
        setText(label)
        setCompoundDrawablesRelativeWithIntrinsicBounds(0, icon, 0, 0)
    }

    @DrawableRes
    private fun iconFor(isPlaying: Boolean) = if (isPlaying) R.drawable.ic_tv_pause else R.drawable.ic_tv_play

    private companion object {
        const val INACTIVE_ALPHA = 0.6f
    }
}
