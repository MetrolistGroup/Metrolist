package com.metrolist.shared.ui.utils

import androidx.compose.runtime.Composable

@Composable
actual fun rememberContentBlurAvailability(): ContentBlurAvailability =
    // A software-rendered window would blur on the CPU for every repaint of the content.
    if (softwareRendering) ContentBlurAvailability.UNSUPPORTED else ContentBlurAvailability.AVAILABLE
