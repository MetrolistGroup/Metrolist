package com.metrolist.shared.ui.components

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import com.metrolist.shared.cast.CastDevice
import com.metrolist.shared.cast.CastError
import com.metrolist.shared.cast.CastProtocol
import com.metrolist.shared.cast.CastState
import com.metrolist.shared.deviceconnect.DcSyncState
import com.metrolist.shared.deviceconnect.DeviceConnectManager
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.add
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.cast_add_device_url
import com.metrolist.shared.generated.resources.cast_background_expired
import com.metrolist.shared.generated.resources.cast_connection_failed
import com.metrolist.shared.generated.resources.cast_device_description_url
import com.metrolist.shared.generated.resources.cast_device_description_url_hint
import com.metrolist.shared.generated.resources.cast_discovery_failed
import com.metrolist.shared.generated.resources.cast_listen_together_active
import com.metrolist.shared.generated.resources.cast_no_media
import com.metrolist.shared.generated.resources.cast_playback_failed
import com.metrolist.shared.generated.resources.cast_receiver_taken_over
import com.metrolist.shared.generated.resources.cast_sonos_upnp_disabled
import com.metrolist.shared.generated.resources.cast_stream_port_unavailable
import com.metrolist.shared.generated.resources.cast_stream_unreachable
import com.metrolist.shared.generated.resources.cast_unsupported_stream
import com.metrolist.shared.generated.resources.dlna
import com.metrolist.shared.generated.resources.fcast
import com.metrolist.shared.generated.resources.google_cast
import com.metrolist.shared.generated.resources.sendspin
import com.metrolist.shared.generated.resources.sendspin_server
import com.metrolist.shared.generated.resources.sonos
import com.metrolist.shared.generated.resources.volume
import com.metrolist.shared.settings.Settings
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CastDeviceDialog(
    devices: List<CastDevice>,
    state: CastState,
    onDismiss: () -> Unit,
    onStartDiscovery: () -> Unit,
    onStopDiscovery: () -> Unit,
    onDeviceClick: (CastDevice) -> Unit,
    onDisconnect: () -> Unit,
    deviceState: DeviceConnectManager.State? = null,
    syncState: DcSyncState = DcSyncState(),
    onEnableDeviceConnect: (() -> Unit)? = null,
    onTransferTo: (String) -> Unit = {},
    onVolumeChange: ((Float) -> Unit)? = null,
    onOpenIntegrations: (() -> Unit)? = null,
    onAddManualDevice: ((String) -> Unit)? = null,
    castNotice: String? = null,
) {
    if (!Settings.shared.castEnabled && deviceState == null) return
    var showManualEntry by remember { mutableStateOf(false) }
    val visible by LocalVisualWorkActive.current.collectAsState()
    DisposableEffect(visible, Settings.shared.castEnabled) {
        if (visible && Settings.shared.castEnabled) onStartDiscovery()
        onDispose(onStopDiscovery)
    }
    BasicAlertDialog(
        onDismissRequest = onDismiss,
        modifier = Modifier.widthIn(max = 480.dp),
    ) {
        Surface(
            shape = AlertDialogDefaults.shape,
            color = AlertDialogDefaults.containerColor,
            tonalElevation = AlertDialogDefaults.TonalElevation,
        ) {
            Column(Modifier.heightIn(max = 640.dp)) {
                if (Settings.shared.castEnabled && castNotice != null) {
                    Text(
                        castNotice,
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 24.dp, vertical = 12.dp),
                    )
                }
                ConnectedDevicesContent(
                    devices = devices,
                    castState = state,
                    onDeviceClick = onDeviceClick,
                    onDisconnectCast = onDisconnect,
                    onClose = onDismiss,
                    deviceState = deviceState,
                    syncState = syncState,
                    onEnableDeviceConnect = onEnableDeviceConnect,
                    onTransferTo = onTransferTo,
                    onOpenIntegrations = onOpenIntegrations,
                    modifier = Modifier.weight(1f, fill = false),
                )
                if (Settings.shared.castEnabled && onAddManualDevice != null) {
                    TextButton(onClick = { showManualEntry = true }, modifier = Modifier.padding(horizontal = 16.dp)) {
                        Text(stringResource(Res.string.cast_add_device_url))
                    }
                }
                if (state.isConnected && onVolumeChange != null) {
                    var volume by remember(state.device?.id) { mutableFloatStateOf(state.volume.coerceIn(0f, 1f)) }
                    var adjusting by remember(state.device?.id) { mutableStateOf(false) }
                    LaunchedEffect(state.volume) { if (!adjusting) volume = state.volume.coerceIn(0f, 1f) }
                    Column(Modifier.padding(horizontal = 24.dp)) {
                        Text(stringResource(Res.string.volume))
                        Slider(
                            value = volume,
                            onValueChange = {
                                adjusting = true
                                volume = it
                            },
                            onValueChangeFinished = {
                                adjusting = false
                                onVolumeChange(volume)
                            },
                        )
                    }
                }
            }
        }
    }
    onAddManualDevice?.let { addDevice ->
        PopupVisibility(visible = showManualEntry) {
            val endpoint = remember { TextFieldState() }
            AlertDialog(
                onDismissRequest = { showManualEntry = false },
                title = { Text(stringResource(Res.string.cast_add_device_url)) },
                text = {
                    OutlinedTextField(
                        state = endpoint,
                        label = { Text(stringResource(Res.string.cast_device_description_url)) },
                        supportingText = { Text(stringResource(Res.string.cast_device_description_url_hint)) },
                        lineLimits = TextFieldLineLimits.SingleLine,
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false, keyboardType = KeyboardType.Uri),
                        modifier = Modifier.fillMaxWidth(),
                    )
                },
                confirmButton = {
                    TextButton(
                        enabled = endpoint.text.isNotBlank(),
                        onClick = {
                            addDevice(endpoint.text.toString().trim())
                            showManualEntry = false
                        },
                    ) { Text(stringResource(Res.string.add)) }
                },
                dismissButton = {
                    TextButton(onClick = { showManualEntry = false }) { Text(stringResource(Res.string.cancel)) }
                },
            )
        }
    }
}

