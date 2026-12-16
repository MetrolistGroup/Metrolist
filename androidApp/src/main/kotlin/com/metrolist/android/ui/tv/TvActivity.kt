package com.metrolist.android.ui.tv

import android.app.SearchManager
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.provider.MediaStore
import android.view.View
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.fragment.app.Fragment
import androidx.fragment.app.FragmentActivity
import androidx.fragment.app.commit
import androidx.lifecycle.lifecycleScope
import com.metrolist.android.App
import com.metrolist.android.MainActivity
import com.metrolist.android.R
import com.metrolist.android.deviceconnect.AndroidDeviceConnect
import com.metrolist.android.listentogether.AndroidListenTogetherManager
import com.metrolist.android.locale.AppLocale
import com.metrolist.android.onboarding.OnboardingManager
import com.metrolist.android.playback.PlayerConnection
import com.metrolist.android.playback.playbackAudioQuality
import com.metrolist.android.playback.prefetchIncomingAudio
import com.metrolist.android.playback.resolveIncomingPlaybackSong
import com.metrolist.android.playback.toAndroidContentHints
import com.metrolist.android.playback.voiceSearchRequest
import com.metrolist.android.ui.IncomingDestination
import com.metrolist.android.ui.playbackActive
import com.metrolist.android.ui.screens.settings.DiscordLoginFlow
import com.metrolist.android.ui.toIncomingDestination
import com.metrolist.android.update.AppUpdateManager
import com.metrolist.android.utils.CrashHandler
import com.metrolist.innertubex.extraction.TokenProvider
import com.metrolist.shared.auth.AuthManager
import com.metrolist.shared.model.SongItem
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.state.GlobalYouTube
import com.metrolist.shared.state.GlobalYouTubeRepository
import com.metrolist.shared.state.applyContentRegion
import com.metrolist.shared.youtube.playback.AndroidTokenProvider
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore
import com.metrolist.shared.youtube.playback.StreamResolver
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.launch
import org.koin.android.ext.android.get

/**
 * Host for the view-based Android TV interface. It goes through the same startup gate, crash-recovery
 * handoff, backup-restore wait, locale wrapping, incoming-intent handling and onboarding as
 * [MainActivity]. Once those finish it shows [TvTopTabStrip] above a fragment container. Back moves focus
 * from the content to the strip, and Back on the strip leaves the app.
 */
class TvActivity : FragmentActivity() {
    private lateinit var tabStrip: TvTopTabStrip
    private lateinit var overlay: View
    private lateinit var main: View

    private var incomingIntent: Intent? = null
    private var incomingPlaybackSong: Deferred<SongItem>? = null
    private var savedDestination: String? = null
    private var mainStarted = false
    private var updatePrompts: TvUpdatePrompts? = null

    /** Screens registered by destination. A destination without an entry leaves the container empty. */
    private val screens: Map<TvDestination, () -> Fragment> =
        mapOf(
            TvDestination.Home to ::TvHomeFragment,
        )

