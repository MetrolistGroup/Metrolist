package com.metrolist.shared.utils

import com.metrolist.shared.BuildConfig
import com.metrolist.shared.update.nightlyBuildCommit

fun isCrashReportingAvailable(appVersion: String = BuildConfig.APP_VERSION): Boolean = nightlyBuildCommit(appVersion) == null
