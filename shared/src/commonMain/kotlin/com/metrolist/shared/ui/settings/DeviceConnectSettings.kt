/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:Suppress("ktlint:standard:no-wildcard-imports")

package com.metrolist.shared.ui.settings

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.NonRestartableComposable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metrolist.shared.deviceconnect.AccountIdentity
import com.metrolist.shared.deviceconnect.DeviceConnectDirectConnection
import com.metrolist.shared.deviceconnect.DeviceConnectManager
import com.metrolist.shared.deviceconnect.DeviceConnectPlaybackStatus
import com.metrolist.shared.deviceconnect.deviceConnectDeviceMetadata
import com.metrolist.shared.deviceconnect.deviceConnectPeerStatus
import com.metrolist.shared.generated.resources.*
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.icons.MetrolistIcons
import org.jetbrains.compose.resources.stringResource

data class DeviceConnectSettingsHost(
    val manager: DeviceConnectManager,
    val qr: DeviceConnectQr,
    val enableForPairing: suspend () -> Unit = { manager.enable(Unit) },
    val permissionRequired: Boolean = false,
    val onEnabledChange: (Boolean) -> Unit,
    val onRequestPermission: () -> Unit = {},
    val onUpdateName: (String) -> Unit,
    val onUpdateServerPort: (Int) -> Unit,
    val onRescan: () -> Unit,
    val onConnectDirect: (String) -> Unit,
    val onPair: (String) -> Unit,
    val onCancelPairing: (String) -> Unit,
    val onForget: (String) -> Unit,
)

private fun parseServerPort(input: String): Int? {
    val text = input.trim()
    if (text.isEmpty() || text == "0") return 0
    if (text.any { it !in '0'..'9' }) return null
    return text.toIntOrNull()?.takeIf { it in DeviceConnectManager.FIXED_SERVER_PORTS }
}

