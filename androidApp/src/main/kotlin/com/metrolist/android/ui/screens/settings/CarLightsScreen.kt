@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package com.metrolist.android.ui.screens.settings

import android.bluetooth.BluetoothAdapter
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.metrolist.android.carlights.CarLights
import com.metrolist.android.carlights.CarLightsController
import com.metrolist.android.carlights.CarLightsLink
import com.metrolist.android.utils.launchSafely
import com.metrolist.android.utils.startActivitySafely
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.car_lights_auto_connect
import com.metrolist.shared.generated.resources.car_lights_auto_connect_description
import com.metrolist.shared.generated.resources.car_lights_auto_connect_description_legacy
import com.metrolist.shared.generated.resources.car_lights_bluetooth_off
import com.metrolist.shared.generated.resources.car_lights_device_details
import com.metrolist.shared.generated.resources.car_lights_device_section
import com.metrolist.shared.generated.resources.car_lights_disconnect
import com.metrolist.shared.generated.resources.car_lights_enable
import com.metrolist.shared.generated.resources.car_lights_enable_description
import com.metrolist.shared.generated.resources.car_lights_forget
import com.metrolist.shared.generated.resources.car_lights_forget_description
import com.metrolist.shared.generated.resources.car_lights_grant_permission
import com.metrolist.shared.generated.resources.car_lights_location_off
import com.metrolist.shared.generated.resources.car_lights_no_devices
import com.metrolist.shared.generated.resources.car_lights_permission_needed
import com.metrolist.shared.generated.resources.car_lights_role_off
import com.metrolist.shared.generated.resources.car_lights_role_primary
import com.metrolist.shared.generated.resources.car_lights_role_secondary
import com.metrolist.shared.generated.resources.car_lights_role_tertiary
import com.metrolist.shared.generated.resources.car_lights_roles_section
import com.metrolist.shared.generated.resources.car_lights_search
import com.metrolist.shared.generated.resources.car_lights_search_description
import com.metrolist.shared.generated.resources.car_lights_searching
import com.metrolist.shared.generated.resources.car_lights_send_now
import com.metrolist.shared.generated.resources.car_lights_send_now_description
import com.metrolist.shared.generated.resources.car_lights_status_connected
import com.metrolist.shared.generated.resources.car_lights_status_connecting
import com.metrolist.shared.generated.resources.car_lights_status_off
import com.metrolist.shared.generated.resources.car_lights_status_waiting
import com.metrolist.shared.generated.resources.car_lights_turn_on_bluetooth
import com.metrolist.shared.generated.resources.car_lights_turn_on_location
import com.metrolist.shared.generated.resources.car_lights_vivid
import com.metrolist.shared.generated.resources.car_lights_vivid_description
import com.metrolist.shared.generated.resources.car_lights_zone_all
import com.metrolist.shared.generated.resources.car_lights_zone_central
import com.metrolist.shared.generated.resources.car_lights_zone_doors
import com.metrolist.shared.generated.resources.car_lights_zone_rear
import com.metrolist.shared.generated.resources.car_lights_zones_section
import com.metrolist.shared.generated.resources.shortcut_open_settings
import com.metrolist.shared.settings.CarLightRole
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.settings.SettingsChoice
import com.metrolist.shared.ui.settings.SettingsGroupRegistration
import com.metrolist.shared.ui.settings.buildSettingsGroups
import org.jetbrains.compose.resources.stringResource
import android.provider.Settings as AndroidSettings

