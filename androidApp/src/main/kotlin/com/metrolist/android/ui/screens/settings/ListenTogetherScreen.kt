package com.metrolist.android.ui.screens.settings

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.content.ContextCompat
import com.google.zxing.integration.android.IntentIntegrator
import com.journeyapps.barcodescanner.ScanContract
import com.journeyapps.barcodescanner.ScanOptions
import com.metrolist.android.LocalListenTogetherManager
import com.metrolist.android.LocalMiniPlayerBottomInset
import com.metrolist.android.utils.CrashLogUploader
import com.metrolist.android.utils.buildListenTogetherDebugReport
import com.metrolist.android.utils.copyToClipboard
import com.metrolist.android.utils.startActivitySafely
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.copied
import com.metrolist.shared.generated.resources.listen_together_debug_clip_label
import com.metrolist.shared.generated.resources.listen_together_debug_link_copied
import com.metrolist.shared.generated.resources.listen_together_debug_upload_failed
import com.metrolist.shared.generated.resources.listen_together_debug_uploading
import com.metrolist.shared.generated.resources.listen_together_invalid_qr_invitation
import com.metrolist.shared.generated.resources.listen_together_qr_camera_permission_denied
import com.metrolist.shared.generated.resources.listen_together_qr_scan_cancelled
import com.metrolist.shared.generated.resources.listen_together_share_logs
import com.metrolist.shared.listentogether.ListenTogetherInvitation
import com.metrolist.shared.listentogether.isListenTogetherServerBackedInvitation
import com.metrolist.shared.listentogether.parseListenTogetherInvitation
import com.metrolist.shared.utils.extractListenTogetherRoomCode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import timber.log.Timber
import com.metrolist.shared.ui.listentogether.ListenTogetherBlockedUsersScreen as SharedListenTogetherBlockedUsersScreen
import com.metrolist.shared.ui.listentogether.ListenTogetherLogsScreen as SharedListenTogetherLogsScreen
import com.metrolist.shared.ui.listentogether.ListenTogetherScreen as SharedListenTogetherScreen
import com.metrolist.shared.ui.listentogether.ListenTogetherServerScreen as SharedListenTogetherServerScreen
import com.metrolist.shared.ui.listentogether.ListenTogetherSettingsScreen as SharedListenTogetherSettingsScreen

