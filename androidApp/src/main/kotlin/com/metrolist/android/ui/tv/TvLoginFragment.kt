package com.metrolist.android.ui.tv

import android.content.Intent
import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.Fragment
import com.metrolist.android.ui.screens.LoginScreen
import com.metrolist.android.ui.theme.MetrolistTheme
import com.metrolist.shared.state.SongLikeState
import com.metrolist.shared.ui.LocalIsTv
import com.metrolist.shared.ui.TokenLoginScreen

/**
 * Hosts the phone's WebView sign-in ([LoginScreen]) and token sign-in ([TokenLoginScreen]) unchanged, with
 * [LocalIsTv] set so the login screen uses its TV warning and focus handling. Google's sign-in pages cannot
 * always be driven by a D-pad; the warning dialog says so and offers token login instead.
 */
class TvLoginFragment : Fragment() {
    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View =
        ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            setContent {
                CompositionLocalProvider(LocalIsTv provides true) {
                    MetrolistTheme {
                        var tokenLogin by rememberSaveable { mutableStateOf(false) }
                        if (tokenLogin) {
                            TokenLoginScreen(
                                onNavigateBack = { tokenLogin = false },
                                onCredentialsSaved = {
                                    SongLikeState.refreshLikesFromRemoteAsync()
                                    restartTv()
                                },
                            )
                        } else {
                            LoginScreen(
                                onNavigateBack = { (requireActivity() as TvActivity).closeOverlay() },
                                onNavigateToTokenLogin = { tokenLogin = true },
                                onLoginCompleted = ::restartTv,
                            )
                        }
                    }
                }
            }
        }

    /** Starts the TV host in a fresh task, as the phone login does with the launcher, so every screen reads the new account. */
    private fun restartTv() {
        val activity = requireActivity()
        activity.startActivity(
            Intent(activity, TvActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK),
        )
        activity.finish()
    }
}
