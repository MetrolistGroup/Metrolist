package com.metrolist.shared.ui.utils

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Build
import android.os.PowerManager
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import androidx.core.content.getSystemService

@Composable
actual fun rememberContentBlurAvailability(): ContentBlurAvailability {
    // API 31 has RenderEffect, but does not redraw a layer drawn in two places when only its children change.
    // The blur would freeze while the content behind it scrolls.
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S_V2) return ContentBlurAvailability.UNSUPPORTED
    val context = LocalContext.current
    val powerManager = remember(context) { context.getSystemService<PowerManager>() }
    var powerSaving by remember(powerManager) { mutableStateOf(powerManager?.isPowerSaveMode == true) }
    DisposableEffect(context, powerManager) {
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(
                    context: Context,
                    intent: Intent,
                ) {
                    powerSaving = powerManager?.isPowerSaveMode == true
                }
            }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(PowerManager.ACTION_POWER_SAVE_MODE_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose { context.unregisterReceiver(receiver) }
    }
    return if (powerSaving) ContentBlurAvailability.PAUSED else ContentBlurAvailability.AVAILABLE
}
