package com.metrolist.desktop.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.dp
import com.github.sarxos.webcam.Webcam
import com.google.zxing.BinaryBitmap
import com.google.zxing.MultiFormatReader
import com.google.zxing.NotFoundException
import com.google.zxing.RGBLuminanceSource
import com.google.zxing.common.HybridBinarizer
import com.metrolist.desktop.state.app.AppState
import com.metrolist.desktop.state.app.DesktopNavigation
import com.metrolist.desktop.ui.screens.settings.ListenTogetherSettingsContent
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.listen_together_import_qr_image
import com.metrolist.shared.generated.resources.listen_together_invalid_qr_invitation
import com.metrolist.shared.generated.resources.listen_together_qr_camera_init_failed
import com.metrolist.shared.generated.resources.listen_together_qr_camera_read_failed
import com.metrolist.shared.generated.resources.listen_together_qr_camera_scanner_hint
import com.metrolist.shared.generated.resources.listen_together_qr_camera_unavailable
import com.metrolist.shared.generated.resources.listen_together_qr_open_camera
import com.metrolist.shared.generated.resources.scan
import com.metrolist.shared.listentogether.ListenTogetherInvitation
import com.metrolist.shared.listentogether.ListenTogetherManager
import com.metrolist.shared.listentogether.isListenTogetherServerBackedInvitation
import com.metrolist.shared.listentogether.parseListenTogetherInvitation
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.navigation.Screen
import com.metrolist.shared.utils.extractListenTogetherRoomCode
import io.github.vinceglb.filekit.FileKit
import io.github.vinceglb.filekit.PlatformFile
import io.github.vinceglb.filekit.dialogs.FileKitDialogSettings
import io.github.vinceglb.filekit.dialogs.FileKitType
import io.github.vinceglb.filekit.dialogs.openFilePicker
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource
import java.awt.image.BufferedImage
import javax.imageio.ImageIO
import com.metrolist.shared.ui.listentogether.ListenTogetherScreen as SharedListenTogetherScreen

