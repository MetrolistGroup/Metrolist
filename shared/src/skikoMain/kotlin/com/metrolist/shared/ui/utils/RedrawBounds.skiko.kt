package com.metrolist.shared.ui.utils

import androidx.compose.ui.Modifier

/** Skia repaints the whole scene for every frame, so there is no damage to limit. */
internal actual fun Modifier.boundLayerRedraws(): Modifier = this
