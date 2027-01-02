@file:Suppress("FunctionName")

package com.metrolist.desktop.utils

import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Platform
import java.io.File

private const val CLOSE_RANGE_CLOEXEC = 1 shl 2

/** The Linux launchers open the window status pipe on this descriptor, and their helper waits for it to close. */
private const val STATUS_PIPE_DESCRIPTOR = 9

/** Starts this process again with [variable] set, keeping its process ID and terminal. Returns only on failure. */
internal fun reexecLinuxProcess(variable: Pair<String, String>) {
    fun nulSeparated(path: String) = File(path).readText().split('\u0000').filter(String::isNotEmpty)
    val argv = nulSeparated("/proc/self/cmdline")
    check(argv.isNotEmpty()) { "Current application command is unavailable" }
    val (name, value) = variable
    val env = nulSeparated("/proc/self/environ").filterNot { it.startsWith("$name=") } + "$name=$value"
    val libc = Native.load(Platform.C_LIBRARY_NAME, LinuxProcess::class.java)
    // Descriptors this process opened (jars, sockets) must not leak into the new image. Stdio and the status pipe stay.
    libc.close_range(3, STATUS_PIPE_DESCRIPTOR - 1, CLOSE_RANGE_CLOEXEC)
    libc.close_range(STATUS_PIPE_DESCRIPTOR + 1, -1, CLOSE_RANGE_CLOEXEC)
    // Resolve the link so the process name (comm) stays the launcher's, not "exe".
    val executable = File("/proc/self/exe").toPath().toRealPath().toString()
    libc.execve(executable, argv.toTypedArray(), env.toTypedArray())
}

private interface LinuxProcess : Library {
    fun close_range(
        first: Int,
        last: Int,
        flags: Int,
    ): Int

    fun execve(
        path: String,
        argv: Array<String>,
        envp: Array<String>,
    ): Int
}