@Composable
fun ListenTogetherScreen(manager: ListenTogetherManager) {
    var showSettings by remember { mutableStateOf(false) }
    var pendingInvitation by remember { mutableStateOf<ListenTogetherInvitation?>(DesktopNavigation.listenTogetherInvitation) }
    var scanId by remember { mutableStateOf(0) }
    LaunchedEffect(DesktopNavigation.listenTogetherInvitation) {
        pendingInvitation = DesktopNavigation.listenTogetherInvitation
    }
    var cameraScanVisible by remember { mutableStateOf(false) }
    var cameraFrame by remember { mutableStateOf<BufferedImage?>(null) }
    var cameraErrorMessage by remember { mutableStateOf<String?>(null) }
    DisposableEffect(Unit) {
        onDispose {
            DesktopNavigation.listenTogetherInvitation = null
        }
    }

    if (!Settings.shared.listenTogetherEnabled && !showSettings) {
        LaunchedEffect(Unit) { DesktopNavigation.navigate(Screen.Home) }
        return
    }

    if (showSettings) {
        ListenTogetherSettingsContent(
            manager = manager,
            onNavigateBack = { showSettings = false },
        )
    } else {
        val invalidInvitationMessage = stringResource(Res.string.listen_together_invalid_qr_invitation)
        val cameraUnavailableMessage = stringResource(Res.string.listen_together_qr_camera_unavailable)
        val cameraInitFailedMessage = stringResource(Res.string.listen_together_qr_camera_init_failed)
        val cameraReadFailedMessage = stringResource(Res.string.listen_together_qr_camera_read_failed)
        val openCameraLabel = stringResource(Res.string.listen_together_qr_open_camera)
        val importQrLabel = stringResource(Res.string.listen_together_import_qr_image)
        val scanLabel = stringResource(Res.string.scan)
        val cancelLabel = stringResource(Res.string.cancel)
        LaunchedEffect(cameraScanVisible) {
            if (!cameraScanVisible) {
                cameraFrame = null
                cameraErrorMessage = null
                return@LaunchedEffect
            }
            withContext(Dispatchers.IO) {
                val webcam =
                    try {
                        Webcam.getDefault()
                    } catch (_: Exception) {
                        null
                    }
                if (webcam == null) {
                    withContext(Dispatchers.Main) { cameraErrorMessage = cameraUnavailableMessage }
                    return@withContext
                }
                val opened =
                    try {
                        webcam.open()
                    } catch (_: Exception) {
                        false
                    }
                if (!opened) {
                    withContext(Dispatchers.Main) { cameraErrorMessage = cameraInitFailedMessage }
                    webcam.close()
                    return@withContext
                }
                try {
                    while (cameraScanVisible) {
                        val frame =
                            try {
                                webcam.image
                            } catch (_: Exception) {
                                withContext(Dispatchers.Main) { cameraErrorMessage = cameraReadFailedMessage }
                                null
                            } ?: break
                        withContext(Dispatchers.Main) { cameraFrame = frame }
                        Thread.sleep(100)
                    }
                } finally {
                    webcam.close()
                }
            }
        }
        if (cameraScanVisible) {
            AlertDialog(
                onDismissRequest = {
                    cameraScanVisible = false
                },
                title = { Text(openCameraLabel) },
                text = {
                    if (cameraErrorMessage != null) {
                        Text(cameraErrorMessage!!)
                    } else if (cameraFrame != null) {
                        Image(
                            bitmap = cameraFrame!!.toComposeImageBitmap(),
                            contentDescription = null,
                            modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp),
                        )
                    } else {
                        Text(stringResource(Res.string.listen_together_qr_camera_scanner_hint))
                    }
                },
                confirmButton = {
                    TextButton(
                        onClick = {
                            val frame = cameraFrame
                            if (frame == null) {
                                AppState.scope.launch { AppState.snackbarHostState.showSnackbar(cameraUnavailableMessage) }
                                return@TextButton
                            }
                            val payload = decodeQr(frame, MultiFormatReader())
                            val invitation =
                                payload?.let(::parseListenTogetherInvitation)
                                    ?: payload
                                        ?.takeUnless(::isListenTogetherServerBackedInvitation)
                                        ?.let(::extractListenTogetherRoomCode)
                                        ?.let { ListenTogetherInvitation(roomCode = it) }
                            if (invitation != null) {
                                pendingInvitation = invitation
                                scanId++
                                cameraScanVisible = false
                            } else {
                                AppState.scope.launch { AppState.snackbarHostState.showSnackbar(invalidInvitationMessage) }
                            }
                        },
                        enabled = cameraErrorMessage == null,
                        shapes = ButtonDefaults.shapes(),
                    ) { Text(scanLabel) }
                },
                dismissButton = {
                    TextButton(
                        onClick = {
                            cameraScanVisible = false
                        },
                        shapes = ButtonDefaults.shapes(),
                    ) { Text(cancelLabel) }
                },
            )
        }
        key(scanId) {
            SharedListenTogetherScreen(
                manager = manager,
                initialInvitation = pendingInvitation,
                onNavigateBack = null,
                onNavigateToSettings = { showSettings = true },
                onCopyText = { _, text -> AppState.copyToClipboard(text) },
                onEventMessage = { message, _ -> AppState.scope.launch { AppState.snackbarHostState.showSnackbar(message) } },
                onScanInvitationFromCamera = { cameraScanVisible = true },
                onImportInvitationImage = {
                    AppState.scope.launch {
                        val picked =
                            FileKit.openFilePicker(
                                type = FileKitType.File(listOf("png", "jpg", "jpeg", "webp")),
                                dialogSettings = FileKitDialogSettings(title = importQrLabel),
                            ) ?: return@launch
                        val invitation = withContext(Dispatchers.IO) { picked.decodeInvitationFromImage() }
                        if (invitation == null) {
                            AppState.snackbarHostState.showSnackbar(invalidInvitationMessage)
                        } else {
                            pendingInvitation = invitation
                            scanId++
                        }
                    }
                },
            )
        }
    }
}

private fun decodeQr(
    image: BufferedImage,
    reader: MultiFormatReader,
): String? =
    try {
        val width = image.width
        val height = image.height
        val pixels = IntArray(width * height)
        image.getRGB(0, 0, width, height, pixels, 0, width)
        reader.decode(BinaryBitmap(HybridBinarizer(RGBLuminanceSource(width, height, pixels)))).text
    } catch (_: NotFoundException) {
        null
    }

private fun PlatformFile.decodeInvitationFromImage(): ListenTogetherInvitation? {
    val image = runCatching { file.inputStream().use { ImageIO.read(it) } }.getOrNull() ?: return null
    val payload = decodeQr(image, MultiFormatReader()) ?: return null
    return parseListenTogetherInvitation(payload)
        ?: payload
            .takeUnless(::isListenTogetherServerBackedInvitation)
            ?.let(::extractListenTogetherRoomCode)
            ?.let { ListenTogetherInvitation(roomCode = it) }
}
