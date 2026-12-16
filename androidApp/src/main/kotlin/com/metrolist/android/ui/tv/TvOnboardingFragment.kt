package com.metrolist.android.ui.tv

import android.Manifest
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.ProgressBar
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.activity.result.contract.ActivityResultContracts
import androidx.annotation.StringRes
import androidx.fragment.app.Fragment
import androidx.fragment.app.activityViewModels
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.metrolist.android.App
import com.metrolist.android.R
import com.metrolist.android.onboarding.LegacyInstallMigration
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.onboarding.OnboardingPage
import com.metrolist.shared.utils.isCrashReportingAvailable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/** Where the user wants to go once onboarding ends. */
enum class TvOnboardingDestination { HOME, LOGIN }

/** Page state that survives a configuration change, which recreates [TvActivity] and this fragment. */
class TvOnboardingViewModel : ViewModel() {
    data class State(
        val page: OnboardingPage = OnboardingPage.WELCOME,
        val sendCrashReports: Boolean = false,
        val startingFresh: Boolean = false,
        val libraryStartedFresh: Boolean = false,
        @StringRes val error: Int? = null,
    )

    val state = MutableStateFlow(State())

    inline fun update(change: State.() -> State) {
        state.value = state.value.change()
    }
}

/**
 * XML counterpart of the phone's onboarding. It runs the same steps through [LegacyInstallMigration] and
 * [App.completeOnboarding], except for the language and playback pages, which are Compose settings pages.
 */
class TvOnboardingFragment : Fragment(R.layout.tv_onboarding_fragment) {
    private val viewModel: TvOnboardingViewModel by activityViewModels()
    private val app: App get() = requireContext().applicationContext as App
    private val migration: LegacyInstallMigration get() = app.legacyInstallMigration

    private lateinit var step: TextView
    private lateinit var title: TextView
    private lateinit var description: TextView
    private lateinit var accountsView: TextView
    private lateinit var errorView: TextView
    private lateinit var progress: ProgressBar
    private lateinit var primary: TextView
    private lateinit var secondary: TextView