@Composable
internal fun protocolName(protocol: CastProtocol): String =
    stringResource(
        when (protocol) {
            CastProtocol.FCAST -> Res.string.fcast
            CastProtocol.GOOGLE_CAST -> Res.string.google_cast
            CastProtocol.DLNA -> Res.string.dlna
            CastProtocol.SONOS -> Res.string.sonos
            CastProtocol.SENDSPIN -> Res.string.sendspin
            CastProtocol.SENDSPIN_SERVER -> Res.string.sendspin_server
        },
    )

internal val CastError.stringResource: StringResource
    get() =
        when (this) {
            CastError.DISCOVERY_FAILED -> Res.string.cast_discovery_failed
            CastError.NO_MEDIA -> Res.string.cast_no_media
            CastError.UNSUPPORTED_STREAM -> Res.string.cast_unsupported_stream
            CastError.CONNECTION_FAILED -> Res.string.cast_connection_failed
            CastError.PLAYBACK_FAILED -> Res.string.cast_playback_failed
            CastError.STREAM_PORT_UNAVAILABLE -> Res.string.cast_stream_port_unavailable
            CastError.STREAM_UNREACHABLE -> Res.string.cast_stream_unreachable
            CastError.BACKGROUND_EXPIRED -> Res.string.cast_background_expired
            CastError.LISTEN_TOGETHER_ACTIVE -> Res.string.cast_listen_together_active
            CastError.SONOS_UPNP_DISABLED -> Res.string.cast_sonos_upnp_disabled
            CastError.RECEIVER_TAKEN_OVER -> Res.string.cast_receiver_taken_over
        }
