package com.metrolist.shared.settings

import com.metrolist.shared.constants.ExpressiveMiniPlayerButtonsKey
import com.metrolist.shared.constants.ModernMiniPlayerButtonsKey
import com.metrolist.shared.constants.ShowExpressiveMiniPlayerLikeButtonKey
import com.metrolist.shared.constants.ShowExpressiveMiniPlayerNextButtonKey
import com.metrolist.shared.constants.ShowExpressiveMiniPlayerPlayPauseButtonKey
import com.metrolist.shared.constants.ShowExpressiveMiniPlayerPlaylistButtonKey
import com.metrolist.shared.constants.ShowExpressiveMiniPlayerPreviousButtonKey
import com.metrolist.shared.constants.ShowExpressiveMiniPlayerSubscribeButtonKey
import com.metrolist.shared.constants.ShowMiniPlayerLikeButtonKey
import com.metrolist.shared.constants.ShowMiniPlayerPlaylistButtonKey
import com.metrolist.shared.constants.ShowMiniPlayerSubscribeButtonKey
import com.metrolist.shared.constants.WideMiniPlayerButtonsKey

enum class MiniPlayerButton {
    PREVIOUS,
    PLAY_PAUSE,
    NEXT,
    PLAYLIST,
    SUBSCRIBE,
    LIKE,
    ;

    /** Rows that hold one of these stay left to right in RTL languages. */
    val isTransport: Boolean
        get() = this == PREVIOUS || this == PLAY_PAUSE || this == NEXT
}

/** A mini player renderer with its own button row. [maxButtons] is what fits beside the title on a 360 dp wide phone. */
enum class MiniPlayerLayout(
    val defaultButtons: List<MiniPlayerButton>,
    val maxButtons: Int,
    val choices: List<MiniPlayerButton> = MiniPlayerButton.entries,
) {
    EXPRESSIVE(listOf(MiniPlayerButton.PREVIOUS, MiniPlayerButton.PLAY_PAUSE, MiniPlayerButton.NEXT), maxButtons = 4),
    MODERN(listOf(MiniPlayerButton.PLAYLIST, MiniPlayerButton.LIKE), maxButtons = 3),
    VINTAGE(listOf(MiniPlayerButton.PLAY_PAUSE, MiniPlayerButton.NEXT), maxButtons = 4),

    /** The tablet bar that replaces [VINTAGE] with a mouse or in desk mode. Its transport controls are fixed. */
    WIDE(
        listOf(MiniPlayerButton.PLAYLIST, MiniPlayerButton.LIKE),
        maxButtons = 3,
        choices = MiniPlayerButton.entries.filterNot { it.isTransport },
    ),
}

val MiniPlayerType.layout: MiniPlayerLayout
    get() =
        when (this) {
            MiniPlayerType.EXPRESSIVE -> MiniPlayerLayout.EXPRESSIVE
            MiniPlayerType.MODERN -> MiniPlayerLayout.MODERN
            MiniPlayerType.VINTAGE -> MiniPlayerLayout.VINTAGE
        }

enum class MiniPlayerBackground {
    DEFAULT,
    BLURRED_ARTWORK,
    GRADIENT,
    SOLID_BLACK,
}

// An unset value is blank and means the choices made with the older switches, so "no buttons" needs a value of its own.
private const val NO_BUTTONS = "NONE"

/** The buttons of [layout] in display order. */
fun Settings.miniPlayerButtons(layout: MiniPlayerLayout): List<MiniPlayerButton> {
    val stored =
        when (layout) {
            MiniPlayerLayout.EXPRESSIVE -> expressiveMiniPlayerButtons
            MiniPlayerLayout.MODERN -> modernMiniPlayerButtons
            MiniPlayerLayout.VINTAGE -> vintageMiniPlayerButtons
            MiniPlayerLayout.WIDE -> wideMiniPlayerButtons
        }
    return when {
        stored == NO_BUTTONS -> emptyList()
        stored.isBlank() -> buttonsFromSwitches(layout)
        else -> stored.split(',').mapNotNull { name -> layout.choices.firstOrNull { it.name == name } }.distinct()
    }
}

