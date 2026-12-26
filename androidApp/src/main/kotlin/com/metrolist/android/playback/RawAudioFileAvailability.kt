package com.metrolist.android.playback

import java.io.File

internal sealed interface RawAudioFileInfo {
    data class Regular(
        val size: Long,
    ) : RawAudioFileInfo

    data object Directory : RawAudioFileInfo

    data object Missing : RawAudioFileInfo

    data object Unknown : RawAudioFileInfo
}

internal enum class RawAudioAvailability { PRESENT, MISSING, TOO_SMALL, UNKNOWN }

/** A path is absent only once its storage is readable and an accessible parent confirms the missing entry. */
internal fun inspectRawAudioFile(
    file: File,
    privateRoots: List<File>,
    minimumBytes: Long,
    mounted: (File) -> Boolean,
    stat: (File) -> RawAudioFileInfo,
    canRead: (File) -> Boolean,
    canList: (File) -> Boolean,
): RawAudioAvailability {
    try {
        val canonical = file.canonicalFile
        val appPrivate = privateRoots.any { canonical.startsWith(it.canonicalFile) }

        fun available() = appPrivate || mounted(canonical)
        if (!available()) return RawAudioAvailability.UNKNOWN
        val result =
            when (val info = stat(file)) {
                is RawAudioFileInfo.Regular -> {
                    if (!canRead(file)) {
                        RawAudioAvailability.UNKNOWN
                    } else if (info.size < minimumBytes) {
                        RawAudioAvailability.TOO_SMALL
                    } else {
                        RawAudioAvailability.PRESENT
                    }
                }

                RawAudioFileInfo.Missing -> {
                    var parent = canonical.parentFile
                    while (parent != null && stat(parent) == RawAudioFileInfo.Missing) parent = parent.parentFile
                    if (parent != null && stat(parent) == RawAudioFileInfo.Directory && canList(parent)) {
                        RawAudioAvailability.MISSING
                    } else {
                        RawAudioAvailability.UNKNOWN
                    }
                }

                else -> {
                    RawAudioAvailability.UNKNOWN
                }
            }
        // Storage can disappear between the initial mount check and stat.
        return if (available()) result else RawAudioAvailability.UNKNOWN
    } catch (_: Exception) {
        return RawAudioAvailability.UNKNOWN
    }
}
