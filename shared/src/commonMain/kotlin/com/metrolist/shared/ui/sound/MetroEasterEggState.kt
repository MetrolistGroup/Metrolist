/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.ui.sound

import kotlin.concurrent.Volatile

object MetroEasterEggState {
    class Skip(
        val backwardDestination: String?,
    )

    @Volatile
    var latestSkip = Skip(null)
        private set

    fun markSkip(backwardDestination: Long?) {
        latestSkip = Skip(backwardDestination?.toString())
    }
}
