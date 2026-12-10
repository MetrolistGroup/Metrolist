package com.metrolist.shared.cast

import java.io.InputStream

internal fun InputStream.readUpTo(count: Int): ByteArray {
    require(count >= 0)
    val bytes = ByteArray(count)
    var offset = 0
    while (offset < count) {
        val read = read(bytes, offset, count - offset)
        if (read <= 0) break
        offset += read
    }
    return if (offset == count) bytes else bytes.copyOf(offset)
}
