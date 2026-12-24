package com.metrolist.android.car

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.car.app.CarAppService
import androidx.car.app.Screen
import androidx.car.app.ScreenManager
import androidx.car.app.Session
import androidx.car.app.validation.HostValidator
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.metrolist.android.BuildConfig
import com.metrolist.android.R
import com.metrolist.android.playback.AutomotiveMediaIds
import androidx.car.app.R as CarAppR

internal const val ACTION_SHOW_MEDIA_PLAYBACK = "androidx.car.app.media.action.SHOW_MEDIA_PLAYBACK"

// Android Auto builds its templated media UI from this service; the media browser in MusicService stays the fallback.
class MetrolistCarAppService : CarAppService() {
    override fun createHostValidator(): HostValidator =
        if (BuildConfig.DEBUG) {
            HostValidator.ALLOW_ALL_HOSTS_VALIDATOR
        } else {
            HostValidator
                .Builder(applicationContext)
                .addAllowedHosts(CarAppR.array.hosts_allowlist_sample)
                // AARE's official release signing certificate (https://github.com/prototux/AARE#install)
                .addAllowedHost(
                    "net.prototux.aare",
                    "63ef0de1db2c09bb7fb25ce7ea4adc3538af423b885278b59df2889c7f18286f",
                ).build()
        }

    override fun onCreateSession(): Session = MetrolistCarSession()
}

private class MetrolistCarSession : Session() {
    private lateinit var media: CarMediaConnection

    init {
        // The host can create the session for the media card without showing a screen, so playback connects at creation.
        lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onCreate(owner: LifecycleOwner) {
                    media = CarMediaConnection(carContext, lifecycle).also(CarMediaConnection::start)
                }
            },
        )
    }

    override fun onCreateScreen(intent: Intent): Screen {
        val home = CarBrowseScreen(carContext, media, AutomotiveMediaIds.ROOT, carContext.getString(R.string.app_name))
        if (intent.action != ACTION_SHOW_MEDIA_PLAYBACK) return home
        carContext.getCarService(ScreenManager::class.java).push(home)
        return CarNowPlayingScreen(carContext, media)
    }

    override fun onNewIntent(intent: Intent) {
        if (intent.action != ACTION_SHOW_MEDIA_PLAYBACK) return
        val screens = carContext.getCarService(ScreenManager::class.java)
        if (screens.top !is CarNowPlayingScreen) screens.pushWithinLimit(CarNowPlayingScreen(carContext, media))
    }
}

private fun carAppComponent(context: Context) = ComponentName(context, MetrolistCarAppService::class.java)

internal fun isCarTemplatesEnabled(context: Context): Boolean =
    context.packageManager.getComponentEnabledSetting(carAppComponent(context)) !=
        PackageManager.COMPONENT_ENABLED_STATE_DISABLED

internal fun setCarTemplatesEnabled(
    context: Context,
    enabled: Boolean,
) {
    context.packageManager.setComponentEnabledSetting(
        carAppComponent(context),
        if (enabled) PackageManager.COMPONENT_ENABLED_STATE_DEFAULT else PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
        PackageManager.DONT_KILL_APP,
    )
}
