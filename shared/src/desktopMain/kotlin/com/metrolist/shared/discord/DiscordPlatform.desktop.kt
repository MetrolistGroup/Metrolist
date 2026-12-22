package com.metrolist.shared.discord

private val osName = checkNotNull(System.getProperty("os.name")) { "JVM operating system name is unavailable" }

actual val platformOs: String =
    when {
        osName.contains("win", ignoreCase = true) -> "Windows"
        osName.contains("mac", ignoreCase = true) -> "Mac OS X"
        else -> "Linux"
    }