fun Settings.setMiniPlayerButtons(
    layout: MiniPlayerLayout,
    buttons: List<MiniPlayerButton>,
) {
    val value = buttons.joinToString(",") { it.name }.ifEmpty { NO_BUTTONS }
    when (layout) {
        MiniPlayerLayout.EXPRESSIVE -> expressiveMiniPlayerButtons = value
        MiniPlayerLayout.MODERN -> modernMiniPlayerButtons = value
        MiniPlayerLayout.VINTAGE -> vintageMiniPlayerButtons = value
        MiniPlayerLayout.WIDE -> wideMiniPlayerButtons = value
    }
}

private fun Settings.buttonsFromSwitches(layout: MiniPlayerLayout): List<MiniPlayerButton> =
    when (layout) {
        MiniPlayerLayout.EXPRESSIVE -> {
            buildList {
                if (showExpressiveMiniPlayerPreviousButton) add(MiniPlayerButton.PREVIOUS)
                if (showExpressiveMiniPlayerPlayPauseButton) add(MiniPlayerButton.PLAY_PAUSE)
                if (showExpressiveMiniPlayerNextButton) add(MiniPlayerButton.NEXT)
                if (showExpressiveMiniPlayerPlaylistButton) add(MiniPlayerButton.PLAYLIST)
                if (showExpressiveMiniPlayerSubscribeButton) add(MiniPlayerButton.SUBSCRIBE)
                if (showExpressiveMiniPlayerLikeButton) add(MiniPlayerButton.LIKE)
            }
        }

        MiniPlayerLayout.MODERN, MiniPlayerLayout.WIDE -> {
            buildList {
                if (showMiniPlayerPlaylistButton) add(MiniPlayerButton.PLAYLIST)
                if (showMiniPlayerSubscribeButton) add(MiniPlayerButton.SUBSCRIBE)
                if (showMiniPlayerLikeButton) add(MiniPlayerButton.LIKE)
            }
        }

        MiniPlayerLayout.VINTAGE -> {
            layout.defaultButtons
        }
    }

private val expressiveSwitchKeys =
    setOf(
        ShowExpressiveMiniPlayerPreviousButtonKey,
        ShowExpressiveMiniPlayerPlayPauseButtonKey,
        ShowExpressiveMiniPlayerNextButtonKey,
        ShowExpressiveMiniPlayerPlaylistButtonKey,
        ShowExpressiveMiniPlayerSubscribeButtonKey,
        ShowExpressiveMiniPlayerLikeButtonKey,
    )
private val sharedSwitchKeys = setOf(ShowMiniPlayerPlaylistButtonKey, ShowMiniPlayerSubscribeButtonKey, ShowMiniPlayerLikeButtonKey)

/** Button lists that would hide the older switches of a backup made before the lists existed. */
internal fun miniPlayerButtonKeysReplacedBy(backupKeys: Set<String>): Set<String> =
    buildSet {
        if (backupKeys.any { it in expressiveSwitchKeys }) add(ExpressiveMiniPlayerButtonsKey)
        if (backupKeys.any { it in sharedSwitchKeys }) {
            add(ModernMiniPlayerButtonsKey)
            add(WideMiniPlayerButtonsKey)
        }
    } - backupKeys

/** The Expressive style keeps its own background, because it ignored the shared one before it had a choice. */
fun Settings.miniPlayerBackground(type: MiniPlayerType): MiniPlayerBackground {
    val stored = if (type == MiniPlayerType.EXPRESSIVE) expressiveMiniPlayerBackgroundStyle else miniPlayerBackgroundStyle
    return MiniPlayerBackground.entries.firstOrNull { it.name == stored } ?: MiniPlayerBackground.DEFAULT
}

fun Settings.setMiniPlayerBackground(
    type: MiniPlayerType,
    background: MiniPlayerBackground,
) {
    if (type == MiniPlayerType.EXPRESSIVE) {
        expressiveMiniPlayerBackgroundStyle = background.name
    } else {
        miniPlayerBackgroundStyle = background.name
    }
}
