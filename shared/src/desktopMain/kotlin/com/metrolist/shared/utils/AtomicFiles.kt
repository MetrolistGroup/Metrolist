package com.metrolist.shared.utils

import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption

/** Moves [source] over [target], atomically where the file system supports it. */
fun moveReplacing(
    source: Path,
    target: Path,
) {
    try {
        Files.move(source, target, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } catch (_: AtomicMoveNotSupportedException) {
        Files.move(source, target, StandardCopyOption.REPLACE_EXISTING)
    }
}

/** Replaces this file through a temporary sibling, so a failed write keeps the previous contents. */
fun File.replaceText(text: String) {
    val temporary = Files.createTempFile(parentFile.toPath(), "$nameWithoutExtension-", ".tmp")
    try {
        Files.writeString(temporary, text)
        moveReplacing(temporary, toPath())
    } finally {
        Files.deleteIfExists(temporary)
    }
}