@Composable
fun ListenTogetherScreen(
    onNavigateBack: () -> Unit,
    onNavigateToSettings: () -> Unit,
    initialInvitation: ListenTogetherInvitation? = null,
    onInvitationConsumed: (ListenTogetherInvitation) -> Unit = {},
) {
    val context = LocalContext.current
    val manager = LocalListenTogetherManager.current
    val scope = rememberCoroutineScope()
    var uploading by remember { mutableStateOf(false) }
    val copiedMessage = stringResource(Res.string.copied)
    val uploadingMessage = stringResource(Res.string.listen_together_debug_uploading)
    val linkCopiedMessage = stringResource(Res.string.listen_together_debug_link_copied)
    val uploadFailedMessage = stringResource(Res.string.listen_together_debug_upload_failed)
    val clipLabel = stringResource(Res.string.listen_together_debug_clip_label)
    val invalidInvitationMessage = stringResource(Res.string.listen_together_invalid_qr_invitation)
    val cameraPermissionDeniedMessage = stringResource(Res.string.listen_together_qr_camera_permission_denied)
    val scanCancelledMessage = stringResource(Res.string.listen_together_qr_scan_cancelled)
    var pendingInvitation by remember { mutableStateOf(initialInvitation) }
    var scanId by remember { mutableStateOf(0) }
    LaunchedEffect(initialInvitation) {
        if (initialInvitation != null) {
            pendingInvitation = initialInvitation
            scanId++
        }
    }
    val scanLauncher =
        rememberLauncherForActivityResult(ScanContract()) { result ->
            val contents = result.contents
            if (contents.isNullOrBlank()) {
                Toast.makeText(context, scanCancelledMessage, Toast.LENGTH_SHORT).show()
                return@rememberLauncherForActivityResult
            }
            val parsedInvitation = parseListenTogetherInvitation(contents)
            val invitation =
                parsedInvitation
                    ?: if (!isListenTogetherServerBackedInvitation(contents)) {
                        extractListenTogetherRoomCode(contents)?.let { ListenTogetherInvitation(roomCode = it) }
                    } else {
                        null
                    }
            if (invitation == null) {
                Toast.makeText(context, invalidInvitationMessage, Toast.LENGTH_LONG).show()
                return@rememberLauncherForActivityResult
            }
            pendingInvitation = invitation
            scanId++
        }
    val cameraPermissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            if (granted) {
                scanLauncher.launch(
                    ScanOptions()
                        .setDesiredBarcodeFormats(IntentIntegrator.QR_CODE)
                        .setPrompt("")
                        .setBeepEnabled(false)
                        .setOrientationLocked(false),
                )
            } else {
                Toast.makeText(context, cameraPermissionDeniedMessage, Toast.LENGTH_LONG).show()
            }
        }
    val startScan = {
        val hasPermission =
            ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED
        if (hasPermission) {
            scanLauncher.launch(
                ScanOptions()
                    .setDesiredBarcodeFormats(IntentIntegrator.QR_CODE)
                    .setPrompt("")
                    .setBeepEnabled(false)
                    .setOrientationLocked(false),
            )
        } else {
            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
        }
    }
    key(scanId) {
        SharedListenTogetherScreen(
            initialInvitation = pendingInvitation,
            onInvitationConsumed = onInvitationConsumed,
            manager = manager,
            onNavigateBack = onNavigateBack,
            onNavigateToSettings = onNavigateToSettings,
            onCopyText = { label, text -> context.copyToClipboard(label, text, copiedMessage) },
            onEventMessage = { message, isFailure ->
                Toast.makeText(context, message, if (isFailure) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
            },
            onScanInvitationFromCamera = startScan,
            bottomInset = LocalMiniPlayerBottomInset.current,
            onDebugUpload =
                manager?.let { listenTogether ->
                    {
                        if (!uploading) {
                            uploading = true
                            Toast.makeText(context, uploadingMessage, Toast.LENGTH_SHORT).show()
                            scope.launch {
                                try {
                                    val report = buildListenTogetherDebugReport(context, listenTogether)
                                    val paste = CrashLogUploader().upload(report)
                                    context.copyToClipboard(clipLabel, paste.url, linkCopiedMessage)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (e: Exception) {
                                    Timber.w(e, "Listen Together log upload failed")
                                    Toast.makeText(context, uploadFailedMessage, Toast.LENGTH_LONG).show()
                                } finally {
                                    uploading = false
                                }
                            }
                        }
                    }
                },
        )
    }
}

@Composable
fun ListenTogetherSettingsScreen(
    onNavigateBack: () -> Unit,
    onNavigateToServer: () -> Unit,
    onNavigateToBlockedUsers: () -> Unit,
    onNavigateToLogs: () -> Unit,
) {
    SharedListenTogetherSettingsScreen(
        manager = LocalListenTogetherManager.current,
        onNavigateBack = onNavigateBack,
        onNavigateToServer = onNavigateToServer,
        onNavigateToBlockedUsers = onNavigateToBlockedUsers,
        onNavigateToLogs = onNavigateToLogs,
        bottomInset = LocalMiniPlayerBottomInset.current,
    )
}

@Composable
fun ListenTogetherServerScreen(onNavigateBack: () -> Unit) {
    SharedListenTogetherServerScreen(
        manager = LocalListenTogetherManager.current,
        onNavigateBack = onNavigateBack,
        bottomInset = LocalMiniPlayerBottomInset.current,
    )
}

@Composable
fun ListenTogetherBlockedUsersScreen(onNavigateBack: () -> Unit) {
    SharedListenTogetherBlockedUsersScreen(
        manager = LocalListenTogetherManager.current,
        onNavigateBack = onNavigateBack,
        bottomInset = LocalMiniPlayerBottomInset.current,
    )
}

@Composable
fun ListenTogetherLogsScreen(onNavigateBack: () -> Unit) {
    val listenTogetherShareLogsText = stringResource(Res.string.listen_together_share_logs)

    val context = LocalContext.current
    val copiedMessage = stringResource(Res.string.copied)
    SharedListenTogetherLogsScreen(
        manager = LocalListenTogetherManager.current,
        onNavigateBack = onNavigateBack,
        onCopyText = { label, text -> context.copyToClipboard(label, text, copiedMessage) },
        onShareText = { logText ->
            val shareIntent =
                Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_TEXT, logText)
                }
            context.startActivitySafely(
                Intent.createChooser(shareIntent, listenTogetherShareLogsText),
            )
        },
        bottomInset = LocalMiniPlayerBottomInset.current,
    )
}
