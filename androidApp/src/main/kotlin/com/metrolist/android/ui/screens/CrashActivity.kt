/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.ui.screens

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.Process
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.colorResource
import androidx.core.content.FileProvider
import androidx.core.view.WindowCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.metrolist.android.BuildConfig
import com.metrolist.android.MainActivity
import com.metrolist.android.R
import com.metrolist.android.ui.screens.settings.UpdateDetailsScreen
import com.metrolist.android.ui.theme.systemDynamicColorScheme
import com.metrolist.android.update.AppUpdateManager
import com.metrolist.android.update.AppUpdateState
import com.metrolist.android.update.GitHubRelease
import com.metrolist.android.utils.CrashHandler
import com.metrolist.android.utils.CrashLogUploader
import com.metrolist.android.utils.isAndroidTv
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.crash_close
import com.metrolist.shared.generated.resources.crash_description
import com.metrolist.shared.generated.resources.crash_report_subject
import com.metrolist.shared.generated.resources.crash_restart
import com.metrolist.shared.generated.resources.crash_retry
import com.metrolist.shared.generated.resources.crash_share_logs
import com.metrolist.shared.generated.resources.crash_share_title
import com.metrolist.shared.generated.resources.crash_updates_install
import com.metrolist.shared.generated.resources.download_error_storage_full
import com.metrolist.shared.settings.ThemePaletteStyle
import com.metrolist.shared.ui.LocalIsTv
import com.metrolist.shared.ui.components.FocusOutlineProvider
import com.metrolist.shared.ui.crash.CrashLogsScreen
import com.metrolist.shared.ui.crash.CrashScreen
import com.metrolist.shared.ui.crash.CrashTheme
import com.metrolist.shared.ui.crash.CrashUpdate
import com.metrolist.shared.ui.crash.CrashUpdateActions
import com.metrolist.shared.ui.crash.CrashUpload
import com.metrolist.shared.ui.crash.CrashUploadActions
import com.metrolist.shared.ui.crash.crashColorScheme
import com.metrolist.shared.ui.theme.orIfIllegible
import com.metrolist.shared.ui.theme.themeColorScheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import timber.log.Timber
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class CrashActivity : ComponentActivity() {
    companion object {
        const val ACTION_STORAGE_FULL = "com.metrolist.music.crash.STORAGE_FULL"
        const val ACTION_UPDATES = "com.metrolist.music.crash.UPDATES"
    }

    private val incomingUpdateActionState = mutableStateOf(false)
    private val incomingInstallErrorState = mutableStateOf<Pair<String, String?>?>(null)

    private val report by lazy {
        CrashHandler
            .store(this)
            .list()
            .firstOrNull { it.id == intent.getStringExtra(CrashHandler.EXTRA_CRASH_ID) }
    }
    private val crashViewModel: CrashViewModel by viewModels {
        CrashViewModel.Factory(report?.text.orEmpty())
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleIncomingUpdateIntent(intent)
        intent.getStringExtra(CrashHandler.EXTRA_CRASH_ID)?.let { CrashHandler.store(this).acknowledge(it) }
        val failedProcess = intent.getIntExtra(CrashHandler.EXTRA_FAILED_PROCESS, 0)
        intent.removeExtra(CrashHandler.EXTRA_FAILED_PROCESS)
        if (failedProcess > 0 && failedProcess != Process.myPid()) Process.killProcess(failedProcess)
        WindowCompat.enableEdgeToEdge(window)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            window.isNavigationBarContrastEnforced = true
        }

        setContent {
            val isTv = remember { isAndroidTv() }
            val darkTheme = isSystemInDarkTheme()
            val colorScheme = rememberCrashColorScheme(darkTheme)
            SideEffect {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                    // Android 7 only supports light navigation icons.
                    val navigationBarColor =
                        if (Build.VERSION.SDK_INT <
                            Build.VERSION_CODES.O
                        ) {
                            darkColorScheme().surface
                        } else {
                            colorScheme.surface
                        }
                    @Suppress("DEPRECATION")
                    window.navigationBarColor = navigationBarColor.toArgb()
                }
                WindowCompat.getInsetsController(window, window.decorView).apply {
                    isAppearanceLightStatusBars = !darkTheme
                    isAppearanceLightNavigationBars = !darkTheme
                }
            }
            CrashTheme(darkTheme, colorScheme) {
                CrashTvProvider(isTv) {
                    if (intent.action == ACTION_STORAGE_FULL) {
                        AlertDialog(
                            onDismissRequest = { finishAffinity() },
                            text = { Text(stringResource(Res.string.download_error_storage_full)) },
                            confirmButton = {
                                TextButton(onClick = ::restartApp, shapes = ButtonDefaults.shapes()) {
                                    Text(stringResource(Res.string.crash_retry))
                                }
                            },
                            dismissButton = {
                                TextButton(onClick = { finishAffinity() }, shapes = ButtonDefaults.shapes()) {
                                    Text(stringResource(Res.string.crash_close))
                                }
                            },
                        )
                        return@CrashTvProvider
                    }
                    var showLogs by rememberSaveable {
                        mutableStateOf(intent.action == CrashHandler.ACTION_LOGS && !incomingUpdateActionState.value)
                    }
                    var showUpdate by rememberSaveable {
                        mutableStateOf(incomingUpdateActionState.value || incomingInstallErrorState.value != null)
                    }
                    val scope = rememberCoroutineScope()
                    val updateState by AppUpdateManager.state.collectAsState()
                    val incomingUpdateAction = incomingUpdateActionState.value
                    val incomingInstallError = incomingInstallErrorState.value
                    LaunchedEffect(incomingUpdateAction, incomingInstallError) {
                        if (incomingUpdateAction) {
                            showLogs = false
                            showUpdate = true
                            incomingUpdateActionState.value = false
                        }
                        incomingInstallError?.let { (error, attemptToken) ->
                            AppUpdateManager.restoreInstallFailure(error, attemptToken)
                            showLogs = false
                            showUpdate = true
                            incomingInstallErrorState.value = null
                        }
                    }
                    LaunchedEffect(Unit) {
                        val _ =
                            AppUpdateManager.check(
                                this@CrashActivity,
                                crashRecovery = true,
                                preserveInstallError = true,
                            )
                    }
                    val closeLogs = { if (intent.action == CrashHandler.ACTION_LOGS) finish() else showLogs = false }
                    if (showLogs) {
                        CrashLogsScreen(CrashHandler.store(this), onClose = closeLogs, onShare = ::shareCrashLog)
                    } else if (BuildConfig.UPDATER_ENABLED && showUpdate) {
                        BackHandler { showUpdate = false }
                        UpdateDetailsScreen(onNavigateBack = { showUpdate = false }, crashRecovery = true)
                    } else {
                        CrashScreen(
                            report = report,
                            description = stringResource(Res.string.crash_description),
                            continueLabel = stringResource(Res.string.crash_restart),
                            shareLabel = stringResource(Res.string.crash_share_logs),
                            onContinue = ::restartApp,
                            onShare = ::shareCrashLog,
                            onClose = { finishAffinity() },
                            onLogs = { showLogs = true },
                            update =
                                if (BuildConfig.UPDATER_ENABLED) {
                                    CrashUpdateActions(
                                        state = updateState.toCrashUpdate(),
                                        label = stringResource(Res.string.crash_updates_install),
                                        onUpdate = {
                                            val release = (updateState as? AppUpdateState.Available)?.release
                                            showUpdate = true
                                            if (release != null) {
                                                scope.launch {
                                                    AppUpdateManager.download(this@CrashActivity, release, crashRecovery = true)
                                                }
                                            }
                                        },
                                        onDetails = { showUpdate = true },
                                    )
                                } else {
                                    null
                                },
                            upload = CrashUploadActions(crashViewModel.uploadState, crashViewModel::upload),
                        )
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIncomingUpdateIntent(intent)
    }

    private fun handleIncomingUpdateIntent(intent: Intent?) {
        if (intent == null) return
        if (intent.action == ACTION_UPDATES) {
            incomingUpdateActionState.value = true
        }
        val error = intent.getStringExtra(MainActivity.EXTRA_UPDATE_INSTALL_ERROR)
        if (!error.isNullOrBlank()) {
            val attempt = intent.getStringExtra(MainActivity.EXTRA_UPDATE_INSTALL_ATTEMPT)
            incomingInstallErrorState.value = error to attempt
            intent.removeExtra(MainActivity.EXTRA_UPDATE_INSTALL_ERROR)
            intent.removeExtra(MainActivity.EXTRA_UPDATE_INSTALL_ATTEMPT)
        }
    }

    private fun restartApp() {
        startActivity(Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK))
        finishAffinity()
    }

    private fun shareCrashLog(crashLog: String) {
        if (crashLog == (crashViewModel.uploadState as? CrashUpload.Uploaded)?.url) return shareText(crashLog)
        try {
            val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.getDefault()).format(Date())
            val fileName = "metrolist_crash_$timestamp.txt"
            val crashDir = File(cacheDir, "crashes").apply { mkdirs() }
            val crashFile = File(crashDir, fileName)
            crashFile.writeText(crashLog)

            val uri =
                FileProvider.getUriForFile(
                    this,
                    "$packageName.fileprovider",
                    crashFile,
                )

            val shareIntent =
                Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_STREAM, uri)
                    putExtra(Intent.EXTRA_TEXT, crashLog)
                    putExtra(Intent.EXTRA_SUBJECT, getString(R.string.crash_report_subject))
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                }

            startActivity(Intent.createChooser(shareIntent, getString(R.string.crash_share_title)))
        } catch (_: Exception) {
            shareText(crashLog)
        }
    }

    private fun shareText(text: String) {
        val shareIntent =
            Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_TEXT, text)
                putExtra(Intent.EXTRA_SUBJECT, getString(R.string.crash_report_subject))
            }
        startActivity(Intent.createChooser(shareIntent, getString(R.string.crash_share_title)))
    }
}

