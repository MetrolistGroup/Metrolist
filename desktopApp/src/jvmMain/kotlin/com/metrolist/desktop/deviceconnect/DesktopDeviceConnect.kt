package com.metrolist.desktop.deviceconnect

import com.metrolist.shared.db.MusicDatabase
import com.metrolist.shared.deviceconnect.DeviceConnectDeviceType
import com.metrolist.shared.deviceconnect.DeviceConnectManager
import com.metrolist.shared.settings.Settings
import org.koin.mp.KoinPlatform

object DesktopDeviceConnect {
    val manager =
        DeviceConnectManager(localDeviceType = DeviceConnectDeviceType.DESKTOP).apply {
            attachPersonalLibraryDatabase { KoinPlatform.getKoinOrNull()?.getOrNull<MusicDatabase>() }
            attachHistorySyncEnabled { Settings.shared.deviceConnectHistorySyncEnabled }
        }
}
