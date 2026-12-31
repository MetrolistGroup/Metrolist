package com.metrolist.android.utils

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ProcessLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

fun artworkUiVisible(context: Context): Flow<Boolean> {
    val application = context.applicationContext
    val interactive =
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
                }
            ContextCompat.registerReceiver(application, receiver, filter, ContextCompat.RECEIVER_NOT_EXPORTED)
            trySend(Unit)
            awaitClose { application.unregisterReceiver(receiver) }
        }.map { requireNotNull(application.getSystemService(PowerManager::class.java)).isInteractive }
            .flowOn(Dispatchers.IO)
    return combine(ProcessLifecycleOwner.get().lifecycle.currentStateFlow, interactive) { state, screenOn ->
        state.isAtLeast(Lifecycle.State.STARTED) && screenOn
    }.distinctUntilChanged()
}
