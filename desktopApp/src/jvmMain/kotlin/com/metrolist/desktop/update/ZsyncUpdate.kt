/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.desktop.update

import com.metrolist.shared.BuildConfig
import com.metrolist.shared.network.sharedOkHttpClient
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import okhttp3.Call
import okhttp3.Request
import java.io.EOFException
import java.io.InputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.security.MessageDigest

internal const val MAX_ZSYNC_CONTROL_BYTES = 16 * 1024 * 1024
private const val MAX_CONTROL_HEADER_BYTES = 1 shl 20
private const val MAX_BLOCKSIZE = 1 shl 20
private const val MAX_BLOCKS = 1_000_000
private const val SCAN_CHUNK_SIZE = 4 * 1024 * 1024
private const val MIN_RANGE_GAP = 16L * 1024
private const val MAX_RANGE_REQUESTS = 32

internal data class ZsyncHashLengths(
    val seqMatches: Int,
    val rsumBytes: Int,
    val checksumBytes: Int,
)

internal class ZsyncBlockChecksum(
    val rsumA: Int,
    val rsumB: Int,
    val checksum: ByteArray,
)

internal class ZsyncControlFile(
    val blocksize: Int,
    val length: Long,
    val hashLengths: ZsyncHashLengths,
    val sha1: String,
    val blocks: List<ZsyncBlockChecksum>,
)

internal fun parseZsyncControlFile(bytes: ByteArray): ZsyncControlFile {
    var blocksize: Int? = null
    var length: Long? = null
    var hashLengths = ZsyncHashLengths(seqMatches = 1, rsumBytes = 4, checksumBytes = 16)
    var sha1: String? = null
    var offset = 0

    while (true) {
        check(offset <= MAX_CONTROL_HEADER_BYTES) { "Zsync header is too large" }
        var lineEnd = offset
        while (lineEnd < bytes.size && bytes[lineEnd] != '\n'.code.toByte()) lineEnd++
        check(lineEnd < bytes.size) { "Zsync header ended unexpectedly" }
        check(lineEnd <= MAX_CONTROL_HEADER_BYTES) { "Zsync header is too large" }
        val line = bytes.decodeToString(offset, lineEnd).trimEnd('\r', ' ')
        offset = lineEnd + 1
        if (line.isEmpty()) break
        val colon = line.indexOf(':')
        require(colon >= 0) { "Invalid zsync header line" }
        val key = line.substring(0, colon)
        val value = line.substring(colon + 1).trimStart(' ')
        when (key) {
            "Blocksize" -> {
                val parsed = value.toIntOrNull() ?: throw IllegalArgumentException("Invalid zsync block size")
                require(parsed > 0 && parsed <= MAX_BLOCKSIZE && (parsed and (parsed - 1)) == 0) {
                    "Invalid zsync block size"
                }
                blocksize = parsed
            }

            "Length" -> {
                val parsed = value.toLongOrNull() ?: throw IllegalArgumentException("Invalid zsync length")
                require(parsed > 0) { "Invalid zsync length" }
                length = parsed
            }

            "Hash-Lengths" -> {
                val parts = value.split(',')
                require(parts.size == 3) { "Invalid zsync hash lengths" }
                val seqMatches = parts[0].toIntOrNull() ?: throw IllegalArgumentException("Invalid zsync hash lengths")
                val rsumBytes = parts[1].toIntOrNull() ?: throw IllegalArgumentException("Invalid zsync hash lengths")
                val checksumBytes = parts[2].toIntOrNull() ?: throw IllegalArgumentException("Invalid zsync hash lengths")
                require(seqMatches in 1..2 && rsumBytes in 2..4 && checksumBytes in 3..16) {
                    "Invalid zsync hash lengths"
                }
                hashLengths = ZsyncHashLengths(seqMatches, rsumBytes, checksumBytes)
            }

            "SHA-1" -> {
                require(value.length == 40 && value.all { it.isDigit() || it.lowercaseChar() in 'a'..'f' }) {
                    "Invalid zsync SHA-1 digest"
                }
                sha1 = value.lowercase()
            }
        }
    }

    val blockSize = checkNotNull(blocksize) { "Zsync control file has no block size" }
    val fileLength = checkNotNull(length) { "Zsync control file has no length" }
    val fileSha1 = checkNotNull(sha1) { "Zsync control file has no SHA-1 digest" }
    val blockCountLong = (fileLength - 1) / blockSize + 1
    require(blockCountLong in 1..MAX_BLOCKS.toLong()) { "Zsync control file has too many blocks" }
    val blockCount = blockCountLong.toInt()
    val entrySize = hashLengths.rsumBytes + hashLengths.checksumBytes
    val requiredBytes = offset.toLong() + blockCount.toLong() * entrySize
    require(requiredBytes == bytes.size.toLong()) { "Zsync block checksums have the wrong size" }

    val blocks = ArrayList<ZsyncBlockChecksum>(blockCount)
    for (index in 0 until blockCount) {
        val start = offset + index * entrySize
        val rsumBytes = hashLengths.rsumBytes
        val (rsumA, rsumB) =
            when (rsumBytes) {
                2 -> 0 to bytes.be16(start)
                3 -> (bytes[start].toInt() and 0xFF) to bytes.be16(start + 1)
                else -> bytes.be16(start) to bytes.be16(start + 2)
            }
        val checksumStart = start + rsumBytes
        blocks.add(
            ZsyncBlockChecksum(
                rsumA,
                rsumB,
                bytes.copyOfRange(checksumStart, checksumStart + hashLengths.checksumBytes),
            ),
        )
    }

    return ZsyncControlFile(blockSize, fileLength, hashLengths, fileSha1, blocks)
}

