package com.metrolist.android.update

import java.io.File

/** The foss flavor has no updater, so it ships without the root and Shizuku shells. */
internal object PrivilegedInstaller {
    fun shizukuGranted(): Boolean = false

    suspend fun requestAccess(
        @Suppress("UNUSED_PARAMETER") method: UpdateInstallMethod,
    ): PrivilegedAccess = PrivilegedAccess.UNAVAILABLE

    @Suppress("UNUSED_PARAMETER")
    fun claimInstaller(
        method: UpdateInstallMethod,
        packageName: String,
    ): Boolean = false

    @Suppress("UNUSED_PARAMETER")
    fun install(
        method: UpdateInstallMethod,
        packageName: String,
        apk: File,
    ): Boolean = false
}
