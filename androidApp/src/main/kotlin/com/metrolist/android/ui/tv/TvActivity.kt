package com.metrolist.android.ui.tv

import android.os.Bundle
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup
import androidx.activity.OnBackPressedCallback
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentManager
import androidx.fragment.app.commit
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.metrolist.android.R
import com.metrolist.android.locale.AppLocale
import com.metrolist.android.playback.PlayerConnection
import com.metrolist.shared.auth.AuthManager
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTube
import com.metrolist.shared.state.applyContentRegion
import com.metrolist.shared.viewmodels.PlayerViewModel
import kotlinx.coroutines.launch
import org.koin.android.ext.android.get
import org.koin.android.ext.android.inject

/**
 * Host for the view-based Android TV interface. It shows [TvTopTabStrip] above a fragment container
 * and a now-playing bar. Back moves focus from the content to the strip, and Back on the strip leaves
 * the app.
 *
 * The player and queue are pushed onto a full-screen overlay that covers the tabs. While it is open
 * the tabs and content cannot take focus, and closing it returns focus to the item that opened it.
 * The overlay opens from the now-playing bar or the Info key. Media keys work everywhere.
 */
class TvActivity : FragmentActivity() {
    private lateinit var tabStrip: TvTopTabStrip
    private lateinit var main: View
    private lateinit var overlay: View
    private val playerViewModel: PlayerViewModel by inject()
    internal val seeker by lazy { TvSeeker(playerViewModel) }
    private val playbackKeys by lazy { TvPlaybackKeys(playerViewModel, seeker) }
    private var focusBeforeOverlay: View? = null

    /** Screens registered by destination. A destination without an entry leaves the container empty. */
    private val screens: Map<TvDestination, () -> Fragment> =
        mapOf(
            TvDestination.Home to ::TvHomeFragment,
        )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        GlobalYouTube.applyContentRegion(
            contentCountry = Settings.shared.contentCountry,
            contentLanguage = Settings.shared.contentLanguage,
            systemLocale = AppLocale.systemLocale(this),
        )
        lifecycleScope.launch {
            val authManager = AuthManager()
            authManager.restorePersistedSession()
            authManager.restoreSession()
        }
        get<PlayerConnection>().ensureConnected()
        setContentView(R.layout.tv_activity)
        main = findViewById(R.id.tv_main)
        overlay = findViewById(R.id.tv_overlay)
        tabStrip = findViewById(R.id.tv_tab_strip)
        val miniPlayer = TvMiniPlayer(findViewById(R.id.tv_mini_player), ::openPlayer)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) { playerViewModel.uiState.collect(miniPlayer::render) }
        }
        supportFragmentManager.addOnBackStackChangedListener(::syncOverlay)
        tabStrip.setDestinations(TvDestination.entries)
        tabStrip.onDestinationSelected = ::show
        val initial =
            savedInstanceState?.getString(KEY_DESTINATION)?.let { name -> TvDestination.entries.firstOrNull { it.name == name } }
                ?: TvDestination.Home
        tabStrip.selectedDestination = initial
        if (savedInstanceState == null) show(initial)
        tabStrip.post { tabStrip.focusSelectedTab() }

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    if (supportFragmentManager.backStackEntryCount > 0) {
                        supportFragmentManager.popBackStack()
                    } else if (tabStrip.hasFocus()) {
                        finish()
                    } else {
                        tabStrip.focusSelectedTab()
                    }
                }
            },
        )
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString(KEY_DESTINATION, tabStrip.selectedDestination?.name)
    }

    override fun onKeyDown(
        keyCode: Int,
        event: KeyEvent,
    ): Boolean {
        if (playbackKeys.onKeyDown(keyCode, event)) return true
        if (keyCode == KeyEvent.KEYCODE_INFO) {
            if (event.repeatCount == 0) openPlayer()
            return true
        }
        return super.onKeyDown(keyCode, event)
    }

    /** Opens the player over the content. Does nothing while it is open or when nothing is queued. */
    fun openPlayer() {
        if (supportFragmentManager.backStackEntryCount > 0 || playerViewModel.uiState.value.currentSong == null) return
        focusBeforeOverlay = currentFocus
        showOverlay(TvPlayerFragment())
    }

    fun openQueue() = showOverlay(TvQueueFragment())

    /** Closes the player and the queue. */
    fun closeOverlay() {
        supportFragmentManager.popBackStack(null, FragmentManager.POP_BACK_STACK_INCLUSIVE)
    }

    private fun showOverlay(fragment: Fragment) {
        supportFragmentManager.commit {
            replace(R.id.tv_overlay, fragment)
            addToBackStack(null)
        }
    }

    private fun syncOverlay() {
        val open = supportFragmentManager.backStackEntryCount > 0
        if (open == (overlay.visibility == View.VISIBLE)) return
        overlay.visibility = if (open) View.VISIBLE else View.GONE
        (main as ViewGroup).descendantFocusability = if (open) ViewGroup.FOCUS_BLOCK_DESCENDANTS else ViewGroup.FOCUS_AFTER_DESCENDANTS
        main.visibility = if (open) View.INVISIBLE else View.VISIBLE
        if (!open) {
            val previous = focusBeforeOverlay?.takeIf { it.isAttachedToWindow }
            focusBeforeOverlay = null
            if (previous?.requestFocus() != true) tabStrip.focusSelectedTab()
        }
    }

    private fun show(destination: TvDestination) {
        tabStrip.selectedDestination = destination
        val factory = screens[destination]
        supportFragmentManager.commit {
            val existing = supportFragmentManager.findFragmentById(R.id.tv_content)
            if (factory != null) {
                replace(R.id.tv_content, factory())
            } else if (existing != null) {
                remove(existing)
            }
        }
    }

    private companion object {
        const val KEY_DESTINATION = "tvDestination"
    }
}