@Composable
fun carLightsSettings(): List<SettingsGroupRegistration> {
    val context = LocalContext.current
    val activity = LocalActivity.current
    val settings = Settings.shared
    val controller = CarLights.controller
    val link = controller.link.collectAsState().value
    val discovering = controller.discovering.collectAsState().value
    val discovered = controller.discovered.collectAsState().value
    val bluetoothOn = controller.bluetoothOn.collectAsState().value
    val locationOn = controller.locationOn.collectAsState().value
    val hasZones = controller.hasZones.collectAsState().value
    val connectedName = controller.connectedName.collectAsState().value
    var permissionGranted by remember { mutableStateOf(controller.hasPermissions()) }
    var permissionBlocked by rememberSaveable { mutableStateOf(false) }
    var hasSearched by remember { mutableStateOf(false) }

    LaunchedEffect(discovering) { if (discovering) hasSearched = true }
    LifecycleResumeEffect(controller) {
        permissionGranted = controller.hasPermissions()
        if (permissionGranted) permissionBlocked = false
        controller.refresh()
        onPauseOrDispose { }
    }

    val permissionLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { grants ->
            permissionGranted = controller.hasPermissions()
            permissionBlocked =
                !permissionGranted &&
                grants.any { (permission, granted) ->
                    !granted && activity?.shouldShowRequestPermissionRationale(permission) == false
                }
            controller.refresh()
        }
    val enableBluetoothLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            controller.refresh()
        }

    fun requestPermissions() {
        if (permissionBlocked) {
            context.startActivitySafely(
                Intent(AndroidSettings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
            )
        } else {
            permissionLauncher.launch(CarLightsController.requiredPermissions().toTypedArray())
        }
    }

    val enabled = settings.carLightsEnabled
    val autoConnect = settings.carLightsAutoConnect
    val centralRole = settings.carLightsCentralRole
    val doorsRole = settings.carLightsDoorsRole
    val rearRole = settings.carLightsRearRole
    val vivid = settings.carLightsVivid
    val savedAddress = settings.carLightsDeviceAddress
    val savedName = settings.carLightsDeviceName.ifEmpty { savedAddress }
    val deviceLabel = connectedName ?: savedName

    val statusText =
        when (link) {
            CarLightsLink.CONNECTED -> stringResource(Res.string.car_lights_status_connected, deviceLabel)
            CarLightsLink.CONNECTING -> stringResource(Res.string.car_lights_status_connecting, deviceLabel)
            CarLightsLink.WAITING -> stringResource(Res.string.car_lights_status_waiting, deviceLabel)
            CarLightsLink.IDLE -> stringResource(Res.string.car_lights_status_off)
        }

    // Read changing state before building rows so updates rebuild the owning registry.
    val hasPermission = permissionGranted
    val permissionTitle =
        stringResource(if (permissionBlocked) Res.string.shortcut_open_settings else Res.string.car_lights_grant_permission)
    val noDevicesFound = hasSearched && !discovering && discovered.isEmpty()

    return buildSettingsGroups {
        group("carLightsMaster", "") {
            mainSwitch(
                id = "carLightsEnabled",
                title = stringResource(Res.string.car_lights_enable),
                description = stringResource(Res.string.car_lights_enable_description),
                checked = enabled,
            ) { value ->
                settings.carLightsEnabled = value
                if (value && !controller.hasPermissions()) requestPermissions()
            }
        }
        group(
            id = "carLightsDevice",
            title = stringResource(Res.string.car_lights_device_section),
            description = statusText,
            enabled = enabled,
        ) {
            if (!hasPermission) {
                action(
                    id = "carLightsPermission",
                    title = permissionTitle,
                    description = stringResource(Res.string.car_lights_permission_needed),
                    onClick = ::requestPermissions,
                )
            } else if (!bluetoothOn) {
                action(
                    id = "carLightsBluetooth",
                    title = stringResource(Res.string.car_lights_turn_on_bluetooth),
                    description = stringResource(Res.string.car_lights_bluetooth_off),
                    onClick = { enableBluetoothLauncher.launchSafely(context, Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE)) },
                )
            } else if (!locationOn) {
                action(
                    id = "carLightsLocation",
                    title = stringResource(Res.string.car_lights_turn_on_location),
                    description = stringResource(Res.string.car_lights_location_off),
                    onClick = {
                        enableBluetoothLauncher.launchSafely(
                            context,
                            Intent(AndroidSettings.ACTION_LOCATION_SOURCE_SETTINGS),
                        )
                    },
                )
            }
            switch(
                id = "carLightsAutoConnect",
                title = stringResource(Res.string.car_lights_auto_connect),
                description =
                    stringResource(
                        if (Build.VERSION.SDK_INT in Build.VERSION_CODES.Q..Build.VERSION_CODES.R) {
                            Res.string.car_lights_auto_connect_description_legacy
                        } else {
                            Res.string.car_lights_auto_connect_description
                        },
                    ),
                checked = autoConnect,
            ) { settings.carLightsAutoConnect = it }
            if (savedAddress.isNotEmpty()) {
                if (link == CarLightsLink.CONNECTED) {
                    action(
                        id = "carLightsDisconnect",
                        title = stringResource(Res.string.car_lights_disconnect),
                        description = deviceLabel,
                        onClick = controller::disconnect,
                    )
                }
                action(
                    id = "carLightsForget",
                    title = stringResource(Res.string.car_lights_forget),
                    description = stringResource(Res.string.car_lights_forget_description, savedName),
                    onClick = {
                        controller.forget {
                            settings.carLightsDeviceAddress = ""
                            settings.carLightsDeviceName = ""
                        }
                    },
                )
            }
            action(
                id = "carLightsSearch",
                title = stringResource(if (discovering) Res.string.car_lights_searching else Res.string.car_lights_search),
                description = stringResource(Res.string.car_lights_search_description),
                enabled = !discovering,
                onClick = {
                    if (!controller.hasPermissions()) {
                        requestPermissions()
                    } else {
                        controller.startDiscovery()
                    }
                },
            )
            discovered.forEach { device ->
                action(
                    id = "carLightsDevice:${device.address}",
                    title = device.name.ifEmpty { device.address },
                    description = stringResource(Res.string.car_lights_device_details, device.address, device.rssi),
                    enabled = device.address != savedAddress || link != CarLightsLink.CONNECTED,
                    onClick = { controller.connect(device) },
                )
            }
            if (noDevicesFound) {
                custom("carLightsNoDevices", stringResource(Res.string.car_lights_no_devices)) {
                    Text(
                        text = stringResource(Res.string.car_lights_no_devices),
                        modifier = Modifier.padding(16.dp),
                        style = MaterialTheme.typography.bodyLarge,
                    )
                }
            }
        }

        val zoneChoices =
            listOf(CarLightRole.PRIMARY, CarLightRole.SECONDARY, CarLightRole.TERTIARY, CarLightRole.OFF)
                .map { SettingsChoice(it.name, roleLabel(it)) }
        group(
            id = "carLightsColors",
            title = stringResource(if (hasZones) Res.string.car_lights_zones_section else Res.string.car_lights_roles_section),
            enabled = enabled,
        ) {
            choice(
                id = "carLightsCentralRole",
                title = stringResource(if (hasZones) Res.string.car_lights_zone_central else Res.string.car_lights_zone_all),
                valueLabel = roleLabel(centralRole),
                choices = zoneChoices,
                selectedChoiceId = centralRole.name,
            ) { settings.carLightsCentralRole = CarLightRole.valueOf(it) }
            if (hasZones) {
                choice(
                    id = "carLightsDoorsRole",
                    title = stringResource(Res.string.car_lights_zone_doors),
                    valueLabel = roleLabel(doorsRole),
                    choices = zoneChoices,
                    selectedChoiceId = doorsRole.name,
                ) { settings.carLightsDoorsRole = CarLightRole.valueOf(it) }
                choice(
                    id = "carLightsRearRole",
                    title = stringResource(Res.string.car_lights_zone_rear),
                    valueLabel = roleLabel(rearRole),
                    choices = zoneChoices,
                    selectedChoiceId = rearRole.name,
                ) { settings.carLightsRearRole = CarLightRole.valueOf(it) }
            }
            switch(
                id = "carLightsVivid",
                title = stringResource(Res.string.car_lights_vivid),
                description = stringResource(Res.string.car_lights_vivid_description),
                checked = vivid,
            ) { settings.carLightsVivid = it }
            action(
                id = "carLightsSendNow",
                title = stringResource(Res.string.car_lights_send_now),
                description = stringResource(Res.string.car_lights_send_now_description),
                enabled = link == CarLightsLink.CONNECTED,
                onClick = CarLights::resend,
            )
        }
    }
}

@Composable
private fun roleLabel(role: CarLightRole): String =
    stringResource(
        when (role) {
            CarLightRole.PRIMARY -> Res.string.car_lights_role_primary
            CarLightRole.SECONDARY -> Res.string.car_lights_role_secondary
            CarLightRole.TERTIARY -> Res.string.car_lights_role_tertiary
            CarLightRole.OFF -> Res.string.car_lights_role_off
        },
    )
