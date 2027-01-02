package com.metrolist.android.ui.components

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.platform.LocalContext
import com.metrolist.android.BuildConfig
import com.metrolist.android.update.AppUpdateManager
import com.metrolist.android.update.AppUpdateState
import com.metrolist.android.update.pendingRelease
import com.metrolist.shared.auth.AuthManager
import com.metrolist.shared.ui.components.AccountMenuUpdateBanner
import com.metrolist.shared.ui.components.AccountPopupDialog
import com.metrolist.shared.ui.tv.RequestTvFocus
import com.metrolist.shared.ui.tv.tvFocusHighlight

@Composable
fun AccountMenu(
    onClose: () -> Unit,
    onNavigateToLogin: () -> Unit,
    onNavigateToTokenLogin: () -> Unit,
    onNavigateToSwitchChannel: () -> Unit,
    onNavigateToStatistics: () -> Unit,
    onNavigateToIntegrations: () -> Unit,
    onNavigateToSettings: () -> Unit,
    onNavigateToUpdates: () -> Unit,
    onLogout: () -> Unit,
) {
    val context = LocalContext.current
    val authManager = remember(context) { AuthManager() }
    val appUpdateState by AppUpdateManager.state.collectAsState()
    val pendingUpdate = if (BuildConfig.UPDATER_ENABLED) appUpdateState.pendingRelease else null
    val initialFocusRequester = remember { FocusRequester() }
    var logoutAfterClose by remember { mutableStateOf(false) }
    RequestTvFocus(initialFocusRequester)

    AccountPopupDialog(
        isSignedIn = authManager.isLoggedIn,
        accountName = authManager.accountName.takeIf { it.isNotBlank() },
        accountSubtitle =
            authManager.accountChannelHandle
                .ifBlank { authManager.accountEmail }
                .takeIf { it.isNotBlank() },
        accountImageUrl = authManager.accountThumbnail.takeIf { it.isNotBlank() },
        onDismiss = {
            onClose()
            if (logoutAfterClose) onLogout()
        },
        onSignIn = onNavigateToLogin,
        onTokenLogin = onNavigateToTokenLogin,
        onSwitchChannel = onNavigateToSwitchChannel,
        onNavigateToStatistics = onNavigateToStatistics,
        onNavigateToIntegrations = onNavigateToIntegrations,
        onNavigateToSettings = onNavigateToSettings,
        onLogout = { onSuccess ->
            logoutAfterClose = true
            onSuccess()
        },
        initialFocusRequester = initialFocusRequester,
        focusModifier = { shape -> Modifier.tvFocusHighlight(shape, outlined = true) },
        afterMenuContent =
            pendingUpdate?.let { release ->
                { dismiss ->
                    AccountMenuUpdateBanner(
                        version = release.version,
                        isNightly = release.isNightly,
                        isDownloading = appUpdateState is AppUpdateState.Downloading,
                        onClick = { dismiss(onNavigateToUpdates) },
                        focusModifier = { shape -> Modifier.tvFocusHighlight(shape, outlined = true) },
                    )
                }
            },
    )
}
