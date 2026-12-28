/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.deviceconnect

import android.media.MediaRoute2Info
import android.media.MediaRoute2ProviderService
import android.media.RoutingSessionInfo
import android.os.Build
import android.os.Bundle
import androidx.annotation.RequiresApi
import com.metrolist.shared.deviceconnect.DcPlaybackAction
import com.metrolist.shared.deviceconnect.DcPlaybackCommand
import com.metrolist.shared.deviceconnect.DeviceConnectDeviceType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.UUID

/** Publishes the followed Device Connect device as a media route. See [DeviceConnectMediaRouter]. */
@RequiresApi(Build.VERSION_CODES.R)
class DeviceConnectMediaRouteService : MediaRoute2ProviderService() {
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())

    override fun onCreate() {
        super.onCreate()
        scope.launch {
            DeviceConnectMediaRouter.publishedRoute.collect { route ->
                notifyRoutes(listOfNotNull(route?.toMediaRoute()))
                if (route == null) return@collect
                allSessionInfo
                    .filter { route.deviceId in it.selectedRoutes }
                    .forEach { notifySessionUpdated(RoutingSessionInfo.Builder(it).setVolume(route.volume).build()) }
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    override fun onCreateSession(
        requestId: Long,
        packageName: String,
        routeId: String,
        sessionHints: Bundle?,
    ) {
        val route = DeviceConnectMediaRouter.publishedRoute.value
        when {
            packageName != this.packageName -> {
                notifyRequestFailed(requestId, REASON_REJECTED)
            }

            route?.deviceId != routeId -> {
                notifyRequestFailed(requestId, REASON_ROUTE_NOT_AVAILABLE)
            }

            else -> {
                notifySessionCreated(
                    requestId,
                    RoutingSessionInfo
                        .Builder(UUID.randomUUID().toString(), packageName)
                        .setName(route.name)
                        .addSelectedRoute(routeId)
                        .setVolumeHandling(MediaRoute2Info.PLAYBACK_VOLUME_VARIABLE)
                        .setVolumeMax(MAX_VOLUME)
                        .setVolume(route.volume)
                        .build(),
                )
            }
        }
    }

    override fun onReleaseSession(
        requestId: Long,
        sessionId: String,
    ) = notifySessionReleased(sessionId)

    override fun onSetRouteVolume(
        requestId: Long,
        routeId: String,
        volume: Int,
    ) = setVolume(requestId, volume)

    override fun onSetSessionVolume(
        requestId: Long,
        sessionId: String,
        volume: Int,
    ) = setVolume(requestId, volume)

    private fun setVolume(
        requestId: Long,
        volume: Int,
    ) {
        val command = DcPlaybackCommand(DcPlaybackAction.VOLUME, volume = volume.coerceIn(0, MAX_VOLUME) / MAX_VOLUME.toFloat())
        if (!AndroidDeviceConnect.intercept(command, requireActiveSession = true)) {
            notifyRequestFailed(requestId, REASON_ROUTE_NOT_AVAILABLE)
        }
    }

    override fun onSelectRoute(
        requestId: Long,
        sessionId: String,
        routeId: String,
    ) = notifyRequestFailed(requestId, REASON_INVALID_COMMAND)

    override fun onDeselectRoute(
        requestId: Long,
        sessionId: String,
        routeId: String,
    ) = notifyRequestFailed(requestId, REASON_INVALID_COMMAND)

    override fun onTransferToRoute(
        requestId: Long,
        sessionId: String,
        routeId: String,
    ) = notifyRequestFailed(requestId, REASON_INVALID_COMMAND)

    private fun DeviceConnectMediaRoute.toMediaRoute(): MediaRoute2Info =
        MediaRoute2Info
            .Builder(deviceId, name)
            .addFeature(DEVICE_CONNECT_ROUTE_FEATURE)
            .setConnectionState(MediaRoute2Info.CONNECTION_STATE_CONNECTED)
            .setVolumeHandling(MediaRoute2Info.PLAYBACK_VOLUME_VARIABLE)
            .setVolumeMax(MAX_VOLUME)
            .setVolume(volume)
            .setExtras(Bundle().apply { putString(EXTRA_DEVICE_CONNECT_ID, deviceId) })
            .apply { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) setType(type.toRouteType()) }
            .build()

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private fun DeviceConnectDeviceType.toRouteType(): Int =
        when (this) {
            DeviceConnectDeviceType.ANDROID_PHONE, DeviceConnectDeviceType.IOS -> MediaRoute2Info.TYPE_REMOTE_SMARTPHONE
            DeviceConnectDeviceType.DESKTOP -> MediaRoute2Info.TYPE_REMOTE_COMPUTER
            DeviceConnectDeviceType.ANDROID_AUTO -> MediaRoute2Info.TYPE_REMOTE_CAR
            DeviceConnectDeviceType.WEAR_OS -> MediaRoute2Info.TYPE_REMOTE_SMARTWATCH
            DeviceConnectDeviceType.UNKNOWN -> MediaRoute2Info.TYPE_UNKNOWN
        }

    private companion object {
        const val MAX_VOLUME = 100
    }
}
