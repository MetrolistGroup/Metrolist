/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.android.deviceconnect

import android.content.Context
import android.media.MediaRoute2Info
import android.media.MediaRouter2
import android.media.RouteDiscoveryPreference
import android.os.Build
import androidx.annotation.RequiresApi
import com.metrolist.shared.cast.castVolumePercent
import com.metrolist.shared.deviceconnect.DeviceConnectDeviceType
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import timber.log.Timber

/** The followed device as Android's media controls show it. [volume] is a percentage. */
internal data class DeviceConnectMediaRoute(
    val deviceId: String,
    val name: String,
    val type: DeviceConnectDeviceType,
    val volume: Int,
)

/**
 * Selects the followed Device Connect device as this app's media route.
 *
 * Android names the output device in its media controls only when the media session refers to a routing session, so
 * [DeviceConnectMediaRouteService] publishes the followed device as a route and this class transfers to it.
 */
@RequiresApi(Build.VERSION_CODES.R)
internal class DeviceConnectMediaRouter(
    context: Context,
    private val scope: CoroutineScope,
    private val volume: StateFlow<Float>,
) {
    private val router = MediaRouter2.getInstance(context)
    private val executor = context.mainExecutor
    private val remote = AndroidDeviceConnect.manager.remote
    private val _controllerId = MutableStateFlow<String?>(null)
    val controllerId: StateFlow<String?> = _controllerId.asStateFlow()

    private var controller: MediaRouter2.RoutingController? = null
    private var deviceId: String? = null
    private var transferRequested = false
    private var transferFailures = 0

    private val routeCallback =
        object : MediaRouter2.RouteCallback() {
            @Deprecated("Deprecated in Java")
            override fun onRoutesAdded(routes: List<MediaRoute2Info>) = requestTransfer()
        }

    private val transferCallback =
        object : MediaRouter2.TransferCallback() {
            override fun onTransfer(
                oldController: MediaRouter2.RoutingController,
                newController: MediaRouter2.RoutingController,
            ) {
                val leavesDevice = controller != null && oldController.id == controller?.id
                if (leavesDevice) {
                    setController(null)
                    oldController.release()
                }
                if (newController.id == router.systemController.id) {
                    if (leavesDevice) returnPlayback()
                } else if (deviceId != null && newController.selectedRoutes.any { it.deviceConnectId == deviceId }) {
                    setController(newController)
                } else {
                    // The followed device changed or left meanwhile, or the user picked a route that Metrolist cannot play to.
                    newController.release()
                    if (leavesDevice) selectDevice(deviceId)
                }
            }

            override fun onTransferFailure(requestedRoute: MediaRoute2Info) {
                Timber.w("Android rejected the Device Connect media route")
                val id = deviceId ?: return
                if (requestedRoute.deviceConnectId != id || ++transferFailures > MAX_TRANSFER_RETRIES) return
                scope.launch {
                    delay(TRANSFER_RETRY_DELAY_MS)
                    retryTransfer(id)
                }
            }

            override fun onStop(stoppedController: MediaRouter2.RoutingController) {
                if (stoppedController.id != controller?.id) return
                setController(null)
                remote.stopTarget()
            }
        }

    suspend fun followPlayback() {
        router.registerTransferCallback(executor, transferCallback)
        try {
            combine(remote.state, AndroidDeviceConnect.manager.state, volume) { sync, devices, volume ->
                val target = sync.targetId?.takeIf { it != devices.localDeviceId }
                devices.peers.firstOrNull { it.id == target }?.let {
                    DeviceConnectMediaRoute(it.id, it.name, it.deviceType, castVolumePercent(volume))
                }
            }.distinctUntilChanged().collect { route ->
                followedRoute.value = route
                if (route?.deviceId != deviceId) selectDevice(route?.deviceId)
            }
        } finally {
            followedRoute.value = null
            selectDevice(null)
            router.unregisterTransferCallback(transferCallback)
        }
    }

    private fun selectDevice(id: String?) {
        deviceId = id
        transferRequested = false
        transferFailures = 0
        val previous = controller
        setController(null)
        previous?.release()
        if (id == null) {
            router.unregisterRouteCallback(routeCallback)
        } else {
            // Live audio lists this phone in the output switcher, so the user can pull playback back from there.
            val features = listOf(DEVICE_CONNECT_ROUTE_FEATURE, MediaRoute2Info.FEATURE_LIVE_AUDIO)
            val preference = RouteDiscoveryPreference.Builder(features, false).build()
            router.registerRouteCallback(executor, routeCallback, preference)
            requestTransfer()
        }
    }

    private fun setController(value: MediaRouter2.RoutingController?) {
        controller = value
        _controllerId.value = value?.id
    }

    private fun requestTransfer() {
        val id = deviceId ?: return
        if (transferRequested) return
        val route = router.routes.firstOrNull { it.deviceConnectId == id } ?: return
        transferRequested = true
        router.transferTo(route)
    }

    private fun retryTransfer(id: String) {
        if (deviceId != id || controller != null) return
        transferRequested = false
        requestTransfer()
    }

    /** The user picked this phone in Android's output switcher. */
    private fun returnPlayback() {
        val target = deviceId ?: return
        remote.transferTo(AndroidDeviceConnect.manager.state.value.localDeviceId)
        scope.launch {
            val returned = withTimeoutOrNull(PLAYBACK_RETURN_TIMEOUT_MS) { remote.state.first { it.targetId != target } }
            // The device kept playback, so show it again.
            if (returned == null) retryTransfer(target)
        }
    }

    companion object {
        private val followedRoute = MutableStateFlow<DeviceConnectMediaRoute?>(null)

        /** Android creates [DeviceConnectMediaRouteService] itself, so it reads the route from here. */
        val publishedRoute: StateFlow<DeviceConnectMediaRoute?> = followedRoute.asStateFlow()
    }
}

internal const val DEVICE_CONNECT_ROUTE_FEATURE = "com.metrolist.android.deviceconnect.PLAYBACK"
internal const val EXTRA_DEVICE_CONNECT_ID = "device_connect_id"

// Longer than the Device Connect transfer timeout.
private const val PLAYBACK_RETURN_TIMEOUT_MS = 12_000L
private const val TRANSFER_RETRY_DELAY_MS = 2_000L
private const val MAX_TRANSFER_RETRIES = 2

@get:RequiresApi(Build.VERSION_CODES.R)
private val MediaRoute2Info.deviceConnectId: String? get() = extras?.getString(EXTRA_DEVICE_CONNECT_ID)
