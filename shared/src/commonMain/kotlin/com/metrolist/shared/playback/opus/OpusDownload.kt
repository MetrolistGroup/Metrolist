package com.metrolist.shared.playback.opus

import com.metrolist.shared.model.AlbumTiny
import com.metrolist.shared.model.ArtistTiny
import com.metrolist.shared.model.SongItem
import okio.Buffer
import okio.BufferedSink
import okio.BufferedSource
import okio.HashingSource
import okio.buffer

private const val ORIGIN = "https://music.youtube.com/watch?v="
private val downloadFields = setOf("TITLE", "ARTIST", "ALBUM", "DATE", "DESCRIPTION", "COMMENT", "PURL")
private val videoId = Regex("[A-Za-z0-9_-]{11}")

fun downloadOrigin(id: String): String? = if (videoId.matches(id)) ORIGIN + id else null

fun oggCrc(bytes: ByteArray): Int {
    var crc = 0
    for (byte in bytes) {
        crc = (crc shl 8) xor crcTable[(crc ushr 24) xor (byte.toInt() and 255)]
    }
    return crc
}

private val crcTable =
    IntArray(256) {
        var crc = it shl 24
        repeat(8) { crc = if (crc < 0) (crc shl 1) xor 0x04c11db7 else crc shl 1 }
        crc
    }

// The Android cache writer ends each audio packet on its own page, so its granule can be reused verbatim.
fun promoteOpusCache(
    source: BufferedSource,
    songId: String,
    writePacket: (ByteArray, Long, Boolean, Boolean) -> Unit,
) {
    val origin = requireNotNull(downloadOrigin(songId))
    readOpusDownload(source, cacheOrigin = origin, writePacket = writePacket)
}

private fun Buffer.withOrigin(origin: String): ByteArray {
    val result = Buffer()
    val vendorSize =
        peek().run {
            skip(8)
            readIntLe()
        }
    result.write(this, 12L + vendorSize)
    result.writeIntLe(readIntLe() + 2)
    for (field in listOf("COMMENT", "PURL")) {
        val tag = "$field=$origin".encodeToByteArray()
        result.writeIntLe(tag.size).write(tag)
    }
    result.writeAll(this)
    return result.readByteArray()
}

