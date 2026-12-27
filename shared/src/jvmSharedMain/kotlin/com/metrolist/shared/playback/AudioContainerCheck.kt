package com.metrolist.shared.playback

import java.io.File
import java.io.RandomAccessFile

private const val MP4_FTYP = 0x66747970L
private const val EBML_HEADER = 0x1A45DFA3L
private const val WEBM_SEGMENT = 0x18538067L
private const val WEBM_CLUSTER = 0x1F43B675L
private const val WEBM_VOID = 0xECL
private const val WEBM_CRC = 0xBFL
private const val MAX_WEBM_CLUSTER_BYTES = 16 * 1024 * 1024

// SeekHead, Info, Tracks, Cues, Cluster, Tags, Chapters and Attachments.
private val webmSegmentChildren =
    setOf(
        0x114D9B74L,
        0x1549A966L,
        0x1654AE6BL,
        0x1C53BB6BL,
        WEBM_CLUSTER,
        0x1254C367L,
        0x1043A770L,
        0x1941A469L,
        WEBM_VOID,
        WEBM_CRC,
    )

// Timestamp, SimpleBlock, BlockGroup, PrevSize, Position, EncryptedBlock and SilentTracks.
private val webmClusterChildren = setOf(0xE7L, 0xA3L, 0xA0L, 0xABL, 0xA7L, 0xAFL, 0x5854L, WEBM_VOID, WEBM_CRC)

/**
 * Returns false when the MP4 boxes or WebM elements of [file] do not follow each other up to its end, which means that
 * bytes are missing or came from another file. Other containers are not checked and count as intact.
 */
fun hasIntactAudioContainer(file: File): Boolean =
    RandomAccessFile(file, "r").use { input ->
        val size = input.length()
        if (size < 12L) return@use true
        val magic = input.readInt().toLong() and 0xFFFFFFFFL
        val type = input.readInt().toLong() and 0xFFFFFFFFL
        when {
            type == MP4_FTYP -> input.hasIntactMp4Boxes(size)
            magic == EBML_HEADER -> input.hasIntactWebm(size)
            else -> true
        }
    }

private fun RandomAccessFile.hasIntactMp4Boxes(size: Long): Boolean {
    var position = 0L
    while (position < size) {
        if (size - position < 8L) return false
        seek(position)
        val compactSize = readInt().toLong() and 0xFFFFFFFFL
        val boxSize =
            when (compactSize) {
                0L -> {
                    return true
                }

                1L -> {
                    if (size - position < 16L) return false
                    seek(position + 8L)
                    readLong().also { if (it < 16L) return false }
                }

                else -> {
                    compactSize.also { if (it < 8L) return false }
                }
            }
        if (boxSize > size - position) return false
        position += boxSize
    }
    return true
}

private fun RandomAccessFile.hasIntactWebm(size: Long): Boolean {
    val header = elementAt(0L, size) ?: return false
    var position = header.end ?: return false
    if (position > size) return false
    val segment = elementAt(position, size)?.takeIf { it.id == WEBM_SEGMENT } ?: return false
    val end = segment.end ?: size
    if (end > size) return false
    position = segment.dataStart
    while (position < end) {
        val element = elementAt(position, end) ?: return false
        if (element.id !in webmSegmentChildren) return false
        // An element of unknown size ends where a parser finds the next one, which this check does not do.
        val next = element.end ?: return true
        if (next > end) return false
        if (element.id == WEBM_CLUSTER && next - element.dataStart <= MAX_WEBM_CLUSTER_BYTES) {
            val cluster = ByteArray((next - element.dataStart).toInt())
            seek(element.dataStart)
            readFully(cluster)
            if (!cluster.hasIntactClusterChildren()) return false
        }
        position = next
    }
    return true
}

private fun ByteArray.hasIntactClusterChildren(): Boolean {
    var position = 0
    while (position < size) {
        val element = elementAt(position) ?: return false
        if (element.id !in webmClusterChildren) return false
        val end = element.end ?: return true
        if (end > size) return false
        position = end.toInt()
    }
    return true
}

/** An EBML element. [end] is null when the element does not declare its size. */
private class EbmlElement(
    val id: Long,
    val dataStart: Long,
    val end: Long?,
)

private fun RandomAccessFile.elementAt(
    position: Long,
    limit: Long,
): EbmlElement? {
    val header = ByteArray(minOf(12L, limit - position).toInt())
    seek(position)
    readFully(header)
    val element = header.elementAt(0) ?: return null
    return EbmlElement(element.id, position + element.dataStart, element.end?.plus(position))
}

private fun ByteArray.elementAt(position: Int): EbmlElement? {
    val idLength = variableLengthAt(position)?.takeIf { it <= 4 } ?: return null
    var id = 0L
    repeat(idLength) { id = (id shl 8) or (this[position + it].toLong() and 0xFFL) }
    val sizePosition = position + idLength
    val sizeLength = variableLengthAt(sizePosition) ?: return null
    var size = this[sizePosition].toLong() and (0xFFL shr sizeLength)
    for (index in 1 until sizeLength) size = (size shl 8) or (this[sizePosition + index].toLong() and 0xFFL)
    val dataStart = sizePosition.toLong() + sizeLength
    val unknown = size == (1L shl (7 * sizeLength)) - 1L
    return EbmlElement(id, dataStart, if (unknown) null else dataStart + size)
}

private fun ByteArray.variableLengthAt(position: Int): Int? {
    if (position >= size) return null
    val length = (this[position].toInt() and 0xFF).countLeadingZeroBits() - 23
    return length.takeIf { it <= 8 && position + it <= size }
}