internal suspend fun assembleZsync(
    control: ZsyncControlFile,
    source: Path,
    destination: Path,
    dataUrl: String,
    onCall: (Call?) -> Unit,
    onProgress: (knownBytes: Long, totalBytes: Long) -> Unit,
) {
    RandomAccessFile(destination.toFile(), "rw").use { file ->
        file.setLength(0)
        val assembly = ZsyncAssembly(control, file, dataUrl)
        val report = { onProgress(assembly.knownBytes, control.length) }
        report()
        assembly.scanSource(source)
        report()
        assembly.downloadMissing(onCall) { report() }
        check(assembly.isComplete) { "The AppImage is missing zsync blocks" }
        file.setLength(control.length)
    }
    currentCoroutineContext().ensureActive()
    check(sha1Hex(destination) == control.sha1) { "AppImage SHA-1 verification failed" }
}

private suspend fun sha1Hex(path: Path): String {
    val digest = MessageDigest.getInstance("SHA-1")
    Files.newInputStream(path).use { input ->
        val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
        while (true) {
            currentCoroutineContext().ensureActive()
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return digest.digest().joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }
}

private class ZsyncAssembly(
    private val control: ZsyncControlFile,
    private val file: RandomAccessFile,
    private val dataUrl: String,
) {
    private val blocksize = control.blocksize
    private val blockshift = Integer.numberOfTrailingZeros(blocksize)
    private val seqMatches = control.hashLengths.seqMatches
    private val checksumBytes = control.hashLengths.checksumBytes
    private val rsumAMask =
        when (control.hashLengths.rsumBytes) {
            2 -> 0
            3 -> 0xFF
            else -> 0xFFFF
        }
    private val targets = control.blocks
    private val known = BooleanArray(targets.size)
    private val tableMask: Int =
        run {
            var size = 16
            while (size < targets.size * 2) size = size shl 1
            size - 1
        }
    private val buckets = IntArray(tableMask + 1) { -1 }
    private val nextBlock = IntArray(targets.size) { -1 }

    init {
        targets.forEachIndexed { blockId, block ->
            val bucket = rsumHash(block.rsumA, block.rsumB) and tableMask
            nextBlock[blockId] = buckets[bucket]
            buckets[bucket] = blockId
        }
    }

    val totalBlocks: Int = targets.size
    var knownCount: Int = 0
        private set
    var knownBytes: Long = 0L
        private set

    val isComplete: Boolean get() = knownCount == totalBlocks

    suspend fun scanSource(source: Path) {
        val sourceSize = Files.size(source)
        val context = blocksize * seqMatches
        if (sourceSize < context) return
        val buffer = ByteArray(SCAN_CHUNK_SIZE + context)
        FileChannel.open(source, StandardOpenOption.READ).use { channel ->
            var chunkStart = 0L
            while (chunkStart < sourceSize) {
                currentCoroutineContext().ensureActive()
                val ownedLength = minOf(SCAN_CHUNK_SIZE.toLong(), sourceSize - chunkStart).toInt()
                val lookahead = minOf(context.toLong(), sourceSize - (chunkStart + ownedLength)).toInt()
                readFully(channel, chunkStart, buffer, 0, ownedLength)
                if (lookahead > 0) {
                    readFully(channel, chunkStart + ownedLength, buffer, ownedLength, lookahead)
                }
                buffer.fill(0, ownedLength + lookahead, ownedLength + context)
                scanChunk(buffer, ownedLength)
                chunkStart += ownedLength
            }
        }
    }

    private fun scanChunk(
        data: ByteArray,
        ownedLength: Int,
    ) {
        val hasNext = seqMatches > 1
        // Plain ints, because this loop runs once per byte of the installed AppImage.
        var a0 = 0
        var b0 = 0
        var a1 = 0
        var b1 = 0
        var cursor = 0
        var restart = true
        while (cursor < ownedLength) {
            if (restart) {
                val current = calcRsum(data, cursor, blocksize)
                a0 = current.a
                b0 = current.b
                if (hasNext) {
                    val next = calcRsum(data, cursor + blocksize, blocksize)
                    a1 = next.a
                    b1 = next.b
                }
                restart = false
            }
            val matched = matchAt(data, cursor, a0, b0, a1, b1)
            if (matched > 0) {
                cursor += blocksize * matched
                restart = true
                continue
            }
            val outgoing = data[cursor].toInt() and 0xFF
            val incoming = data[cursor + blocksize].toInt() and 0xFF
            a0 = (a0 + incoming - outgoing) and 0xFFFF
            b0 = (b0 + a0 - (outgoing shl blockshift)) and 0xFFFF
            if (hasNext) {
                val incomingNext = data[cursor + blocksize * 2].toInt() and 0xFF
                a1 = (a1 + incomingNext - incoming) and 0xFFFF
                b1 = (b1 + a1 - (incoming shl blockshift)) and 0xFFFF
            }
            cursor++
        }
    }

    /** Fills every missing block that matches the data at [cursor] and returns how many source blocks were used. */
    private fun matchAt(
        data: ByteArray,
        cursor: Int,
        a0: Int,
        b0: Int,
        a1: Int,
        b1: Int,
    ): Int {
        val bucket = rsumHash(a0 and rsumAMask, b0) and tableMask
        var digest: ByteArray? = null
        var nextDigest: ByteArray? = null
        var matched = 0
        var previous = -1
        var blockId = buckets[bucket]
        while (blockId != -1) {
            val candidate = blockId
            blockId = nextBlock[candidate]
            if (known[candidate]) {
                // Unlink filled blocks so repeated source data does not walk them again at every byte.
                if (previous == -1) buckets[bucket] = blockId else nextBlock[previous] = blockId
                continue
            }
            previous = candidate
            if (!hasRsum(candidate, a0, b0)) continue
            // The final block has no successor to confirm it.
            val checksNext = seqMatches > 1 && candidate + 1 < totalBlocks
            if (checksNext && !hasRsum(candidate + 1, a1, b1)) continue
            val currentDigest = digest ?: md4(data, cursor, blocksize).also { digest = it }
            if (!matches(candidate, currentDigest)) continue
            if (checksNext) {
                val followingDigest = nextDigest ?: md4(data, cursor + blocksize, blocksize).also { nextDigest = it }
                if (!matches(candidate + 1, followingDigest)) continue
                writeBlock(candidate + 1, data, cursor + blocksize)
            }
            writeBlock(candidate, data, cursor)
            matched = maxOf(matched, if (checksNext) 2 else 1)
        }
        return matched
    }

    private fun hasRsum(
        blockId: Int,
        a: Int,
        b: Int,
    ): Boolean {
        val target = targets[blockId]
        return target.rsumA == (a and rsumAMask) && target.rsumB == b
    }

    private fun matches(
        blockId: Int,
        digest: ByteArray,
    ): Boolean {
        val expected = targets[blockId].checksum
        for (index in 0 until checksumBytes) {
            if (digest[index] != expected[index]) return false
        }
        return true
    }

    private fun writeBlock(
        blockId: Int,
        data: ByteArray,
        offset: Int,
    ) {
        if (known[blockId]) return
        file.seek(blockId.toLong() * blocksize)
        file.write(data, offset, blocksize)
        markKnown(blockId)
    }

    private fun markKnown(blockId: Int) {
        if (known[blockId]) return
        known[blockId] = true
        knownCount++
        knownBytes += blockLength(blockId)
    }

    private fun blockLength(blockId: Int): Int =
        if (blockId == totalBlocks - 1) {
            (control.length % blocksize).let { if (it == 0L) blocksize else it.toInt() }
        } else {
            blocksize
        }

    suspend fun downloadMissing(
        onCall: (Call?) -> Unit,
        onProgress: () -> Unit,
    ) {
        val ranges = missingByteRanges()
        if (ranges.isEmpty()) return
        val blockBuffer = ByteArray(blocksize)
        val padded = ByteArray(blocksize)
        for ((rangeStart, rangeEnd) in ranges) {
            currentCoroutineContext().ensureActive()
            val request =
                Request
                    .Builder()
                    .url(dataUrl)
                    .header("Range", "bytes=$rangeStart-$rangeEnd")
                    .header("Accept-Encoding", "identity")
                    .header("User-Agent", "Metrolist-Desktop/${BuildConfig.APP_VERSION}")
                    .build()
            val call = sharedOkHttpClient.newCall(request)
            onCall(call)
            try {
                currentCoroutineContext().ensureActive()
                call.execute().use { response ->
                    val code = response.code
                    val fullFile = rangeStart == 0L && rangeEnd == control.length - 1
                    if (code == 200 && !fullFile) {
                        error("The update server does not support partial downloads")
                    }
                    if (code != 200 && code != 206) error("Update download returned $code")
                    if (code == 206) {
                        val contentRange = response.header("Content-Range")?.trim()
                        val match = contentRange?.let(CONTENT_RANGE::matchEntire)
                        check(
                            match != null &&
                                match.groupValues[1].toLong() == rangeStart &&
                                match.groupValues[2].toLong() == rangeEnd &&
                                (match.groupValues[3] == "*" || match.groupValues[3].toLong() == control.length),
                        ) { "Update range response did not match the request" }
                    }
                    val body = checkNotNull(response.body) { "Update download had no body" }
                    var remaining = rangeEnd - rangeStart + 1
                    val contentLength = body.contentLength()
                    check(contentLength < 0 || contentLength == remaining) { "Update download size mismatch" }
                    body.byteStream().use { input ->
                        var blockId = (rangeStart / blocksize).toInt()
                        while (remaining > 0) {
                            currentCoroutineContext().ensureActive()
                            val blockLength = blockLength(blockId)
                            check(remaining >= blockLength) { "Update range did not align with its blocks" }
                            readFully(input, blockBuffer, 0, blockLength)
                            remaining -= blockLength
                            if (!known[blockId]) {
                                val digestData =
                                    if (blockLength == blocksize) {
                                        blockBuffer
                                    } else {
                                        blockBuffer.copyInto(padded, 0, 0, blockLength)
                                        padded.fill(0, blockLength, blocksize)
                                        padded
                                    }
                                check(matches(blockId, md4(digestData, 0, blocksize))) {
                                    "Downloaded AppImage block failed verification"
                                }
                                file.seek(blockId.toLong() * blocksize)
                                file.write(blockBuffer, 0, blockLength)
                                markKnown(blockId)
                                onProgress()
                            }
                            blockId++
                        }
                    }
                }
            } finally {
                onCall(null)
            }
        }
    }

    /** Merges across ever larger gaps of known data until the download fits in [MAX_RANGE_REQUESTS]. */
    private fun missingByteRanges(): List<Pair<Long, Long>> {
        var maxGap = MIN_RANGE_GAP
        while (true) {
            val ranges = missingByteRanges(maxGap)
            if (ranges.size <= MAX_RANGE_REQUESTS) return ranges
            maxGap *= 2
        }
    }

    private fun missingByteRanges(maxGap: Long): List<Pair<Long, Long>> {
        val ranges = mutableListOf<Pair<Long, Long>>()
        var blockId = 0
        while (blockId < totalBlocks) {
            if (known[blockId]) {
                blockId++
                continue
            }
            val first = blockId
            while (blockId < totalBlocks && !known[blockId]) blockId++
            val start = first.toLong() * blocksize
            val end = minOf(blockId.toLong() * blocksize - 1, control.length - 1)
            if (ranges.isNotEmpty()) {
                val previous = ranges.last()
                if (start - previous.second - 1 <= maxGap) {
                    ranges[ranges.lastIndex] = previous.first to end
                    continue
                }
            }
            ranges.add(start to end)
        }
        return ranges
    }

    private data class Rsum(
        val a: Int,
        val b: Int,
    )

    private companion object {
        val CONTENT_RANGE = Regex("""bytes (\d+)-(\d+)/(\d+|\*)""")

        fun rsumHash(
            a: Int,
            b: Int,
        ): Int {
            var hash = (a shl 16) or (b and 0xFFFF)
            hash = hash xor (hash ushr 16)
            hash *= 0x7FEB352D
            return hash xor (hash ushr 15)
        }

        fun calcRsum(
            data: ByteArray,
            offset: Int,
            length: Int,
        ): Rsum {
            var a = 0
            var b = 0
            val end = offset + length
            for (index in offset until end) {
                a = (a + (data[index].toInt() and 0xFF)) and 0xFFFF
                b = (b + a) and 0xFFFF
            }
            return Rsum(a, b)
        }

        fun readFully(
            channel: FileChannel,
            position: Long,
            data: ByteArray,
            offset: Int,
            length: Int,
        ) {
            val buffer = ByteBuffer.wrap(data, offset, length)
            var current = position
            while (buffer.hasRemaining()) {
                val read = channel.read(buffer, current)
                if (read < 0) throw EOFException("Source file ended unexpectedly")
                current += read
            }
        }

        fun readFully(
            input: InputStream,
            data: ByteArray,
            offset: Int,
            length: Int,
        ) {
            var readTotal = 0
            while (readTotal < length) {
                val read = input.read(data, offset + readTotal, length - readTotal)
                if (read < 0) throw EOFException("Update download ended unexpectedly")
                if (read == 0) continue
                readTotal += read
            }
        }
    }
}

private fun ByteArray.be16(offset: Int): Int = ((this[offset].toInt() and 0xFF) shl 8) or (this[offset + 1].toInt() and 0xFF)

internal fun md4(
    data: ByteArray,
    offset: Int = 0,
    length: Int = data.size,
): ByteArray {
    val state = intArrayOf(0x67452301, 0xEFCDAB89.toInt(), 0x98BADCFE.toInt(), 0x10325476)
    var processed = 0
    while (length - processed >= 64) {
        md4Block(data, offset + processed, state)
        processed += 64
    }
    val tailLength = length - processed
    val tailSize = if (tailLength < 56) 64 else 128
    val tail = ByteArray(tailSize)
    data.copyInto(tail, 0, offset + processed, offset + length)
    tail[tailLength] = 0x80.toByte()
    val bitLength = length.toLong() * 8
    for (index in 0 until 8) {
        tail[tailSize - 8 + index] = (bitLength ushr (index * 8)).toByte()
    }
    md4Block(tail, 0, state)
    if (tailSize == 128) md4Block(tail, 64, state)
    val result = ByteArray(16)
    for (index in 0..3) {
        val word = state[index]
        result[index * 4] = word.toByte()
        result[index * 4 + 1] = (word ushr 8).toByte()
        result[index * 4 + 2] = (word ushr 16).toByte()
        result[index * 4 + 3] = (word ushr 24).toByte()
    }
    return result
}

private fun md4Block(
    data: ByteArray,
    offset: Int,
    state: IntArray,
) {
    val x = IntArray(16)
    for (index in 0 until 16) {
        val start = offset + index * 4
        x[index] =
            (data[start].toInt() and 0xFF) or
            ((data[start + 1].toInt() and 0xFF) shl 8) or
            ((data[start + 2].toInt() and 0xFF) shl 16) or
            ((data[start + 3].toInt() and 0xFF) shl 24)
    }
    var a = state[0]
    var b = state[1]
    var c = state[2]
    var d = state[3]

    for (index in 0 until 4) {
        val k = index * 4
        a = Integer.rotateLeft(a + ((b and c) or (b.inv() and d)) + x[k], 3)
        d = Integer.rotateLeft(d + ((a and b) or (a.inv() and c)) + x[k + 1], 7)
        c = Integer.rotateLeft(c + ((d and a) or (d.inv() and b)) + x[k + 2], 11)
        b = Integer.rotateLeft(b + ((c and d) or (c.inv() and a)) + x[k + 3], 19)
    }
    for (index in 0 until 4) {
        val k = index
        a = Integer.rotateLeft(a + ((b and c) or (b and d) or (c and d)) + x[k] + 0x5A827999, 3)
        d = Integer.rotateLeft(d + ((a and b) or (a and c) or (b and c)) + x[k + 4] + 0x5A827999, 5)
        c = Integer.rotateLeft(c + ((d and a) or (d and b) or (a and b)) + x[k + 8] + 0x5A827999, 9)
        b = Integer.rotateLeft(b + ((c and d) or (c and a) or (d and a)) + x[k + 12] + 0x5A827999, 13)
    }
    for (k in intArrayOf(0, 2, 1, 3)) {
        a = Integer.rotateLeft(a + (b xor c xor d) + x[k] + 0x6ED9EBA1, 3)
        d = Integer.rotateLeft(d + (a xor b xor c) + x[k + 8] + 0x6ED9EBA1, 9)
        c = Integer.rotateLeft(c + (d xor a xor b) + x[k + 4] + 0x6ED9EBA1, 11)
        b = Integer.rotateLeft(b + (c xor d xor a) + x[k + 12] + 0x6ED9EBA1, 15)
    }

    state[0] += a
    state[1] += b
    state[2] += c
    state[3] += d
}