@Composable
private fun CrashTvProvider(
    isTv: Boolean,
    content: @Composable () -> Unit,
) = CompositionLocalProvider(LocalIsTv provides isTv) { FocusOutlineProvider(enabled = isTv, content = content) }

private fun AppUpdateState.toCrashUpdate(): CrashUpdate =
    when (this) {
        AppUpdateState.Idle, AppUpdateState.Checking -> CrashUpdate.Checking
        is AppUpdateState.UpToDate -> CrashUpdate.UpToDate
        is AppUpdateState.Error -> CrashUpdate.Failed
        is AppUpdateState.Available -> CrashUpdate.Available(release.crashVersion)
        is AppUpdateState.Downloading -> CrashUpdate.Available(release.crashVersion, busy = true)
        is AppUpdateState.Downloaded -> CrashUpdate.Available(release.crashVersion, busy = installing)
    }

private val GitHubRelease.crashVersion: String? get() = version.takeUnless { isNightly }

/** Follows the wallpaper like the app does by default. Settings stay unread, because they can be what crashed. */
@Composable
private fun rememberCrashColorScheme(darkTheme: Boolean): ColorScheme {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return remember(darkTheme) { crashColorScheme(darkTheme) }
    val context = LocalContext.current
    val wallpaperSeed = colorResource(android.R.color.system_accent1_500)
    return remember(context, LocalConfiguration.current, darkTheme, wallpaperSeed) {
        systemDynamicColorScheme(context, darkTheme).orIfIllegible(darkTheme) {
            themeColorScheme(wallpaperSeed, darkTheme, ThemePaletteStyle.TONAL_SPOT)
        }
    }
}

private class CrashViewModel(
    private val crashLog: String,
    private val uploader: CrashLogUploader = CrashLogUploader(),
) : ViewModel() {
    var uploadState by mutableStateOf<CrashUpload>(CrashUpload.Idle)
        private set

    private var uploadJob: Job? = null

    fun upload() {
        if (uploadJob?.isActive == true) return
        uploadState = CrashUpload.Uploading
        uploadJob =
            viewModelScope.launch {
                uploadState =
                    try {
                        uploader.upload(crashLog).let { CrashUpload.Uploaded(it.id, it.url) }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: Exception) {
                        Timber.w(e, "Could not upload crash log")
                        CrashUpload.Failed
                    }
            }
    }

    class Factory(
        private val crashLog: String,
    ) : ViewModelProvider.Factory {
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            require(modelClass.isAssignableFrom(CrashViewModel::class.java))
            @Suppress("UNCHECKED_CAST")
            return CrashViewModel(crashLog) as T
        }
    }
}