    override fun attachBaseContext(newBase: Context) {
        val recovery = (newBase.applicationContext as App).recovery
        var context = newBase
        recovery.run { context = AppLocale.wrap(newBase) }
        super.attachBaseContext(context)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        val app = application as App
        val recovery = app.recovery
        // The activity creates every fragment itself after startup finishes. Dropping the framework's saved
        // fragment state stops it from recreating screens, and touching the database, before that point.
        super.onCreate(null)
        setContentView(R.layout.tv_startup)
        if (app.restoringBackup) {
            findViewById<TextView>(R.id.tv_startup_message).apply {
                setText(R.string.restore_in_progress)
                visibility = View.VISIBLE
            }
        }
        lifecycleScope.launch {
            recovery.report.collect { id -> if (id != null) showStartupRecovery() }
        }
        recovery.run { initializeActivity(savedInstanceState) }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) showStartupRecovery()
    }

    private fun showStartupRecovery() {
        val id = (application as App).recovery.claimReport(window.decorView.hasWindowFocus()) ?: return
        CrashHandler.launch(this, id, terminateAfterHandoff = true)
        finish()
    }

    private fun initializeActivity(savedInstanceState: Bundle?) {
        val app = application as App
        val waitingForRestore = app.restoringBackup

        @Suppress("DEPRECATION")
        val pendingIntent =
            if (savedInstanceState?.containsKey(KEY_INCOMING_INTENT) == true) {
                savedInstanceState.getParcelable<Intent>(KEY_INCOMING_INTENT)
            } else {
                intent
            }
        incomingIntent = pendingIntent
        setIntent(pendingIntent ?: Intent(this, TvActivity::class.java))
        savedDestination = savedInstanceState?.getString(KEY_DESTINATION)

        // Main.immediate can deadlock Compose resource loading inside the startup completion event loop.
        lifecycleScope.launch(Dispatchers.Main) {
            if (!awaitStartup()) return@launch
            app.recovery.run {
                if (waitingForRestore) {
                    recreate()
                    return@run
                }
                consumeDiscordCallback(intent)
                app.restoreDeviceConnectIfEnabled()
                prepareIncomingPlayback()
                showContent()
            }
        }
    }

    private fun showContent() {
        setContentView(R.layout.tv_activity)
        main = findViewById(R.id.tv_main)
        overlay = findViewById(R.id.tv_overlay)
        tabStrip = findViewById(R.id.tv_tab_strip)
        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    when {
                        overlay.visibility == View.VISIBLE -> closeOverlay()
                        tabStrip.hasFocus() -> finish()
                        else -> tabStrip.focusSelectedTab()
                    }
                }
            },
        )
        if ((application as App).onboardingManager.isComplete) {
            startMain()
        } else {
            showOverlay(TvOnboardingFragment())
        }
    }

    /** Called by [TvOnboardingFragment] after its last page. */
    internal fun onOnboardingComplete(
        sendCrashReports: Boolean,
        destination: TvOnboardingDestination,
    ) {
        (application as App).completeOnboarding(sendCrashReports)
        if (destination == TvOnboardingDestination.LOGIN) incomingIntent = Intent(MainActivity.ACTION_LOGIN)
        prepareIncomingPlayback()
        closeOverlay()
        startMain()
    }

    private fun startMain() {
        if (mainStarted) return
        mainStarted = true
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
        val playerConnection = get<PlayerConnection>()
        playerConnection.ensureConnected()

        tabStrip.setDestinations(TvDestination.entries)
        tabStrip.onDestinationSelected = ::show
        val initial =
            savedDestination?.let { name -> TvDestination.entries.firstOrNull { it.name == name } } ?: TvDestination.Home
        tabStrip.selectedDestination = initial
        show(initial)
        tabStrip.post { if (overlay.visibility != View.VISIBLE) tabStrip.focusSelectedTab() }

        updatePrompts = TvUpdatePrompts(this, playerConnection.playbackActive()).also(TvUpdatePrompts::start)
        lifecycleScope.launch { handleIncomingIntent(playerConnection) }
    }

    private fun prepareIncomingPlayback() {
        if (!(application as App).onboardingManager.isComplete) return
        val destination = incomingIntent?.toIncomingDestination() as? IncomingDestination.PlayVideo ?: return
        GlobalYouTube.applyContentRegion(
            contentCountry = Settings.shared.contentCountry,
            contentLanguage = Settings.shared.contentLanguage,
            systemLocale = AppLocale.systemLocale(this),
        )
        lifecycleScope.launch {
            (get<TokenProvider>() as? AndroidTokenProvider)?.prewarm()
        }
        get<PlayerConnection>().ensureConnected()
        incomingPlaybackSong =
            lifecycleScope.async(Dispatchers.IO) {
                val song =
                    resolveIncomingPlaybackSong(
                        videoId = destination.videoId,
                        fallbackArtist = getString(R.string.youtube_music),
                        loadMetadata = GlobalYouTubeRepository.instance::getSongMetadata,
                        loadPlayerInformation = GlobalYouTubeRepository.instance::getSongPlayerInformation,
                    )
                prefetchIncomingAudio(
                    song = song,
                    wantVideo = Settings.shared.videoViewerVisible,
                    canPlayLocally =
                        PlaybackNetworkStateStore.current.connected &&
                            !AndroidListenTogetherManager.isGuestPlaybackLocked && !AndroidDeviceConnect.manager.remote.isActive,
                ) { source ->
                    get<StreamResolver>().resolve(
                        source.id,
                        source.toAndroidContentHints(wantVideo = false),
                        playbackAudioQuality(),
                        sourceSong = source,
                    )
                }
                song
            }
    }

    /**
     * Handles the destinations that have a TV screen: playing a video or search, voice search, login and
     * update details. Other destinations, such as albums or settings, are dropped until TV has screens for them.
     */
    private suspend fun handleIncomingIntent(playerConnection: PlayerConnection) {
        val intent = incomingIntent ?: return
        incomingIntent = null
        setIntent(Intent(this, TvActivity::class.java))
        if (intent.action == MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) {
            playerConnection.playFromSearch(
                voiceSearchRequest(intent.getStringExtra(SearchManager.QUERY).orEmpty(), intent.extras),
            )
            return
        }
        when (val destination = intent.toIncomingDestination()) {
            IncomingDestination.Login -> {
                showOverlay(TvLoginFragment())
            }

            is IncomingDestination.Updates -> {
                destination.installError?.let { error -> AppUpdateManager.restoreInstallFailure(error, destination.attemptToken) }
                updatePrompts?.showCurrent()
            }

            is IncomingDestination.PlayVideo -> {
                val song =
                    incomingPlaybackSong?.await() ?: resolveIncomingPlaybackSong(
                        videoId = destination.videoId,
                        fallbackArtist = getString(R.string.youtube_music),
                        loadMetadata = GlobalYouTubeRepository.instance::getSongMetadata,
                        loadPlayerInformation = GlobalYouTubeRepository.instance::getSongPlayerInformation,
                    )
                playerConnection.playSong(song, "", startPositionMs = destination.startPositionMs)
            }

            else -> {}
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        incomingPlaybackSong?.cancel()
        incomingPlaybackSong = null
        setIntent(intent)
        incomingIntent = intent
        lifecycleScope.launch {
            if (!awaitStartup()) return@launch
            (application as App).recovery.run {
                consumeDiscordCallback(intent)
                if (mainStarted) {
                    prepareIncomingPlayback()
                    lifecycleScope.launch { handleIncomingIntent(get<PlayerConnection>()) }
                }
            }
        }
    }

    private suspend fun awaitStartup(): Boolean {
        val app = application as App
        if (app.recovery.isRecovering) return false
        return try {
            app.startup.await()
            !app.recovery.isRecovering
        } catch (error: Throwable) {
            if (error !is CancellationException) app.recovery.capture(error)
            false
        }
    }

    private fun consumeDiscordCallback(callback: Intent) {
        if (DiscordLoginFlow.handleCallback(callback) && intent === callback) {
            incomingIntent = null
            setIntent(Intent(this, TvActivity::class.java))
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putParcelable(KEY_INCOMING_INTENT, incomingIntent)
        if (::tabStrip.isInitialized) outState.putString(KEY_DESTINATION, tabStrip.selectedDestination?.name)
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

    private fun showOverlay(fragment: Fragment) {
        supportFragmentManager.commit { replace(R.id.tv_overlay, fragment) }
        main.visibility = View.GONE
        overlay.visibility = View.VISIBLE
    }

    /** Dismisses the full-screen flow and gives the tab strip focus back. */
    internal fun closeOverlay() {
        supportFragmentManager.findFragmentById(R.id.tv_overlay)?.let { supportFragmentManager.commit { remove(it) } }
        overlay.visibility = View.GONE
        main.visibility = View.VISIBLE
        if (mainStarted) tabStrip.post { tabStrip.focusSelectedTab() }
    }

    private companion object {
        const val KEY_DESTINATION = "tvDestination"
        const val KEY_INCOMING_INTENT = "incomingIntent"
    }
}
