package com.metrolist.shared

import com.metrolist.shared.settings.Settings
import com.metrolist.shared.utils.isCrashReportingAvailable
import com.metrolist.shared.youtube.playback.PlaybackNetworkStateStore

/** Sideloading changes bundle IDs and drops version suffixes, so neither identifies the release. */
fun iosSentryRelease(): String = "com.metrolist.ios@${BuildConfig.APP_VERSION}"

/** Swift cannot see [BuildConfig]. */
fun iosSentryDsn(): String = BuildConfig.SENTRY_DSN

fun iosCrashReportingAvailable(): Boolean = isCrashReportingAvailable()

/** The crash screen opens before [MetrolistPlatform.initialize], so crash reporting has to apply the saved mode itself. */
fun applyOfflineModeToIosCrashReports() = PlaybackNetworkStateStore.setOfflineMode(Settings.shared.offlineMode)

fun iosCrashReportsBlockedByOfflineMode(): Boolean = PlaybackNetworkStateStore.blocked.value
