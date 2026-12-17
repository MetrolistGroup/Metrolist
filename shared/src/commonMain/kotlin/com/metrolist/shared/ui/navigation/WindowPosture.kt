package com.metrolist.shared.ui.navigation

import androidx.compose.material3.adaptive.Posture
import androidx.compose.material3.adaptive.currentWindowAdaptiveInfoV2
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf

/**
 * A fold posture that the platform reports outside Jetpack WindowManager, such as the iPhone Duo fold. Hinge bounds are in
 * window pixels, like WindowManager's.
 */
val LocalPlatformWindowPosture = compositionLocalOf<Posture?> { null }

/** The window's fold posture, from the platform when it reports one and from the adaptive library otherwise. */
@Composable
fun currentWindowPosture(): Posture = LocalPlatformWindowPosture.current ?: currentWindowAdaptiveInfoV2().windowPosture
