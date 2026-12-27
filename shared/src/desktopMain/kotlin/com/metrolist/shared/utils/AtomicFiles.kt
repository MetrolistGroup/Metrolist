package com.metrolist.shared.utils

import java.io.File
import java.io.FileOutputStream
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

/** Replaces this file through a temporary sibling, so a failed write or a power loss keeps the previous contents. */
fun File.replaceText(text: String) {
    val temporary = Files.createTempFile(parentFile.toPath(), "$nameWithoutExtension-", ".tmp")
    try {
        FileOutputStream(temporary.toFile()).use { output ->
            output.write(text.toByteArray())
            // Without this, a power loss after the move can leave a file full of zeros.
            output.fd.sync()
        }
        moveReplacing(temporary, toPath())
    } finally {
        Files.deleteIfExists(temporary)
    }
}
