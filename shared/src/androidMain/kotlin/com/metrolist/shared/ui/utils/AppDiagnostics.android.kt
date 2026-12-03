package com.metrolist.shared.ui.utils

import android.os.Build
import com.metrolist.shared.crash.FileCrashStore
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.diagnostics_android
import com.metrolist.shared.youtube.playback.AndroidContextProvider
import org.jetbrains.compose.resources.getString
import java.io.File

internal actual suspend fun diagnosticDeviceInfo(): DiagnosticDeviceInfo =
    DiagnosticDeviceInfo(
        platform = getString(Res.string.diagnostics_android),
        version = "${Build.VERSION.RELEASE} (${Build.ID})",
        device = Build.MODEL,
        crashes =
            runCatching {
                FileCrashStore(File(AndroidContextProvider.applicationContext.filesDir, "crashes")).count()
            }.getOrNull(),
    )
