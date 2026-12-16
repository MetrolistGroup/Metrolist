package com.metrolist.android.ui.tv

import android.app.AlertDialog
import android.content.Context
import android.content.DialogInterface
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.metrolist.android.App
import com.metrolist.android.R
import com.metrolist.android.update.AppUpdateManager
import com.metrolist.android.update.AppUpdateState
import com.metrolist.android.update.GitHubRelease
import com.metrolist.android.update.UpdateFailure
import com.metrolist.shared.settings.Settings
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/**
 * Update prompts for [TvActivity]. They are framework dialogs, so every button takes D-pad focus and the
 * first action starts focused. A prompt appears for a startup check result and for update failures, and
 * follows [AppUpdateManager.state] through download and install once the user chooses Update.
 */
internal class TvUpdatePrompts(
    private val activity: TvActivity,
    private val playbackActive: Flow<Boolean>,
) : DefaultLifecycleObserver {
    private var dialog: AlertDialog? = null
    private var shownKey: String? = null

    /** True once the user started an update or opened the update screen, so state changes may show dialogs. */
    private var engaged = false

    fun start() {
        activity.lifecycle.addObserver(this)
        activity.lifecycleScope.launch {
            activity.repeatOnLifecycle(Lifecycle.State.STARTED) {
                AppUpdateManager.state.collect(::render)
            }
        }
        activity.lifecycleScope.launch { checkAtStartup() }
    }

    override fun onDestroy(owner: LifecycleOwner) {
        dialog?.dismiss()
        dialog = null
    }

    /** Opens the dialog that matches the current update state, for the notification and `ACTION_UPDATES` entry. */
    fun showCurrent() {
        engaged = true
        render(AppUpdateManager.state.value)
    }

    private suspend fun checkAtStartup() {
        if (!App.claimStartupUpdateCheck()) return
        val available =
            AppUpdateManager.checkAtStartup(context = activity, networkEnabled = Settings.shared.checkForUpdates)
        if (available == null) {
            Settings.shared.updatePromptVersion = ""
            Settings.shared.launchesSinceUpdatePrompt = 0
        } else if (Settings.shared.autoInstallUpdates && AppUpdateManager.canInstallWithoutPrompt(activity)) {
            AppUpdateManager.autoInstall(activity, available, playbackActive)
        } else if (Settings.shared.updatePromptVersion != available.updateKey) {
            Settings.shared.updatePromptVersion = available.updateKey
            Settings.shared.launchesSinceUpdatePrompt = 0
            offer(available)
        } else {
            val launches = Settings.shared.launchesSinceUpdatePrompt + 1
            if (launches >= 2) {
                Settings.shared.launchesSinceUpdatePrompt = 0
                offer(available)
            } else {
                Settings.shared.launchesSinceUpdatePrompt = launches
            }
        }
    }

    private fun offer(release: GitHubRelease) {
        engaged = true
        showAvailable(release)
    }

    private fun render(state: AppUpdateState) {
        if (!engaged) return
        when (state) {
            is AppUpdateState.Available -> {
                if (shownKey != state.release.updateKey) showAvailable(state.release)
            }

            is AppUpdateState.Downloading -> {
                show(
                    key = "downloading",
                    title = activity.getString(R.string.updates_installing_title),
                    message = activity.getString(R.string.updates_installing_description),
                    positive = null,
                    negative = activity.getString(R.string.cancel) to AppUpdateManager::cancelDownload,
                )
            }

            is AppUpdateState.Downloaded -> {
                if (state.installing) {
                    show(
                        key = "installing",
                        title = activity.getString(R.string.updates_installing_title),
                        message = activity.getString(R.string.updates_installing_prompt_description),
                        positive = null,
                        negative = null,
                    )
                } else {
                    show(
                        key = "downloaded",
                        title = activity.getString(R.string.updates_available_title, state.release.version),
                        message = null,
                        positive = activity.getString(R.string.updates_install) to { install(state) },
                        negative = activity.getString(R.string.action_not_now) to { engaged = false },
                    )
                }
            }

            is AppUpdateState.Error -> {
                val release = state.release
                show(
                    key = "error-${state.failure}",
                    title = activity.getString(errorTitle(state.failure)),
                    message = state.errorMessage?.takeIf { it.isNotBlank() },
                    positive =
                        release?.let { activity.getString(R.string.retry) to { download(it) } },
                    negative = activity.getString(R.string.cancel) to { engaged = false },
                )
            }

            else -> {
                dismiss()
            }
        }
    }

    private fun showAvailable(release: GitHubRelease) {
        show(
            key = release.updateKey,
            title = activity.getString(R.string.updates_available_title, release.version),
            message = activity.getString(R.string.updates_available_message),
            positive = activity.getString(R.string.updates_action) to { download(release) },
            negative = activity.getString(R.string.action_not_now) to { engaged = false },
        )
    }

    private fun download(release: GitHubRelease) {
        engaged = true
        activity.lifecycleScope.launch { AppUpdateManager.download(activity, release) }
    }

    private fun install(downloaded: AppUpdateState.Downloaded) {
        activity.lifecycleScope.launch { AppUpdateManager.install(activity, downloaded) }
    }

    private fun errorTitle(failure: UpdateFailure): Int =
        when (failure) {
            UpdateFailure.NO_APK -> R.string.updates_release_unavailable
            UpdateFailure.DIGEST -> R.string.updates_digest_failed
            UpdateFailure.DOWNLOAD -> R.string.updates_download_failed
            UpdateFailure.INSTALL -> R.string.updates_install_failed_title
            UpdateFailure.CHECK -> R.string.updates_error
        }

    private fun show(
        key: String,
        title: String,
        message: String?,
        positive: Pair<String, () -> Unit>?,
        negative: Pair<String, () -> Unit>?,
    ) {
        if (shownKey == key && dialog?.isShowing == true) return
        dialog?.setOnDismissListener(null)
        dialog?.dismiss()
        shownKey = key
        val builder = AlertDialog.Builder(activity, android.R.style.Theme_DeviceDefault_Dialog_Alert).setTitle(title)
        message?.let(builder::setMessage)
        positive?.let { (label, action) -> builder.setPositiveButton(label) { _, _ -> action() } }
        negative?.let { (label, action) -> builder.setNegativeButton(label) { _, _ -> action() } }
        // Without buttons the dialog could not be dismissed by the user, so it follows the state instead.
        builder.setCancelable(positive != null || negative != null)
        dialog =
            builder.create().also { created ->
                created.setOnCancelListener { engaged = false }
                created.setOnDismissListener { if (dialog === created) dialog = null }
                created.show()
                (created.getButton(DialogInterface.BUTTON_POSITIVE) ?: created.getButton(DialogInterface.BUTTON_NEGATIVE))
                    ?.requestFocus()
            }
    }

    private fun dismiss() {
        dialog?.dismiss()
        dialog = null
        shownKey = null
    }
}
