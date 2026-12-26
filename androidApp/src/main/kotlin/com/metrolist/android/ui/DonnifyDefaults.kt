package com.metrolist.android.ui

import com.metrolist.shared.settings.MiniPlayerType
import com.metrolist.shared.settings.PlayerThumbnailStyle
import com.metrolist.shared.settings.Settings

/** Switches an existing install to the Donnify look once; later changes in Settings are kept. */
fun applyDonnifyDefaultsOnce() {
    val settings = Settings.shared
    if (settings.donnifyDefaultsApplied) return
    settings.miniPlayerType = MiniPlayerType.MODERN
    settings.playerThumbnailStyle = PlayerThumbnailStyle.FULLSCREEN
    settings.floatingNavBar = true
    settings.liquidGlass = true
    settings.widgetGlass = true
    settings.donnifyDefaultsApplied = true
}