    private val notificationsLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            Settings.shared.updateNotifications = granted
            if (granted) nextPage() else viewModel.update { copy(error = R.string.onboarding_notifications_denied) }
        }

    private val hasLegacyInstallation: Boolean get() = app.hadLegacyInstallationAtStartup

    private fun pages(state: TvOnboardingViewModel.State): List<OnboardingPage> =
        buildList {
            add(OnboardingPage.WELCOME)
            if (hasLegacyInstallation && !state.libraryStartedFresh) {
                add(OnboardingPage.MIGRATION)
                add(OnboardingPage.MIGRATION_COMPLETE)
            }
            if (isCrashReportingAvailable()) add(OnboardingPage.CRASH_REPORTS)
            add(OnboardingPage.NOTIFICATIONS)
            add(OnboardingPage.FINISH)
        }

    override fun onViewCreated(
        view: View,
        savedInstanceState: Bundle?,
    ) {
        step = view.findViewById(R.id.tv_onboarding_step)
        title = view.findViewById(R.id.tv_onboarding_title)
        description = view.findViewById(R.id.tv_onboarding_description)
        accountsView = view.findViewById(R.id.tv_onboarding_accounts)
        errorView = view.findViewById(R.id.tv_onboarding_error)
        progress = view.findViewById(R.id.tv_onboarding_progress)
        primary = view.findViewById(R.id.tv_onboarding_primary)
        secondary = view.findViewById(R.id.tv_onboarding_secondary)

        val backCallback =
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (migration.operationInProgress.value) return
                    val state = viewModel.state.value
                    val index = pages(state).indexOf(state.page)
                    if (index > 0) {
                        viewModel.update { copy(page = pages(this)[index - 1], error = null) }
                    } else {
                        requireActivity().finish()
                    }
                }
            }
        requireActivity().onBackPressedDispatcher.addCallback(viewLifecycleOwner, backCallback)

        viewLifecycleOwner.lifecycleScope.launch {
            viewLifecycleOwner.repeatOnLifecycle(Lifecycle.State.STARTED) {
                combine(viewModel.state, migration.operationInProgress, migration.operationResult) { state, working, result ->
                    Triple(state, working, result)
                }.collect { (state, working, result) ->
                    if (state.page == OnboardingPage.MIGRATION && !working && result != null) {
                        onMigrationResult(result, state)
                    } else {
                        render(state, working)
                    }
                }
            }
        }
    }

    private fun onMigrationResult(
        result: Result<Unit>,
        state: TvOnboardingViewModel.State,
    ) {
        migration.clearResult()
        result
            .onSuccess {
                if (state.startingFresh) {
                    viewModel.update {
                        copy(
                            libraryStartedFresh = true,
                            error = null,
                            page = if (isCrashReportingAvailable()) OnboardingPage.CRASH_REPORTS else OnboardingPage.NOTIFICATIONS,
                        )
                    }
                } else {
                    nextPage()
                }
            }.onFailure { viewModel.update { copy(error = R.string.onboarding_migration_failed) } }
    }

    private fun nextPage() {
        val state = viewModel.state.value
        val pages = pages(state)
        val index = pages.indexOf(state.page).coerceAtLeast(0)
        if (index < pages.lastIndex) {
            viewModel.update { copy(page = pages[index + 1], error = null) }
        } else {
            complete(TvOnboardingDestination.HOME)
        }
    }

    private fun complete(destination: TvOnboardingDestination) {
        (requireActivity() as TvActivity).onOnboardingComplete(viewModel.state.value.sendCrashReports, destination)
    }

    private fun render(
        state: TvOnboardingViewModel.State,
        working: Boolean,
    ) {
        val pages = pages(state)
        val page = state.page.takeIf { it in pages } ?: OnboardingPage.WELCOME
        val accounts = if (page == OnboardingPage.MIGRATION_COMPLETE) savedAccounts() else emptyList()
        val noAccounts = page == OnboardingPage.MIGRATION_COMPLETE && accounts.isEmpty()
        val recovering = page == OnboardingPage.MIGRATION && state.error != null

        step.text = getString(R.string.onboarding_step_of, pages.indexOf(page) + 1, pages.size)
        title.setText(if (noAccounts) R.string.onboarding_library_migrated_title else titleRes(page))
        description.setText(
            when {
                noAccounts -> R.string.onboarding_library_migrated_description
                recovering -> R.string.onboarding_migration_recovery_description
                else -> descriptionRes(page)
            },
        )
        accountsView.text = accounts.joinToString("\n")
        accountsView.visibility = if (accounts.isEmpty()) View.GONE else View.VISIBLE
        errorView.visibility = if (state.error != null) View.VISIBLE else View.GONE
        state.error?.let(errorView::setText)
        progress.visibility = if (working) View.VISIBLE else View.GONE

        primary.setText(primaryLabel(page))
        primary.setOnClickListener { if (!working) onPrimary(page) }
        val secondaryLabel = secondaryLabel(page, recovering)
        secondary.visibility = if (secondaryLabel == null) View.GONE else View.VISIBLE
        secondaryLabel?.let(secondary::setText)
        secondary.setOnClickListener { if (!working) onSecondary(page) }

        // Keep the user's position when the page is redrawn, and start each page on its primary action.
        if (!primary.hasFocus() && !secondary.hasFocus()) primary.requestFocus()
    }

    private fun onPrimary(page: OnboardingPage) {
        when (page) {
            OnboardingPage.MIGRATION -> {
                viewModel.update { copy(startingFresh = false, error = null) }
                migration.clearResult()
                viewLifecycleOwner.lifecycleScope.launch { migration.migrate() }
            }

            OnboardingPage.CRASH_REPORTS -> {
                viewModel.update { copy(sendCrashReports = true) }
                nextPage()
            }

            OnboardingPage.NOTIFICATIONS -> {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
                    Settings.shared.updateNotifications = true
                    nextPage()
                } else {
                    notificationsLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }

            OnboardingPage.FINISH -> {
                complete(TvOnboardingDestination.HOME)
            }

            else -> {
                nextPage()
            }
        }
    }

    private fun onSecondary(page: OnboardingPage) {
        when (page) {
            OnboardingPage.MIGRATION -> {
                viewModel.update { copy(startingFresh = true, error = null) }
                migration.clearResult()
                viewLifecycleOwner.lifecycleScope.launch { migration.startFresh() }
            }

            OnboardingPage.CRASH_REPORTS -> {
                viewModel.update { copy(sendCrashReports = false) }
                nextPage()
            }

            OnboardingPage.NOTIFICATIONS -> {
                Settings.shared.updateNotifications = false
                nextPage()
            }

            OnboardingPage.FINISH -> {
                complete(TvOnboardingDestination.LOGIN)
            }

            else -> {}
        }
    }

    @StringRes
    private fun titleRes(page: OnboardingPage): Int =
        when (page) {
            OnboardingPage.WELCOME -> R.string.side_menu_welcome
            OnboardingPage.MIGRATION -> R.string.onboarding_migration_title
            OnboardingPage.MIGRATION_COMPLETE -> R.string.onboarding_migration_complete_title
            OnboardingPage.CRASH_REPORTS -> R.string.onboarding_crash_reports_title
            OnboardingPage.NOTIFICATIONS -> R.string.onboarding_notifications_title
            OnboardingPage.FINISH -> R.string.onboarding_finish_title
            OnboardingPage.LANGUAGE_LYRICS -> R.string.settings_localization
            OnboardingPage.PLAYBACK -> R.string.settings_playback
        }

    @StringRes
    private fun descriptionRes(page: OnboardingPage): Int =
        when (page) {
            OnboardingPage.WELCOME -> R.string.onboarding_welcome_description
            OnboardingPage.MIGRATION -> R.string.onboarding_migration_description
            OnboardingPage.MIGRATION_COMPLETE -> R.string.onboarding_migration_complete_description
            OnboardingPage.CRASH_REPORTS -> R.string.onboarding_crash_reports_description
            OnboardingPage.NOTIFICATIONS -> R.string.onboarding_notifications_description
            OnboardingPage.FINISH -> R.string.onboarding_finish_description
            OnboardingPage.LANGUAGE_LYRICS -> R.string.onboarding_language_lyrics_description
            OnboardingPage.PLAYBACK -> R.string.onboarding_playback_description
        }

    @StringRes
    private fun primaryLabel(page: OnboardingPage): Int =
        when (page) {
            OnboardingPage.WELCOME -> R.string.onboarding_begin_setup
            OnboardingPage.MIGRATION -> R.string.onboarding_migrate_library
            OnboardingPage.CRASH_REPORTS, OnboardingPage.NOTIFICATIONS -> R.string.yes
            OnboardingPage.FINISH -> R.string.finish
            else -> R.string.continue_action
        }

    @StringRes
    private fun secondaryLabel(
        page: OnboardingPage,
        recovering: Boolean,
    ): Int? =
        when (page) {
            OnboardingPage.MIGRATION -> if (recovering) R.string.onboarding_continue_without_migration else null
            OnboardingPage.CRASH_REPORTS, OnboardingPage.NOTIFICATIONS -> R.string.no
            OnboardingPage.FINISH -> R.string.action_login
            else -> null
        }

    private fun savedAccounts(): List<String> {
        val settings = Settings.shared
        return buildList {
            if (settings.accountName.isNotBlank() || settings.accountEmail.isNotBlank() || settings.accountThumbnail.isNotBlank()) {
                add(getString(R.string.brand_google) + " · " + settings.accountName.ifBlank { settings.accountEmail })
            }
            if (settings.lastFmUsername.isNotBlank() || settings.lastFmSession.isNotBlank()) {
                add(getString(R.string.brand_lastfm) + " · " + settings.lastFmUsername.ifBlank { getString(R.string.brand_lastfm) })
            }
            if (settings.discordName.isNotBlank() || settings.discordUsername.isNotBlank() || settings.discordAvatar.isNotBlank()) {
                add(getString(R.string.brand_discord) + " · " + settings.discordName.ifBlank { settings.discordUsername })
            }
        }
    }
}
