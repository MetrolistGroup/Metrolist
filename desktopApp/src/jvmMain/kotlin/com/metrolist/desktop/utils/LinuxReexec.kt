@file:Suppress("FunctionName")

package com.metrolist.desktop.utils

import com.metrolist.desktop.crash.WaylandFailure
import com.sun.jna.Library
import com.sun.jna.Native
import com.sun.jna.Platform
import java.io.File
import kotlin.io.path.Path
import kotlin.io.path.readSymbolicLink

private const val CLOSE_RANGE_CLOEXEC = 1 shl 2

/** Starts this process again with [variable] set, keeping its process ID and terminal. Returns only on failure. */
internal fun reexecLinuxProcess(variable: Pair<String, String>) {
    fun nulSeparated(path: String) = File(path).readText().split('\u0000').filter(String::isNotEmpty)
    val argv = nulSeparated("/proc/self/cmdline")
    check(argv.isNotEmpty()) { "Current application command is unavailable" }
    val (name, value) = variable
    val env = nulSeparated("/proc/self/environ").filterNot { it.startsWith("$name=") } + "$name=$value"
    val libc = Native.load(Platform.C_LIBRARY_NAME, LinuxProcess::class.java)
    // Descriptors this process opened (jars, sockets) must not leak into the new image. Pipes stay, because closing an
    // inherited one tells its reader that the app is gone: the AppImage runtime unmounts, and the launchers' helper retries.
    val statusPipe = System.getenv(WaylandFailure.STATUS_PIPE_VARIABLE)?.let { File(it).canonicalPath }
    File("/proc/self/fd")
        .list()
        .orEmpty()
        .mapNotNull(String::toIntOrNull)
        .filter { it > 2 }
        .forEach { descriptor ->
            val target = runCatching { Path("/proc/self/fd/$descriptor").readSymbolicLink().toString() }.getOrNull()
            if (target?.startsWith("pipe:") != true && target != statusPipe) {
                libc.close_range(descriptor, descriptor, CLOSE_RANGE_CLOEXEC)
            }
        }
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
