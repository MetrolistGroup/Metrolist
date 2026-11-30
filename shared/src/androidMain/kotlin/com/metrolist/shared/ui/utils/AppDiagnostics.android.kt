package com.metrolist.shared.ui.utils

import android.os.Build
import com.metrolist.shared.crash.FileCrashStore
import com.metrolist.shared.youtube.playback.AndroidContextProvider
import java.io.File

internal actual fun diagnosticDeviceInfo(): DiagnosticDeviceInfo =
    DiagnosticDeviceInfo(
        platform = "Android",
        version = "${Build.VERSION.RELEASE} (${Build.ID})",
        device = Build.MODEL,
        crashes =
            runCatching {
                FileCrashStore(File(AndroidContextProvider.applicationContext.filesDir, "crashes")).list().size
            }.getOrNull(),
    )
