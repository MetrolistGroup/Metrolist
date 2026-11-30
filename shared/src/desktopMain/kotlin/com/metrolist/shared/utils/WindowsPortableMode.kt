/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.shared.utils

import java.io.File

object WindowsPortableMode {
    const val PORTABLE_MARKER_FILE = "portable.txt"
    internal const val ALT_PORTABLE_MARKER_FILE = "portable"
    internal const val DATA_DIR_NAME = "data"
    internal const val PORTABLE_PROPERTY = "metrolist.portable"
    internal const val PORTABLE_DIR_PROPERTY = "metrolist.portable.dir"

    data class PortablePaths(
        val appDirectory: File,
        val dataRoot: File,
        val configHome: File,
        val dataHome: File,
        val stateHome: File,
        val cacheHome: File,
        val localAppData: File,
        val javacppCacheDir: File,
        val cdsCacheDir: File,
    )

    fun current(): PortablePaths? =
        resolve(
            osName = System.getProperty("os.name").orEmpty(),
            portableProperty = System.getProperty(PORTABLE_PROPERTY),
            portableDirProperty = System.getProperty(PORTABLE_DIR_PROPERTY),
            jpackageAppPath = System.getProperty("jpackage.app-path"),
            processCommand = ProcessHandle.current().info().command().orElse(null),
            workingDirectory = System.getProperty("user.dir")?.takeIf(String::isNotBlank)?.let(::File),
        )

    fun isActive(): Boolean = current() != null

    internal fun resolve(
        osName: String,
        portableProperty: String?,
        portableDirProperty: String?,
        jpackageAppPath: String?,
        processCommand: String?,
        workingDirectory: File?,
    ): PortablePaths? {
        if (!osName.contains("win", ignoreCase = true)) return null
        val explicitFlag = portableProperty?.trim()?.takeIf(String::isNotEmpty)?.toBooleanStrictOrNull()
        if (explicitFlag == false) return null

        val appDirectory =
            resolveAppDirectory(
                portableDirProperty = portableDirProperty,
                jpackageAppPath = jpackageAppPath,
                processCommand = processCommand,
                workingDirectory = if (explicitFlag == true) workingDirectory else null,
            ) ?: return null

        val hasMarker =
            File(appDirectory, PORTABLE_MARKER_FILE).isFile ||
                File(appDirectory, ALT_PORTABLE_MARKER_FILE).isFile
        val enabled = explicitFlag == true || !portableDirProperty.isNullOrBlank() || hasMarker
        if (!enabled) return null

        val normalizedAppDir = appDirectory.toPath().toAbsolutePath().normalize().toFile()
        val dataRoot = File(normalizedAppDir, DATA_DIR_NAME)
        val cacheHome = File(dataRoot, "cache")
        return PortablePaths(
            appDirectory = normalizedAppDir,
            dataRoot = dataRoot,
            configHome = File(dataRoot, "config"),
            dataHome = File(dataRoot, "data"),
            stateHome = File(dataRoot, "state"),
            cacheHome = cacheHome,
            localAppData = File(dataRoot, "local"),
            javacppCacheDir = File(cacheHome, "javacpp"),
            cdsCacheDir = File(cacheHome, "cds"),
        )
    }

    private fun resolveAppDirectory(
        portableDirProperty: String?,
        jpackageAppPath: String?,
        processCommand: String?,
        workingDirectory: File?,
    ): File? {
        portableDirProperty?.trim()?.takeIf(String::isNotEmpty)?.let { return File(it) }
        jpackageAppPath
            ?.trim()
            ?.takeIf(String::isNotEmpty)
            ?.let(::File)
            ?.parentFile
            ?.let { return it }
        processCommand
            ?.trim()
            ?.takeIf(String::isNotEmpty)
            ?.let(::File)
            ?.takeIf { exe ->
                exe.extension.equals("exe", ignoreCase = true) &&
                    exe.name.lowercase() !in setOf("java.exe", "javaw.exe")
            }?.parentFile
            ?.let { return it }
        return workingDirectory
    }
}
