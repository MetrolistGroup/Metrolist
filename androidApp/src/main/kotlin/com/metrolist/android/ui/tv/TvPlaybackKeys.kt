package com.metrolist.android.ui.tv

import android.view.KeyEvent
import com.metrolist.shared.viewmodels.PlayerViewModel

/** Handles the remote's media keys for the whole TV interface. */
internal class TvPlaybackKeys(
    private val viewModel: PlayerViewModel,
    private val seeker: TvSeeker,
) {
    /** Returns true when [keyCode] is a media key this class handled. */
    fun onKeyDown(
        keyCode: Int,
        event: KeyEvent,
    ): Boolean {
        val isPlaying = viewModel.uiState.value.isPlaying
        val first = event.repeatCount == 0
        when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> {
                if (first) viewModel.togglePlayPause()
            }

            KeyEvent.KEYCODE_MEDIA_PLAY -> {
                if (first && !isPlaying) viewModel.togglePlayPause()
            }

            KeyEvent.KEYCODE_MEDIA_PAUSE -> {
                if (first && isPlaying) viewModel.togglePlayPause()
            }

            KeyEvent.KEYCODE_MEDIA_NEXT -> {
                if (first) viewModel.next()
            }

            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> {
                if (first) viewModel.previous()
            }

            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD -> {
                seeker.seek(1, event.repeatCount)
            }

            KeyEvent.KEYCODE_MEDIA_REWIND -> {
                seeker.seek(-1, event.repeatCount)
            }

            else -> {
                return false
            }
        }
        return true
    }
}
