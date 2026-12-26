package com.metrolist.shared

import com.metrolist.shared.settings.OfflineMode
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.utils.isCrashReportingAvailable
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore

/** Sideloading changes bundle IDs and drops version suffixes, so neither identifies the release. */
fun iosSentryRelease(): String = "com.metrolist.ios@${BuildConfig.APP_VERSION}"

fun iosCrashReportingAvailable(): Boolean = isCrashReportingAvailable()

/** After a crash the app starts without the network state, so the setting itself counts as well. */
fun iosCrashReportsBlockedByOfflineMode(): Boolean =
    PlaybackNetworkStateStore.blocked.value || Settings.shared.offlineMode == OfflineMode.NO_INTERNET
