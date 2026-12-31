package com.metrolist.android.ui

import android.content.pm.PackageManager
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.back
import com.metrolist.shared.generated.resources.login_webview_unsupported
import com.metrolist.shared.generated.resources.token_login
import com.metrolist.shared.ui.components.AlertDialog
import com.metrolist.shared.ui.components.signInBlockedByOfflineMode
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun webViewSignInBlocked(
    onDismiss: () -> Unit,
    onTokenLogin: (() -> Unit)? = null,
): Boolean {
    if (signInBlockedByOfflineMode(onDismiss)) return true
    val context = LocalContext.current
    if (remember(context) { context.packageManager.hasSystemFeature(PackageManager.FEATURE_WEBVIEW) }) return false

    AlertDialog(
        onDismissRequest = onDismiss,
        text = { Text(stringResource(Res.string.login_webview_unsupported)) },
        confirmButton = {
            TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) { Text(stringResource(Res.string.back)) }
        },
        dismissButton =
            onTokenLogin?.let { login ->
                { TextButton(onClick = login, shapes = ButtonDefaults.shapes()) { Text(stringResource(Res.string.token_login)) } }
            },
    )
    return true
}
