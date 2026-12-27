package com.metrolist.shared.settings

enum class ExpressiveMiniPlayerButton {
    PREVIOUS,
    PLAY_PAUSE,
    NEXT,
    PLAYLIST,
    SUBSCRIBE,
    LIKE,
}

val Settings.expressiveMiniPlayerButtons: List<ExpressiveMiniPlayerButton>
    get() =
        buildList {
            // Swapping moves the two buttons; with only one shown there is nothing to exchange.
            val swapSkipButtons =
                swapPreviousNextButtons && showExpressiveMiniPlayerPreviousButton && showExpressiveMiniPlayerNextButton
            if (showExpressiveMiniPlayerPreviousButton) {
                add(if (swapSkipButtons) ExpressiveMiniPlayerButton.NEXT else ExpressiveMiniPlayerButton.PREVIOUS)
            }
            if (showExpressiveMiniPlayerPlayPauseButton) add(ExpressiveMiniPlayerButton.PLAY_PAUSE)
            if (showExpressiveMiniPlayerNextButton) {
                add(if (swapSkipButtons) ExpressiveMiniPlayerButton.PREVIOUS else ExpressiveMiniPlayerButton.NEXT)
            }
            if (showExpressiveMiniPlayerPlaylistButton) add(ExpressiveMiniPlayerButton.PLAYLIST)
            if (showExpressiveMiniPlayerSubscribeButton) add(ExpressiveMiniPlayerButton.SUBSCRIBE)
            if (showExpressiveMiniPlayerLikeButton) add(ExpressiveMiniPlayerButton.LIKE)
        }
