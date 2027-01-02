package com.metrolist.shared.deviceconnect

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.connect
import com.metrolist.shared.generated.resources.device_connect_direct_address
import com.metrolist.shared.generated.resources.device_connect_direct_failed
import com.metrolist.shared.generated.resources.device_connect_direct_hint
import com.metrolist.shared.generated.resources.device_connect_direct_title
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DeviceConnectDirectConnection(
    state: DeviceConnectManager.State,
    showError: Boolean,
    onConnect: (String) -> Unit,
) {
    if (!state.serverRunning) return
    var expanded by remember { mutableStateOf(false) }
    val address = remember { TextFieldState() }
    val endpoint = parseDeviceConnectEndpoint(address.text.toString())
    val connecting =
        state.peers.any {
            it.state == DeviceConnectManager.PeerState.CONNECTING || it.state == DeviceConnectManager.PeerState.HANDSHAKING
        }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton(onClick = { expanded = !expanded }, shapes = ButtonDefaults.shapes()) {
            Text(stringResource(Res.string.device_connect_direct_title))
        }
        if (expanded) {
            Text(
                stringResource(Res.string.device_connect_direct_hint, state.serverPort),
                style = MaterialTheme.typography.bodySmall,
            )
            OutlinedTextField(
                state = address,
                label = { Text(stringResource(Res.string.device_connect_direct_address)) },
                lineLimits = TextFieldLineLimits.SingleLine,
                isError = address.text.isNotBlank() && endpoint == null,
                modifier = Modifier.fillMaxWidth(),
            )
            TextButton(
                onClick = { onConnect(address.text.toString()) },
                enabled = endpoint != null && !connecting && state.pairingRequests.isEmpty(),
                shapes = ButtonDefaults.shapes(),
            ) {
                Text(stringResource(Res.string.connect))
            }
        }
        if (showError && state.directConnectionFailed) {
            Text(stringResource(Res.string.device_connect_direct_failed), color = MaterialTheme.colorScheme.error)
        }
    }
}
