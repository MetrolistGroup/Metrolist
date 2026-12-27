package com.metrolist.shared.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.metrolist.shared.ui.haptics.HapticEvent
import com.metrolist.shared.ui.haptics.MetrolistHaptics
import com.metrolist.shared.utils.Logger
import com.metrolist.shared.viewmodels.PlayerViewModel

/** Button actions shared by every player control layout. Play and pause have no haptic feedback here. */
internal class PlayerTransport(
    private val viewModel: PlayerViewModel,
    private val haptics: MetrolistHaptics,
) {
    fun togglePlay() {
        Logger.d("Haptics", "Trigger PlayerScreen play pause click")
        viewModel.togglePlayPause()
    }

    fun skipPrevious() = press("previous click", viewModel::previous)

    fun skipNext() = press("next click", viewModel::next)

    fun skipToPreviousTrack() = press("previous long click", viewModel::previousTrack)

    fun skipToNextTrack() = press("next long click", viewModel::nextTrack)

    private fun press(
        name: String,
        action: () -> Unit,
    ) {
        Logger.d("Haptics", "Trigger PlayerScreen $name")
        haptics.perform(HapticEvent.PRESS)
        action()
    }
}

@Composable
internal fun rememberPlayerTransport(
    viewModel: PlayerViewModel,
    haptics: MetrolistHaptics,
): PlayerTransport = remember(viewModel, haptics) { PlayerTransport(viewModel, haptics) }