@Composable
@NonRestartableComposable
internal fun SettingsUiRegistryBuilder.deviceConnectPage(
    host: DeviceConnectSettingsHost,
    requestNetworkAccess: (((Boolean) -> Unit) -> Unit)?,
) {
    // State changes must rebuild the registry that owns these rows.
    val state by host.manager.state.collectAsState()
    val playbackState by host.manager.remote.state
        .collectAsState()
    val receiver = host.qr as? DeviceConnectQr.Receiver
    val identity = AccountIdentity.snapshot()
    val canScan = identity.resolved && !identity.anonymous
    var showPairing by remember { mutableStateOf(false) }
    var scanned by remember { mutableStateOf(false) }
    var awaitingSignIn by rememberSaveable { mutableStateOf(false) }
    if (awaitingSignIn && receiver != null && !receiver.signingIn) {
        LaunchedEffect(Unit) {
            awaitingSignIn = false
            showPairing = !identity.anonymous
        }
    }
    if (showPairing) {
        DeviceConnectQrDialog(
            host = host,
            requestNetworkAccess = requestNetworkAccess,
            onSignIn = {
                showPairing = false
                awaitingSignIn = true
                receiver?.onSignIn?.invoke()
            },
            onScanAccepted = {
                scanned = true
                showPairing = false
            },
            onDismiss = { showPairing = false },
        )
    }
    val enabled = Settings.shared.deviceConnectEnabled
    val pairedIds = state.pairedDevices.mapTo(mutableSetOf()) { it.deviceId }
    val visiblePeerIds = state.peers.mapTo(mutableSetOf()) { it.id }
    val offlinePairedDevices = state.pairedDevices.filterNot { it.deviceId in visiblePeerIds }

    page(
        id = SettingsPageId.DEVICE_CONNECT,
        title = stringResource(Res.string.device_connect_title),
        subtitle = settingsPageSubtitle(stringResource(Res.string.settings_device_connect_overview), integrationStatus(enabled)),
        icon = MetrolistIcons.Outlined.AccountTree,
        tone = SettingsTone.BLUE,
    ) {
        group("deviceConnectMaster", "") {
            mainSwitch(
                id = "deviceConnectEnabled",
                title = stringResource(Res.string.device_connect_enable),
                checked = enabled,
                description = stringResource(Res.string.device_connect_summary),
                onCheckedChange = host.onEnabledChange,
            )
            action(
                id = "deviceConnectQr",
                title = stringResource(if (receiver != null) Res.string.device_connect_qr_pair else Res.string.device_connect_qr_scan),
                description =
                    when {
                        scanned && state.directConnectionFailed -> stringResource(Res.string.device_connect_qr_failed)
                        receiver != null || canScan -> null
                        identity.anonymous -> stringResource(Res.string.device_connect_qr_sign_in_required)
                        else -> stringResource(Res.string.device_connect_account_unresolved)
                    },
                enabled = receiver != null || canScan,
            ) { showPairing = true }
        }
        group("deviceConnectSettings", stringResource(Res.string.settings), enabled = enabled) {
            text(
                id = "deviceConnectName",
                title = stringResource(Res.string.device_connect_name_label),
                description = Settings.shared.deviceConnectDeviceName.ifBlank { state.localDeviceName },
                value = Settings.shared.deviceConnectDeviceName,
                placeholder = stringResource(Res.string.device_connect_name_hint),
            ) { host.onUpdateName(it.trim()) }
            val fixedPort =
                Settings.shared.deviceConnectServerPort
                    .takeIf { it in DeviceConnectManager.FIXED_SERVER_PORTS }
                    ?.toString()
            val portHint = stringResource(Res.string.device_connect_server_port_hint)
            text(
                id = "deviceConnectServerPort",
                title = stringResource(Res.string.device_connect_server_port_label),
                description =
                    fixedPort ?: if (state.serverRunning) {
                        stringResource(Res.string.device_connect_server_port_auto_active, state.serverPort)
                    } else {
                        stringResource(Res.string.device_connect_server_port_auto)
                    },
                value = fixedPort.orEmpty(),
                placeholder = portHint,
                textError = { if (parseServerPort(it) == null) portHint else null },
            ) { parseServerPort(it)?.let(host.onUpdateServerPort) }
            if (state.serverRunning) {
                action(
                    id = "deviceConnectThisDevice",
                    title = stringResource(Res.string.device_connect_this_device_label),
                    description = deviceConnectDeviceMetadata(state.localDeviceType),
                    enabled = false,
                ) {}
            }
            if (host.permissionRequired) {
                action(
                    id = "deviceConnectPermission",
                    title = stringResource(Res.string.device_connect_grant_permission),
                    description = stringResource(Res.string.device_connect_permission_needed),
                    onClick = host.onRequestPermission,
                )
            }
            if (state.serverFailed) {
                action(
                    id = "deviceConnectRetry",
                    title = stringResource(Res.string.retry),
                    description = stringResource(Res.string.device_connect_server_failed),
                ) { host.onEnabledChange(true) }
            }
            if (state.forgetFailed) {
                action(
                    id = "deviceConnectForgetFailed",
                    title = stringResource(Res.string.device_connect_forget_failed),
                    enabled = false,
                ) {}
            }
            action(
                id = "deviceConnectRescan",
                title = stringResource(Res.string.device_connect_rescan),
                description = if (state.discoveryFailed) stringResource(Res.string.device_connect_discovery_failed) else null,
                enabled = state.serverRunning,
                onClick = host.onRescan,
            )
            if (playbackState.error != null || (playbackState.sessionId != null && !playbackState.playbackAvailable)) {
                custom("deviceConnectPlaybackStatus", stringResource(Res.string.device_connect_title)) {
                    Column(Modifier.padding(16.dp)) { DeviceConnectPlaybackStatus(playbackState) }
                }
            }
            if (state.peers.isEmpty() && offlinePairedDevices.isEmpty() && !state.serverFailed && !state.discoveryFailed) {
                action(
                    id = "deviceConnectNoDevices",
                    title = stringResource(Res.string.device_connect_no_devices),
                    enabled = false,
                ) {}
            }
            state.peers.forEach { peer ->
                val paired = peer.id in pairedIds
                val pairingRequest = state.pairingRequests.firstOrNull { it.deviceId == peer.id }
                val status =
                    deviceConnectPeerStatus(
                        peer,
                        paired,
                        pairingRequest,
                        showConnected = true,
                        showAvailable =
                            peer.state != DeviceConnectManager.PeerState.DISCONNECTED,
                    )
                action(
                    id = "deviceConnectPeer:${peer.id}",
                    title = peer.name.ifBlank { peer.id },
                    description =
                        stringResource(
                            Res.string.device_connect_peer_details,
                            deviceConnectDeviceMetadata(peer.deviceType, peer.model),
                            status,
                        ),
                    valueLabel = stringResource(if (paired) Res.string.device_connect_forget else Res.string.device_connect_pair),
                    enabled =
                        paired || (
                            pairingRequest == null && peer.state != DeviceConnectManager.PeerState.CONNECTING &&
                                peer.state != DeviceConnectManager.PeerState.HANDSHAKING &&
                                peer.state != DeviceConnectManager.PeerState.CONNECTED &&
                                peer.state != DeviceConnectManager.PeerState.DISCONNECTED &&
                                peer.state != DeviceConnectManager.PeerState.ACCOUNT_MISMATCH
                        ),
                    confirmationMessage = if (paired) stringResource(Res.string.device_connect_forget_message) else null,
                ) {
                    if (paired) host.onForget(peer.id) else host.onPair(peer.id)
                }
                if (pairingRequest != null) {
                    action(
                        id = "deviceConnectCancel:${peer.id}",
                        title = stringResource(Res.string.cancel),
                        description = peer.name.ifBlank { peer.id },
                    ) { host.onCancelPairing(pairingRequest.requestId) }
                }
            }
            offlinePairedDevices.forEach { device ->
                action(
                    id = "deviceConnectOffline:${device.deviceId}",
                    title = device.deviceName.ifBlank { device.deviceId },
                    description =
                        stringResource(
                            Res.string.device_connect_peer_details,
                            deviceConnectDeviceMetadata(device.deviceType, device.model),
                            stringResource(Res.string.device_connect_offline),
                        ),
                    valueLabel = stringResource(Res.string.device_connect_forget),
                    confirmationMessage = stringResource(Res.string.device_connect_forget_message),
                ) { host.onForget(device.deviceId) }
            }
        }
        group("deviceConnectAdvanced", stringResource(Res.string.advanced), enabled = enabled) {
            custom("deviceConnectDirect", stringResource(Res.string.device_connect_direct_title), enabled = state.serverRunning) {
                if (enabled) {
                    Column(Modifier.padding(16.dp)) {
                        if (state.serverRunning) {
                            DeviceConnectDirectConnection(state, showError = !scanned) {
                                scanned = false
                                host.onConnectDirect(it)
                            }
                        } else {
                            Text(stringResource(Res.string.device_connect_direct_title))
                        }
                    }
                }
            }
            action(
                id = "deviceConnectInfo",
                title = stringResource(Res.string.device_connect_beta),
                description = if (state.anonymous) stringResource(Res.string.device_connect_signed_out_pairing) else null,
                enabled = false,
            ) {}
        }
    }
}