// Both exporters put the headers on separate pages. Android covers can span several pages.
internal fun readOpusDownload(
    source: BufferedSource,
    copy: BufferedSink? = null,
    cacheOrigin: String? = null,
    writePacket: ((ByteArray, Long, Boolean, Boolean) -> Unit)? = null,
    remux: ((WebmOpusAudio) -> Unit)? = null,
): SongItem {
    val digest = HashingSource.sha256(source)
    val input = digest.buffer()
    val packet = Buffer()
    val packets = remux?.let { mutableListOf<OpusPacket>() }
    var serial = 0
    var sequence = 0
    var count = 0
    var channels = 0
    var preSkip = 0
    var rate = 0L
    var gain = 0
    var tags = emptyMap<String, String>()
    var samples = 0L
    var lastSamples = 0
    var granule: Long
    var bytes = 0L
    do {
        val header = input.readByteArray(27)
        val fields = Buffer().write(header)
        require(fields.readUtf8(4) == "OggS" && fields.readByte().toInt() == 0)
        val flags = fields.readByte().toInt()
        require(flags in 0..7 && (flags and 1 != 0) == (packet.size > 0) && (flags and 2 != 0) == (sequence == 0))
        granule = fields.readLongLe()
        val stream = fields.readIntLe()
        if (sequence == 0) serial = stream
        require(stream == serial && fields.readIntLe() == sequence)
        sequence++
        val checksum = fields.readIntLe()
        val laces = input.readByteArray((header[26].toInt() and 255).toLong())
        require(laces.isNotEmpty())
        val page = header + laces + input.readByteArray(laces.sumOf { (it.toInt() and 255).toLong() })
        bytes += page.size
        require(bytes <= 512L * 1024 * 1024)
        copy?.write(page)
        page.fill(0, 22, 26)
        require(oggCrc(page) == checksum)
        var offset = 27 + laces.size
        for (lace in laces) {
            val length = lace.toInt() and 255
            packet.write(page, offset, length)
            offset += length
            require(packet.size <= if (count == 1) 8L * 1024 * 1024 else 65536L)
            if (length == 255) continue
            when (count++) {
                0 -> {
                    writePacket?.invoke(packet.copy().readByteArray(), granule, true, false)
                    require(packet.size == 19L && packet.readUtf8(8) == "OpusHead" && packet.readByte().toInt() == 1)
                    channels = packet.readByte().toInt()
                    preSkip = packet.readShortLe().toInt() and 65535
                    rate = packet.readIntLe().toLong() and 0xffffffffL
                    gain = packet.readShortLe().toInt()
                    require(channels in 1..2 && packet.readByte().toInt() == 0 && offset == page.size)
                }

                1 -> {
                    require(offset == page.size)
                    tags = if (writePacket == null) packet.downloadTags() else packet.copy().downloadTags()
                    if (writePacket != null) {
                        require(tags["id"] == null || tags["PURL"] == cacheOrigin)
                        val tagged = if (tags["id"] == null) packet.withOrigin(requireNotNull(cacheOrigin)) else packet.readByteArray()
                        writePacket(tagged, granule, false, false)
                    }
                    packet.clear()
                }

                else -> {
                    val data = packet.readByteArray()
                    if (writePacket != null) {
                        require(offset == page.size)
                        writePacket(data, granule, false, flags and 4 != 0)
                    }
                    lastSamples = opusPacketSamples(data)
                    samples += lastSamples
                    if (packets != null) {
                        require(packets.size < 500_000)
                        packets.add(OpusPacket(data, 0, data.size, lastSamples))
                    }
                }
            }
        }
    } while (flags and 4 == 0)
    require(bytes >= 1024 && input.exhausted() && packet.size == 0L && count > 2)
    // Android derives the last granule from the extractor duration, which can include codec delay.
    require(granule > preSkip && granule > samples - lastSamples && granule <= samples + lastSamples)
    val duration = minOf(samples, granule) - preSkip
    require(duration > 0)
    val id = tags["id"] ?: "local_" + digest.hash.hex()
    val song =
        SongItem(
            id = id,
            title = tags.getValue("TITLE"),
            artists = tags["ARTIST"]?.let { listOf(ArtistTiny(id = null, name = it)) }.orEmpty(),
            album = tags["ALBUM"]?.let { AlbumTiny(id = null, name = it) },
            thumbnail = null,
            duration = ((duration + 24_000) / 48_000).coerceAtLeast(1L),
            year = tags["DATE"]?.toIntOrNull(),
            isLocal = tags["id"] == null,
        )
    remux?.invoke(WebmOpusAudio(channels, preSkip, rate, gain, requireNotNull(packets), (samples - preSkip - duration).toInt()))
    return song
}

private fun Buffer.downloadTags(): Map<String, String> {
    require(readUtf8(8) == "OpusTags")

    fun length() = readIntLe().toLong().also { require(it in 0..size) }
    val vendor = readUtf8(length().also { require(it <= 1024) })
    val tags = mutableMapOf<String, String>()
    repeat(readIntLe().also { require(it in 1..256) }) {
        val size = length()
        if (size > 16384) {
            skip(size)
        } else {
            val tag = readUtf8(size)
            val key = tag.substringBefore('=').uppercase()
            val value = tag.substringAfter('=', "").trim()
            if (key in downloadFields && value.isNotEmpty()) {
                require('\u0000' !in value && tags.put(key, value) == null)
            }
        }
    }
    require("TITLE" in tags)
    val origin = tags["PURL"]
    if (origin != null) {
        val comments = listOfNotNull(tags["DESCRIPTION"], tags["COMMENT"])
        require(comments.isNotEmpty() && comments.all { it == origin })
        val id = origin.removePrefix(ORIGIN)
        require(downloadOrigin(id) == origin)
        tags["id"] = id
    } else {
        // Old Android exports had no video ID. Never guess a recording from the title or filename.
        require(vendor == "Metrolist" && "COMMENT" !in tags && "DESCRIPTION" !in tags)
    }
    return tags
}
