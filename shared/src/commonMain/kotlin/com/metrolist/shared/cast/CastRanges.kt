package com.metrolist.shared.cast

private val byteRangeRegex = Regex("""bytes=(\d*)-(\d*)""", RegexOption.IGNORE_CASE)
private val contentRangeRegex = Regex("""bytes (\d+)-(\d+)/(\d+)""", RegexOption.IGNORE_CASE)

internal data class ByteRange(
    val start: Long,
    val endInclusive: Long,
) {
    val length: Long
        get() = endInclusive - start + 1L
}

internal fun parseByteRange(
    value: String?,
    contentLength: Long,
): ByteRange? {
    if (value == null || contentLength <= 0L) return null
    val match = byteRangeRegex.matchEntire(value.trim()) ?: return null
    val startText = match.groupValues[1]
    val endText = match.groupValues[2]
    if (startText.isEmpty()) {
        val suffixLength = endText.toLongOrNull()?.takeIf { it > 0L } ?: return null
        val start = (contentLength - suffixLength).coerceAtLeast(0L)
        return ByteRange(start, contentLength - 1L)
    }
    val start = startText.toLongOrNull()?.takeIf { it < contentLength } ?: return null
    val end = endText.toLongOrNull()?.coerceAtMost(contentLength - 1L) ?: (contentLength - 1L)
    return end.takeIf { it >= start }?.let { ByteRange(start, it) }
}

/**
 * Bytes of [requestStart]..[requestEnd] an upstream response can supply from [requestStart], or null when it cannot.
 * Googlevideo may answer with a shorter 206 range than requested; the caller requests the remainder.
 */
internal fun upstreamRangeLength(
    status: Int,
    contentRange: String?,
    requestStart: Long,
    requestEnd: Long,
    totalLength: Long,
    bodyLength: Long = -1L,
): Long? =
    when (status) {
        206 -> {
            val parts =
                contentRange
                    ?.trim()
                    ?.let { contentRangeRegex.matchEntire(it) }
                    ?.groupValues
            val start = parts?.get(1)?.toLongOrNull()
            val end = parts?.get(2)?.toLongOrNull()
            val total = parts?.get(3)?.toLongOrNull()
            if (start == requestStart && end != null && end >= start && total == totalLength) {
                val rangeBytes = end - start + 1L
                if (bodyLength >= 0L && bodyLength != rangeBytes) {
                    null
                } else {
                    minOf(end, requestEnd) - start + 1L
                }
            } else {
                null
            }
        }

        200 -> {
            (requestEnd - requestStart + 1L).takeIf {
                requestStart == 0L && (bodyLength < 0L || bodyLength == totalLength)
            }
        }

        else -> {
            null
        }
    }

internal data class MediaResponse(
    val range: ByteRange,
    val headers: String,
)

/** HEAD and GET describe the same bytes, including when a proxy repackages the source. */
internal fun mediaResponse(
    rangeHeader: String?,
    contentLength: Long,
    contentType: String,
    durationMs: Long,
    mediaInfoRequested: Boolean,
): MediaResponse? {
    require(contentLength > 0L && '\r' !in contentType && '\n' !in contentType)
    val range =
        if (rangeHeader == null) ByteRange(0, contentLength - 1) else parseByteRange(rangeHeader, contentLength) ?: return null
    val headers =
        buildString {
            append(if (rangeHeader != null) "HTTP/1.1 206 Partial Content\r\n" else "HTTP/1.1 200 OK\r\n")
            append("Content-Type: $contentType\r\n")
            append("Content-Length: ${range.length}\r\n")
            append("Accept-Ranges: bytes\r\nConnection: close\r\n")
            appendDlnaHeaders(durationMs, mediaInfoRequested)
            if (rangeHeader != null) append("Content-Range: bytes ${range.start}-${range.endInclusive}/$contentLength\r\n")
            append("\r\n")
        }
    return MediaResponse(range, headers)
}
