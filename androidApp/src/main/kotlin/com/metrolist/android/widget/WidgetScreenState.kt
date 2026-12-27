package com.metrolist.android.widget

import android.app.KeyguardManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

internal fun widgetScreenInteractive(context: Context): Flow<Boolean> =
    callbackFlow {
        val receiver =
            object : BroadcastReceiver() {
                override fun onReceive(
                    context: Context,
                    intent: Intent,
                ) {
                    trySend(Unit)
                }
            }
        val filter =
            IntentFilter().apply {
                addAction(Intent.ACTION_SCREEN_ON)
                addAction(Intent.ACTION_SCREEN_OFF)
                addAction(Intent.ACTION_USER_PRESENT)
            }
        // The collector's service can be destroyed, dropping its receivers, before awaitClose runs on the IO thread.
        val appContext = context.applicationContext
        ContextCompat.registerReceiver(appContext, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
        trySend(Unit)
        awaitClose { appContext.unregisterReceiver(receiver) }
    }.map { isWidgetScreenInteractive(context) }
        .distinctUntilChanged()
        .flowOn(Dispatchers.IO)

internal fun isWidgetScreenInteractive(context: Context): Boolean {
    val power = requireNotNull(context.getSystemService(PowerManager::class.java))
    val keyguard = requireNotNull(context.getSystemService(KeyguardManager::class.java))
    return power.isInteractive && !keyguard.isKeyguardLocked
}
