package com.metrolist.shared.crash

internal data class CrashSummary(
    val error: String,
    val message: String?,
)

private val throwableLine = Regex("""(?:[\w$]+\.)*([\w$]+)(?::\s*(.*))?""")

/** The exception's simple name and message, taken from the first line of the stack trace. */
internal fun CrashReport.summary(): CrashSummary {
    val line =
        stackTrace
            .lineSequence()
            .firstOrNull(String::isNotBlank)
            ?.trim()
            .orEmpty()
    val match = throwableLine.matchEntire(line) ?: return CrashSummary(line, null)
    return CrashSummary(
        error = match.groupValues[1].split('$').lastOrNull(String::isNotEmpty) ?: line,
        message = match.groupValues[2].takeIf(String::isNotBlank),
    )
}

/** Android records "OS / device / thread", the other platforms "device and OS" with an optional thread. */
internal val CrashReport.device: String
    get() {
        val parts = platform.split(" / ")
        return if (parts.size < 3) parts[0] else "${parts[1]}, ${parts[0].substringBefore(" (")}"
    }
