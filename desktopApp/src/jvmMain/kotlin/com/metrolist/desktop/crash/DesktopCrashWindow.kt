package com.metrolist.desktop.crash

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.graphics.decodeToImageBitmap
import androidx.compose.ui.graphics.painter.BitmapPainter
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.LocalWindowExceptionHandlerFactory
import androidx.compose.ui.window.WindowExceptionHandler
import androidx.compose.ui.window.WindowExceptionHandlerFactory
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.rememberWindowState
import com.metrolist.desktop.update.DesktopUpdateManager
import com.metrolist.desktop.window.DesktopWindow
import com.metrolist.desktop.window.desktopApplication
import com.metrolist.shared.crash.CrashReport
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.app_name
import com.metrolist.shared.generated.resources.crash_description_save
import com.metrolist.shared.generated.resources.crash_restart
import com.metrolist.shared.generated.resources.crash_save_log
import com.metrolist.shared.generated.resources.crash_updates_action
import com.metrolist.shared.ui.crash.CrashScreen
import com.metrolist.shared.ui.crash.CrashTheme
import com.metrolist.shared.ui.crash.CrashUpdate
import com.metrolist.shared.ui.crash.CrashUpdateActions
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.update.NIGHTLY_TAG
import com.metrolist.shared.utils.openUrl
import dev.nucleusframework.darkmodedetector.getPlatformDarkModeDetector
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource
import java.awt.Window
import kotlin.system.exitProcess

/**
 * Blocks until the recovery window closes and then exits. Failures inside the window reach [onFailure], and
 * failures to open it are thrown.
 */
@OptIn(ExperimentalComposeUiApi::class)
internal fun showCrashWindow(
    report: CrashReport?,
    onShown: () -> Unit,
    onFailure: (Throwable) -> Unit,
) {
    // The graphics driver may have caused the crash, so recovery draws without it.
    System.setProperty("skiko.renderApi", "SOFTWARE")
    val darkTheme = systemInDarkTheme()
    val icon =
        runCatching {
            CrashReport::class.java.getResourceAsStream("/logo.png")?.use { BitmapPainter(it.readBytes().decodeToImageBitmap()) }
        }.getOrNull()
    val exceptionHandlers =
        object : WindowExceptionHandlerFactory {
            override fun exceptionHandler(window: Window) = WindowExceptionHandler(onFailure)
        }
    desktopApplication {
        CompositionLocalProvider(LocalWindowExceptionHandlerFactory provides exceptionHandlers) {
            DesktopWindow(
                onCloseRequest = { exitProcess(0) },
                title = stringResource(Res.string.app_name),
                state = rememberWindowState(position = WindowPosition(Alignment.Center), size = DpSize(960.dp, 680.dp)),
                icon = icon,
                minimumSize = DpSize(400.dp, 480.dp),
            ) {
                LaunchedEffect(Unit) {
                    withFrameNanos {}
                    onShown()
                }
                CrashTheme(darkTheme) { DesktopCrashScreen(report) }
            }
        }
    }
}

@Composable
private fun DesktopCrashScreen(report: CrashReport?) {
    val scope = rememberCoroutineScope()
    var release by remember { mutableStateOf<DesktopUpdateManager.RecoveryRelease?>(null) }
    var update by remember { mutableStateOf<CrashUpdate>(CrashUpdate.Checking) }

    fun available(
        release: DesktopUpdateManager.RecoveryRelease,
        busy: Boolean,
    ) = CrashUpdate.Available(release.version.takeUnless { release.tag == NIGHTLY_TAG }, busy)

    LaunchedEffect(Unit) {
        val result = DesktopUpdateManager.checkForRecovery()
        release = result.getOrNull()
        update =
            when {
                result.isFailure -> CrashUpdate.Failed
                else -> release?.let { available(it, busy = false) } ?: CrashUpdate.UpToDate
            }
    }
    CrashScreen(
        report = report,
        description = stringResource(Res.string.crash_description_save),
        continueLabel = stringResource(Res.string.crash_restart),
        shareLabel = stringResource(Res.string.crash_save_log),
        onContinue = DesktopCrashRecovery::restart,
        onShare = DesktopCrashRecovery::share,
        shareIcon = MetrolistIcons.Outlined.Download,
        update =
            CrashUpdateActions(
                state = update,
                label = stringResource(Res.string.crash_updates_action),
                onUpdate = {
                    release?.let { target ->
                        update = available(target, busy = true)
                        scope.launch {
                            if (target.inApp &&
                                DesktopUpdateManager.downloadAndLaunch(target.tag, target.installerDigest).isSuccess
                            ) {
                                exitProcess(0)
                            }
                            openUrl(target.url)
                            update = available(target, busy = false)
                        }
                    }
                },
            ),
    )
}

internal fun systemInDarkTheme(): Boolean =
    try {
        getPlatformDarkModeDetector().isDark()
    } catch (_: LinkageError) {
        false
    } catch (_: Exception) {
        false
    }
