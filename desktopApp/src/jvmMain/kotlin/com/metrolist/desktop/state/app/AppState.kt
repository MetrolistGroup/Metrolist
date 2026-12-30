/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.desktop.state.app

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.ui.platform.Clipboard
import com.metrolist.desktop.state.content.SearchState
import com.metrolist.desktop.update.DesktopUpdateManager
import com.metrolist.desktop.update.GitHubDesktopRelease
import com.metrolist.desktop.update.desktopUpdateCheckIsDue
import com.metrolist.desktop.utils.AppLogger
import com.metrolist.desktop.utils.WaylandScale
import com.metrolist.desktop.window.DesktopClipboard
import com.metrolist.shared.api.artwork.AnimatedArtworkService
import com.metrolist.shared.api.artwork.DirectCanvasProvider
import com.metrolist.shared.discord.DiscordRpcManager
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.clipboard_copy_failed
import com.metrolist.shared.generated.resources.copied
import com.metrolist.shared.generated.resources.could_not_download_update_manager
import com.metrolist.shared.generated.resources.could_not_update_appimage
import com.metrolist.shared.generated.resources.update_failed
import com.metrolist.shared.generated.resources.updates_available_title
import com.metrolist.shared.generated.resources.updates_title
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTube
import com.metrolist.shared.ui.settings.SettingsPageId
import com.metrolist.shared.ui.utils.setText
import com.metrolist.shared.update.UPDATE_CHANNEL_NIGHTLY
import com.metrolist.shared.update.UPDATE_CHANNEL_STABLE
import com.metrolist.shared.utils.OsUtil
import com.metrolist.shared.utils.tryOpenUrl
import dev.nucleusframework.share.ShareException
import dev.nucleusframework.share.ShareSheet
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.getString
import kotlin.time.Duration.Companion.hours

object AppState {
    val directCanvasProvider by lazy { DirectCanvasProvider(GlobalYouTube.client) }
    private val animatedArtworkServiceDelegate = lazy { AnimatedArtworkService(GlobalYouTube.client) }
    val animatedArtworkService by animatedArtworkServiceDelegate
    internal val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    val snackbarHostState = SnackbarHostState()

    private var updateDownloadJob: Job? = null

    private val updateInitialization: Job =
        scope.launch {
            applyReleases(DesktopUpdateManager.cachedReleases())
            if (Settings.shared.checkForUpdates &&
                desktopUpdateCheckIsDue(Settings.shared.lastUpdateCheckAttemptTimestamp, System.currentTimeMillis())
            ) {
                checkForUpdates(notify = true)
            }
        }

    init {
        DesktopClipboard.onCopyFailed = {
            val _ = scope.launch { showCopyFailure() }
        }
        // Hourly keeps nightly users current while staying far below GitHub's unauthenticated rate limit.
        scope.launch {
            while (true) {
                delay(1.hours)
                if (Settings.shared.checkForUpdates) checkForUpdates(notify = true)
            }
        }
    }

    private suspend fun applyReleases(releases: List<GitHubDesktopRelease>) {
        UiState.updateReleases = releases.filterNot { it.isNightly }
        val update = DesktopUpdateManager.availableUpdate(releases)
        if (UiState.availableUpdate?.updateKey != update?.updateKey) UiState.updateDownloadError = null
        UiState.availableUpdate = update
        val installOption = DesktopUpdateManager.installOption(update)
        UiState.canInstallUpdate = installOption.canInstall
        UiState.updateInstallsAppImage = installOption.canInstall && installOption.installsAppImage
    }

    fun setFollowNightlyUpdates(enabled: Boolean) {
        Settings.shared.updateChannel = if (enabled) UPDATE_CHANNEL_NIGHTLY else UPDATE_CHANNEL_STABLE
        if (!enabled && UiState.availableUpdate?.isNightly == true) {
            // The next check may fail or already be running; the old offer is no longer eligible.
            UiState.availableUpdate = null
            UiState.canInstallUpdate = false
            UiState.updateInstallsAppImage = false
            UiState.updateDownloadError = null
        }
        checkForUpdates()
    }

    fun checkForUpdates(notify: Boolean = false) {
        if (UiState.isCheckingForUpdates || UiState.isDownloadingUpdate || UiState.updateManagerStarted) return
        UiState.isCheckingForUpdates = true
        UiState.updateCheckFailed = false
        scope.launch {
            try {
                updateInitialization.join()
                DesktopUpdateManager.check().fold(
                    onSuccess = {
                        applyReleases(it)
                        UiState.hasCheckedForUpdates = true
                        if (notify) notifyUpdateAvailable()
                    },
                    onFailure = {
                        UiState.updateCheckFailed = true
                        AppLogger.warning("Updates", "Update check failed", it)
                    },
                )
            } finally {
                UiState.isCheckingForUpdates = false
            }
        }
    }

