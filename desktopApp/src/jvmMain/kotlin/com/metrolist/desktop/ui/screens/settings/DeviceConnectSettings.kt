/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.desktop.ui.screens.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.rememberCoroutineScope
import com.metrolist.desktop.deviceconnect.DesktopDeviceConnect
import com.metrolist.desktop.state.app.UiState
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.settings.DeviceConnectQr
import com.metrolist.shared.ui.settings.DeviceConnectQrCode
import com.metrolist.shared.ui.settings.DeviceConnectSettingsHost
import kotlinx.coroutines.launch

@Composable
internal fun rememberDeviceConnectSettingsHost(): DeviceConnectSettingsHost {
    val manager = DesktopDeviceConnect.manager
    val scope = rememberCoroutineScope()
    LaunchedEffect(Settings.shared.deviceConnectEnabled) {
        if (Settings.shared.deviceConnectEnabled) manager.refreshPairingState()
    }
    return DeviceConnectSettingsHost(
        manager = manager,
        qr =
            DeviceConnectQr.Receiver(
                signingIn = UiState.showSignIn || UiState.showTokenLogin,
                onSignIn = { UiState.showSignIn = true },
                code = { DeviceConnectQrCode(it) },
            ),
        onEnabledChange = { enabled ->
            if (enabled) scope.launch { manager.enable(Unit) } else manager.disable()
        },
        onUpdateName = manager::updateDeviceName,
        onUpdateServerPort = manager::updateServerPort,
        onRescan = manager::rescan,
        onConnectDirect = manager::connectDirect,
        onPair = manager::pair,
        onCancelPairing = manager::rejectPairing,
        onForget = { id -> scope.launch { manager.forget(id) } },
    )
}
