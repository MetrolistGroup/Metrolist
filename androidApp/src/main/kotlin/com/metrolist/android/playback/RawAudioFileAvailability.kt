package com.metrolist.android.playback

import java.io.File

/**
 * True once an accessible parent folder shows that [file] does not exist. Storage that is unmounted or unreadable proves
 * nothing. Another app folder under /data, such as one from an earlier installation, can never be read again.
 */
internal fun isConfirmedMissing(
    file: File,
    appDirectory: File,
    isMounted: (File) -> Boolean,
): Boolean {
    if (file.exists()) return false
    val privateStorage = file.path.startsWith("/data/") || file.canonicalFile.startsWith(appDirectory.canonicalFile)
    if (!privateStorage) {
        if (!isMounted(file)) return false
    } else if (!file.canonicalFile.startsWith(appDirectory.canonicalFile)) {
        return true
    }
    val parent = generateSequence(file.parentFile, File::getParentFile).firstOrNull(File::exists) ?: return false
    // Storage can disappear between the first mount check and the lookups.
    return parent.isDirectory && parent.canRead() && parent.canExecute() && (privateStorage || isMounted(file))
}
