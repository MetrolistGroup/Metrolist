package com.metrolist.shared.ui.utils

import com.metrolist.shared.crash.FileCrashStore
import com.metrolist.shared.utils.XdgUtils
import java.io.File

internal actual suspend fun diagnosticDeviceInfo(): DiagnosticDeviceInfo =
    DiagnosticDeviceInfo(
        platform = System.getProperty("os.name"),
        version = System.getProperty("os.version"),
        device = System.getProperty("os.arch"),
        crashes = runCatching { FileCrashStore(File(XdgUtils.getXdgDataHome(), "metrolist/crashes")).count() }.getOrNull(),
    )
