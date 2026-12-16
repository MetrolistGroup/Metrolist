package com.metrolist.android.ui.tv

import android.os.Bundle
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.compose.runtime.snapshots.ObserverHandle
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.FragmentManager
import androidx.fragment.app.commit
import androidx.lifecycle.lifecycleScope
import com.metrolist.android.R
import com.metrolist.android.locale.AppLocale
import com.metrolist.android.playback.PlayerConnection
import com.metrolist.shared.auth.AuthManager
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTube
import com.metrolist.shared.state.applyContentRegion
import kotlinx.coroutines.launch
import org.koin.android.ext.android.get

/**
 * Host for the view-based Android TV interface. It shows [TvTopTabStrip] above a fragment container.
 * Detail screens are pushed on the fragment back stack with [open], and Back pops them. With nothing
 * pushed, Back moves focus from the content to the strip, and Back on the strip leaves the app.
 */
class TvActivity :
    FragmentActivity(),
    TvNavigator {
    private lateinit var tabStrip: TvTopTabStrip
    private lateinit var snapshotNotifications: ObserverHandle

    /** The view that had focus when each pushed screen opened, innermost last. */
    private val focusOrigins = ArrayDeque<View?>()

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
        snapshotNotifications = startTvSnapshotNotifications(lifecycleScope)
        get<PlayerConnection>().ensureConnected()
        setContentView(R.layout.tv_activity)
        tabStrip = findViewById(R.id.tv_tab_strip)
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
                        closeDetail()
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

    override fun onDestroy() {
        snapshotNotifications.dispose()
        super.onDestroy()
    }

    override fun open(target: TvDetailTarget) {
        val top = supportFragmentManager.findFragmentById(R.id.tv_content)
        focusOrigins.addLast(currentFocus)
        supportFragmentManager.commit {
            setReorderingAllowed(true)
            // Hiding keeps the screen underneath, with its scroll position and data, for Back.
            top?.let(::hide)
            add(R.id.tv_content, target.createFragment())
            addToBackStack(null)
        }
    }

    private fun closeDetail() {
        supportFragmentManager.popBackStackImmediate()
        val origin = focusOrigins.removeLastOrNull()
        val content = findViewById<View>(R.id.tv_content)
        content.post {
            // The origin can be recycled while the screen was hidden, so fall back to the first focusable view.
            if (origin == null || !origin.isAttachedToWindow || !origin.requestFocus()) content.requestFocus()
        }
    }

    private fun show(destination: TvDestination) {
        tabStrip.selectedDestination = destination
        val factory = screens[destination]
        focusOrigins.clear()
        supportFragmentManager.popBackStack(null, FragmentManager.POP_BACK_STACK_INCLUSIVE)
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
