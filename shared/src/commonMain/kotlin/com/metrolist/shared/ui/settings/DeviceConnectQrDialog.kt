/*
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

@file:Suppress("ktlint:standard:no-wildcard-imports")

package com.metrolist.shared.ui.settings

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.unit.dp
import com.metrolist.shared.deviceconnect.AccountIdentity
import com.metrolist.shared.generated.resources.*
import com.metrolist.shared.ui.components.AlertDialog
import com.metrolist.shared.ui.tv.RequestTvFocus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.suspendCancellableCoroutine
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource
import kotlin.coroutines.resume

sealed interface DeviceConnectQr {
    class Receiver(
        val signingIn: Boolean,
        val onSignIn: () -> Unit,
        val code: @Composable (String) -> Unit,
    ) : DeviceConnectQr

    class Scanner(
        val camera: @Composable (onResult: (String?) -> Unit) -> Unit,
    ) : DeviceConnectQr
}

@Composable
internal fun DeviceConnectQrDialog(
    host: DeviceConnectSettingsHost,
    requestNetworkAccess: (((Boolean) -> Unit) -> Unit)?,
    onSignIn: () -> Unit,
    onScanAccepted: () -> Unit,
    onDismiss: () -> Unit,
) {
    val manager = host.manager
    val receiver = host.qr as? DeviceConnectQr.Receiver
    val signedOut = AccountIdentity.snapshot().anonymous
    var started by remember { mutableStateOf(false) }
    var ready by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<StringResource?>(null) }
    val chooseMode = receiver != null && signedOut && !started
    val focus = remember(chooseMode, started) { FocusRequester() }
    RequestTvFocus(focus)

    if (started) {
        DisposableEffect(manager) {
            onDispose { if (receiver != null) manager.cancelPairingInvite() }
        }
        LaunchedEffect(manager) {
            try {
                val granted =
                    requestNetworkAccess == null ||
                        suspendCancellableCoroutine<Boolean> { continuation ->
                            requestNetworkAccess { continuation.resume(it) }
                        }
                if (!granted) {
                    error = Res.string.device_connect_permission_needed
                    return@LaunchedEffect
                }
                host.enableForPairing()
                if (!manager.state.value.serverRunning) {
                    error = Res.string.device_connect_server_failed
                    return@LaunchedEffect
                }
                val identity = AccountIdentity.snapshot()
                if (!identity.resolved || (receiver == null && identity.anonymous)) {
                    error = Res.string.device_connect_account_unresolved
                } else if (receiver != null && manager.createPairingInvite() == null) {
                    error = Res.string.device_connect_qr_failed
                } else {
                    ready = true
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                error = Res.string.device_connect_qr_failed
            }
        }
    }

    val close = {
        ready = false
        onDismiss()
    }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(stringResource(if (receiver == null) Res.string.device_connect_qr_scan else Res.string.device_connect_qr_pair)) },
        text = {
            Column(
                Modifier.fillMaxWidth(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val failure = error
                when {
                    failure != null -> {
                        Text(stringResource(failure))
                    }

                    chooseMode -> {
                        Column(Modifier.verticalScroll(rememberScrollState())) {
                            Text(stringResource(Res.string.device_connect_qr_access))
                            PairingChoice(
                                Res.string.device_connect_qr_sign_in,
                                Res.string.device_connect_qr_sign_in_info,
                                Modifier.focusRequester(focus),
                                onSignIn,
                            )
                            PairingChoice(Res.string.device_connect_qr_playback, Res.string.device_connect_qr_playback_info) {
                                started = true
                            }
                        }
                    }

                    !started -> {
                        Text(
                            stringResource(
                                if (receiver == null) Res.string.device_connect_qr_scan_info else Res.string.device_connect_qr_same_account,
                            ),
                        )
                    }

                    !ready -> {
                        Text(stringResource(Res.string.loading))
                    }

                    receiver != null -> {
                        val invite by manager.pairingInvite.collectAsState()
                        val payload = invite
                        if (payload == null) {
                            LaunchedEffect(Unit) { onDismiss() }
                        } else {
                            Text(stringResource(Res.string.device_connect_qr_instructions))
                            receiver.code(payload)
                        }
                    }

                    else -> {
                        (host.qr as DeviceConnectQr.Scanner).camera scan@{ payload ->
                            if (!ready) return@scan
                            ready = false
                            when {
                                payload == null -> error = Res.string.device_connect_qr_camera_failed
                                manager.pairWithInvite(payload) -> onScanAccepted()
                                else -> error = Res.string.device_connect_qr_failed
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (!chooseMode && !started) {
                TextButton(onClick = { started = true }, modifier = Modifier.focusRequester(focus)) {
                    Text(stringResource(if (receiver != null) Res.string.device_connect_qr_show else Res.string.device_connect_qr_scan))
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = close,
                modifier = if (started) Modifier.focusRequester(focus) else Modifier,
            ) { Text(stringResource(if (started) Res.string.close else Res.string.cancel)) }
        },
    )
}

@Composable
private fun PairingChoice(
    title: StringResource,
    description: StringResource,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Column(modifier.fillMaxWidth().clickable(onClick = onClick).padding(12.dp)) {
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
        Text(stringResource(description), style = MaterialTheme.typography.bodyMedium)
    }
}
