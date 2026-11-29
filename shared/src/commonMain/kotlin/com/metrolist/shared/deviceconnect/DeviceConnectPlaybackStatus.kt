package com.metrolist.shared.deviceconnect

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.device_connect_device_type_and_model
import com.metrolist.shared.generated.resources.device_connect_device_type_android_auto
import com.metrolist.shared.generated.resources.device_connect_device_type_android_phone
import com.metrolist.shared.generated.resources.device_connect_device_type_desktop
import com.metrolist.shared.generated.resources.device_connect_device_type_ios
import com.metrolist.shared.generated.resources.device_connect_device_type_unknown
import com.metrolist.shared.generated.resources.device_connect_device_type_wear_os
import com.metrolist.shared.generated.resources.device_connect_sync_conflict
import com.metrolist.shared.generated.resources.device_connect_sync_stale_queue
import com.metrolist.shared.generated.resources.device_connect_sync_too_large
import com.metrolist.shared.generated.resources.device_connect_unshareable_queue
import com.metrolist.shared.generated.resources.listen_together_blocked_by_host
import com.metrolist.shared.generated.resources.listen_together_error
import com.metrolist.shared.generated.resources.unavailable
import org.jetbrains.compose.resources.stringResource

@Composable
fun deviceConnectDeviceMetadata(
    deviceType: DeviceConnectDeviceType,
    model: String = "",
): String {
    val type =
        stringResource(
            when (deviceType) {
                DeviceConnectDeviceType.ANDROID_PHONE -> Res.string.device_connect_device_type_android_phone
                DeviceConnectDeviceType.DESKTOP -> Res.string.device_connect_device_type_desktop
                DeviceConnectDeviceType.ANDROID_AUTO -> Res.string.device_connect_device_type_android_auto
                DeviceConnectDeviceType.WEAR_OS -> Res.string.device_connect_device_type_wear_os
                DeviceConnectDeviceType.IOS -> Res.string.device_connect_device_type_ios
                DeviceConnectDeviceType.UNKNOWN -> Res.string.device_connect_device_type_unknown
            },
        )
    return if (
        model.isBlank() ||
        deviceType == DeviceConnectDeviceType.DESKTOP ||
        model.equals(type, ignoreCase = true)
    ) {
        type
    } else {
        stringResource(Res.string.device_connect_device_type_and_model, type, model)
    }
}

@Composable
fun DeviceConnectPlaybackStatus(state: DcSyncState) {
    val resource =
        when (state.error) {
            DcSyncError.CONFLICT -> Res.string.device_connect_sync_conflict
            DcSyncError.UNSHAREABLE_QUEUE -> Res.string.device_connect_unshareable_queue
            DcSyncError.NOT_ALLOWED -> Res.string.listen_together_blocked_by_host
            DcSyncError.STALE_QUEUE -> Res.string.device_connect_sync_stale_queue
            DcSyncError.TOO_LARGE -> Res.string.device_connect_sync_too_large
            DcSyncError.UNAVAILABLE -> Res.string.unavailable
            DcSyncError.INVALID_MESSAGE -> Res.string.listen_together_error
            null -> if (state.sessionId != null && !state.playbackAvailable) Res.string.unavailable else return
        }
    Text(
        text = stringResource(resource),
        style = MaterialTheme.typography.bodySmall,
        color = if (state.error != null) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
    )
}