    private fun notifyUpdateAvailable() {
        val release = UiState.availableUpdate ?: return
        if (!Settings.shared.updateNotifications || Settings.shared.lastNotifiedUpdateVersion == release.updateKey) return
        scope.launch {
            Settings.shared.lastNotifiedUpdateVersion = release.updateKey
            val result =
                snackbarHostState.showSnackbar(
                    message = getString(Res.string.updates_available_title, release.version),
                    actionLabel = getString(Res.string.updates_title),
                    withDismissAction = true,
                    duration = SnackbarDuration.Long,
                )
            if (result == SnackbarResult.ActionPerformed) {
                UiState.selectedSettingsPage = SettingsPageId.UPDATES
                UiState.showSettings = true
            }
        }
    }

    @Volatile
    private var activeClipboard: Clipboard? = null

    internal fun bindClipboard(clipboard: Clipboard) {
        activeClipboard = clipboard
    }

    internal fun unbindClipboard(clipboard: Clipboard) {
        if (activeClipboard === clipboard) activeClipboard = null
    }

    fun copyToClipboard(
        text: String,
        onCopied: () -> Unit = {},
    ) {
        // Native Wayland has no AWT clipboard, so only the window can reach the system one.
        val clipboard = if (WaylandScale.isNativeWaylandActive()) activeClipboard else DesktopClipboard
        scope.launch {
            if (clipboard == null) {
                showCopyFailure()
            } else if (clipboard.setText(text)) {
                onCopied()
                snackbarHostState.showSnackbar(getString(Res.string.copied))
            }
        }
    }

    private suspend fun showCopyFailure() {
        snackbarHostState.showSnackbar(getString(Res.string.clipboard_copy_failed))
    }

    fun shareLink(
        link: String,
        title: String,
        onCopied: () -> Unit = {},
    ) {
        copyToClipboard(link, onCopied)
        if (OsUtil.isLinux) {
            return
        }
        scope.launch {
            try {
                ShareSheet.share {
                    this.title = title
                    url(link)
                }
            } catch (e: ShareException) {
                AppLogger.warning("Main", "${e.error}: ${e.message}")
            }
        }
    }

    fun installUpdate() {
        val release = UiState.availableUpdate ?: return
        if (UiState.isDownloadingUpdate || UiState.isCheckingForUpdates || UiState.updateManagerStarted) return
        UiState.isDownloadingUpdate = true
        UiState.updateDownloadError = null
        val appImage = UiState.updateInstallsAppImage
        updateDownloadJob =
            scope.launch {
                try {
                    if (!DesktopUpdateManager.canInstall(release)) {
                        openUpdateRelease(release)
                        return@launch
                    }
                    DesktopUpdateManager
                        .downloadAndLaunch(release.tagName, release.installAsset?.digest) {
                            withContext(Dispatchers.Main) { UiState.updateManagerStarted = true }
                        }.fold(
                            onSuccess = {},
                            onFailure = {
                                AppLogger.warning("Updates", "Update installation failed", it)
                                UiState.updateDownloadError =
                                    getString(
                                        if (appImage) {
                                            Res.string.could_not_update_appimage
                                        } else {
                                            Res.string.could_not_download_update_manager
                                        },
                                    )
                            },
                        )
                } finally {
                    UiState.isDownloadingUpdate = false
                }
            }
    }

    fun openUpdateRelease(release: GitHubDesktopRelease) {
        tryOpenUrl(release.url) { opened ->
            if (!opened) {
                scope.launch {
                    val message = getString(Res.string.update_failed)
                    UiState.updateDownloadError = message
                    snackbarHostState.showSnackbar(message)
                }
            }
        }
    }

    fun cancelUpdateDownload() {
        updateDownloadJob?.cancel()
        DesktopUpdateManager.cancelDownload()
    }

    suspend fun release() {
        cancelUpdateDownload()
        SearchState.close()
        if (animatedArtworkServiceDelegate.isInitialized()) {
            val _ = runCatching { animatedArtworkService.dispose() }
        }
        scope.coroutineContext[Job]?.cancelAndJoin()
        DiscordRpcManager
            .destroy()
        val _ = runCatching { GlobalYouTube.close() }
    }
}
