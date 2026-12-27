package com.metrolist.shared.cast

import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer

// YouTube serves AAC as fragmented (DASH) MP4. Small DLNA renderers, internet radios in particular, accept the track but
// never start playing it, so the samples are moved, without re-encoding, into a plain MP4 with its index at the front.

private const val MOVIE_TIMESCALE = 1_000L
private const val MAX_INDEX_BOX_BYTES = 8L * 1024 * 1024
private const val MAX_MP4_BYTES = 0xFFFF_FFFFL

// Over six hours of AAC. A fragment can declare far more samples than it has bytes, so the count is capped up front.
private const val MAX_SAMPLES = 1 shl 20

// Real files hold two boxes per fragment. Tiny boxes by the million would otherwise exhaust the heap.
private const val MAX_BOXES = 1 shl 14

/** A box inside an in-memory parent; [start] is the first payload byte and [end] is exclusive. */
private class Box(
    val type: String,
    val headerStart: Int,
    val start: Int,
    val end: Int,
)

private class TopBox(
    val type: String,
    val offset: Long,
    val headerSize: Int,
    val size: Long,
)

/** Consecutive samples that stay together in the output. */
private class Chunk(
    val sourceOffset: Long,
    var length: Long = 0L,
    var samples: Int = 0,
    var duration: Long = 0L,
)

private class SourceTrack(
    val id: Int,
    val timescale: Long,
    val language: Int,
    val handler: ByteArray,
    val mediaHeader: ByteArray,
    val dataInformation: ByteArray,
    val sampleDescription: ByteArray,
    val defaultDuration: Long,
    val defaultSize: Long,
)

private class SampleTable {
    var count = 0
        private set
    private var sizes = IntArray(4_096)
    private var durations = IntArray(4_096)

    fun add(
        size: Int,
        duration: Int,
    ) {
        if (count == sizes.size) {
            sizes = sizes.copyOf(count * 2)
            durations = durations.copyOf(count * 2)
        }
        sizes[count] = size
        durations[count] = duration
        count++
    }

    fun size(index: Int) = sizes[index]

    fun duration(index: Int) = durations[index]
}

/** True for an MP4 whose samples are spread over movie fragments. */
internal fun isFragmentedMp4(file: File): Boolean =
    RandomAccessFile(file, "r").use { source ->
        val boxes = topBoxes(source)
        boxes.firstOrNull()?.type == "ftyp" && boxes.any { it.type == "moof" }
    }

/** Writes the single audio track of the fragmented MP4 [source] to [target] as a progressive MP4. */
internal fun writeProgressiveMp4(
    source: File,
    target: File,
    ensureActive: () -> Unit = {},
) {
    RandomAccessFile(source, "r").use { input ->
        val boxes = topBoxes(input)
        val movie = boxes.firstOrNull { it.type == "moov" } ?: error("MP4 has no movie header")
        val track = readTrack(readBox(input, movie))
        val samples = SampleTable()
        val chunks = ArrayList<Chunk>()
        boxes.filter { it.type == "moof" }.forEach { fragment ->
            ensureActive()
            readFragment(readBox(input, fragment), fragment.offset, track, samples, chunks)
        }
        check(samples.count > 0) { "MP4 fragments hold no samples" }
        chunks.forEach { check(it.sourceOffset >= 0L && it.sourceOffset + it.length <= input.length()) { "MP4 sample data is truncated" } }

        val fileType = box("ftyp", "M4A ".ascii(), ints(0x200), "M4A mp42isom".ascii())
        val mediaLength = chunks.sumOf { it.length }
        // The index size does not depend on the offsets it holds, so build it once to learn where the media starts.
        val indexSize = movieBox(track, samples, chunks, firstSampleOffset = 0L).size
        val mediaStart = fileType.size + indexSize + 8L
        // Chunk offsets are 32-bit, and they count the index in front of the media.
        check(mediaStart + mediaLength <= MAX_MP4_BYTES) { "MP4 is too large" }
        val movieHeader = movieBox(track, samples, chunks, firstSampleOffset = mediaStart)

        target.outputStream().buffered().use { output ->
            output.write(fileType)
            output.write(movieHeader)
            output.write(ints((mediaLength + 8L).toInt()))
            output.write("mdat".ascii())
            val buffer = ByteArray(64 * 1024)
            chunks.forEach { chunk ->
                input.seek(chunk.sourceOffset)
                var remaining = chunk.length
                while (remaining > 0L) {
                    ensureActive()
                    val count = minOf(buffer.size.toLong(), remaining).toInt()
                    input.readFully(buffer, 0, count)
                    output.write(buffer, 0, count)
                    remaining -= count
                }
            }
        }
    }
}

private fun topBoxes(source: RandomAccessFile): List<TopBox> {
    val boxes = ArrayList<TopBox>()
    val length = source.length()
    var offset = 0L
    while (offset + 8L <= length) {
        source.seek(offset)
        var size = source.readInt().toLong() and 0xFFFF_FFFFL
        val type = ByteArray(4).also(source::readFully).toString(Charsets.ISO_8859_1)
        var headerSize = 8
        if (size == 1L) {
            size = source.readLong()
            headerSize = 16
        } else if (size == 0L) {
            size = length - offset
        }
        if (size < headerSize || size > length - offset) break
        check(boxes.size < MAX_BOXES) { "MP4 has too many boxes" }
        boxes += TopBox(type, offset, headerSize, size)
        offset += size
    }
    return boxes
}

/** The payload of a top-level index box. */
private fun readBox(
    source: RandomAccessFile,
    box: TopBox,
): ByteArray {
    check(box.size <= MAX_INDEX_BOX_BYTES) { "MP4 index box is too large" }
    source.seek(box.offset + box.headerSize)
    return ByteArray((box.size - box.headerSize).toInt()).also(source::readFully)
}

private fun ByteArray.children(
    from: Int = 0,
    to: Int = size,
): List<Box> {
    val result = ArrayList<Box>()
    var position = from
    while (position + 8 <= to) {
        val size = int(position)
        if (size < 8 || size > to - position) break
        check(result.size < MAX_BOXES) { "MP4 has too many boxes" }
        result += Box(String(this, position + 4, 4, Charsets.ISO_8859_1), position, position + 8, position + size)
        position += size
    }
    return result
}

private fun ByteArray.children(parent: Box) = children(parent.start, parent.end)

private fun ByteArray.child(
    parent: Box,
    type: String,
): Box = children(parent).firstOrNull { it.type == type } ?: error("MP4 has no $type box")

private fun ByteArray.whole(box: Box) = copyOfRange(box.headerStart, box.end)

private fun ByteArray.int(position: Int): Int = ByteBuffer.wrap(this, position, 4).int

private fun ByteArray.uint(position: Int): Long = int(position).toLong() and 0xFFFF_FFFFL

private fun ByteArray.long(position: Int): Long = ByteBuffer.wrap(this, position, 8).long

private fun readTrack(movie: ByteArray): SourceTrack {
    val boxes = movie.children()
    val track = boxes.singleOrNull { it.type == "trak" } ?: error("MP4 must hold exactly one track")
    val header = movie.child(track, "tkhd")
    val id = movie.int(header.start + if (movie[header.start].toInt() == 1) 20 else 12)
    val media = movie.child(track, "mdia")
    val mediaHeader = movie.child(media, "mdhd")
    val longTimes = movie[mediaHeader.start].toInt() == 1
    val timescale = movie.uint(mediaHeader.start + if (longTimes) 20 else 12)
    check(timescale > 0L) { "MP4 has no timescale" }
    val languageAt = mediaHeader.start + if (longTimes) 32 else 20
    val language = ((movie[languageAt].toInt() and 0xFF) shl 8) or (movie[languageAt + 1].toInt() and 0xFF)
    val handler = movie.child(media, "hdlr")
    check(String(movie, handler.start + 8, 4, Charsets.ISO_8859_1) == "soun") { "MP4 track is not audio" }
    val information = movie.child(media, "minf")
    val table = movie.child(information, "stbl")
    check(movie.children(track).none { it.type == "edts" }) { "MP4 edit lists are not supported" }
    val tableBoxes = movie.children(table)
    check(
        listOf("stts", "stsc", "stsz", "stco", "co64").none { type ->
            val box = tableBoxes.firstOrNull { it.type == type } ?: return@none false
            movie.uint(box.start + 4) != 0L
        },
    ) { "MP4 initial sample tables are not supported" }
    val defaults =
        boxes
            .firstOrNull { it.type == "mvex" }
            ?.let { extends -> movie.children(extends).firstOrNull { it.type == "trex" && movie.int(it.start + 4) == id } }
    val defaultDescription = defaults?.let { movie.uint(it.start + 8) } ?: 1L
    check(defaultDescription == 1L) { "MP4 default sample description is not supported" }
    return SourceTrack(
        id = id,
        timescale = timescale,
        language = language,
        handler = movie.whole(handler),
        mediaHeader = movie.whole(movie.child(information, "smhd")),
        dataInformation = movie.whole(movie.child(information, "dinf")),
        sampleDescription = movie.whole(movie.child(table, "stsd")),
        defaultDuration = defaults?.let { movie.uint(it.start + 12) } ?: 0L,
        defaultSize = defaults?.let { movie.uint(it.start + 16) } ?: 0L,
    )
}

private fun readFragment(
    fragment: ByteArray,
    fragmentOffset: Long,
    track: SourceTrack,
    samples: SampleTable,
    chunks: MutableList<Chunk>,
) {
    fragment.children().filter { it.type == "traf" }.forEach { trackFragment ->
        val header = fragment.child(trackFragment, "tfhd")
        val headerFlags = fragment.int(header.start) and 0xFF_FFFF
        if (fragment.int(header.start + 4) != track.id) return@forEach
        var cursor = header.start + 8
        var base = fragmentOffset
        var defaultDuration = track.defaultDuration
        var defaultSize = track.defaultSize
        var description = 1L
        if (headerFlags and 0x000001 != 0) {
            base = fragment.long(cursor)
            cursor += 8
        }
        if (headerFlags and 0x000002 != 0) {
            description = fragment.uint(cursor)
            cursor += 4
        }
        check(description == 1L) { "MP4 fragment selects an unsupported sample description" }
        if (headerFlags and 0x000008 != 0) {
            defaultDuration = fragment.uint(cursor)
            cursor += 4
        }
        if (headerFlags and 0x000010 != 0) defaultSize = fragment.uint(cursor)

        var dataPosition = base
        fragment.children(trackFragment).filter { it.type == "trun" }.forEach { run ->
            val flags = fragment.int(run.start) and 0xFF_FFFF
            val count = fragment.int(run.start + 4)
            var position = run.start + 8
            if (flags and 0x000001 != 0) {
                dataPosition = base + fragment.int(position)
                position += 4
            }
            if (flags and 0x000004 != 0) position += 4
            check(count <= MAX_SAMPLES - samples.count) { "MP4 has too many samples" }
            var chunk: Chunk? = null
            repeat(count) {
                var duration = defaultDuration
                var size = defaultSize
                if (flags and 0x000100 != 0) {
                    duration = fragment.uint(position)
                    position += 4
                }
                if (flags and 0x000200 != 0) {
                    size = fragment.uint(position)
                    position += 4
                }
                if (flags and 0x000400 != 0) position += 4
                if (flags and 0x000800 != 0) {
                    check(fragment.int(position) == 0) { "Audio samples with composition offsets are not supported" }
                    position += 4
                }
                check(size in 1L..MAX_INDEX_BOX_BYTES && duration in 0L..Int.MAX_VALUE) { "Invalid MP4 sample" }
                // About a second per chunk, the interleaving ordinary MP4 writers use.
                val current =
                    chunk?.takeIf { it.duration < track.timescale } ?: Chunk(dataPosition).also {
                        chunk = it
                        chunks += it
                    }
                current.length += size
                current.samples++
                current.duration += duration
                samples.add(size.toInt(), duration.toInt())
                dataPosition += size
            }
        }
    }
}

private fun movieBox(
    track: SourceTrack,
    samples: SampleTable,
    chunks: List<Chunk>,
    firstSampleOffset: Long,
): ByteArray {
    val mediaDuration = chunks.sumOf { it.duration }
    val movieDuration = mediaDuration * MOVIE_TIMESCALE / track.timescale
    check(mediaDuration <= 0xFFFF_FFFFL) { "MP4 is too long" }
    val matrix = ints(0x10000, 0, 0, 0, 0x10000, 0, 0, 0, 0x40000000)

    val durationRuns = ArrayList<Pair<Int, Int>>()
    for (index in 0 until samples.count) {
        val last = durationRuns.lastOrNull()
        if (last != null && last.second == samples.duration(index)) {
            durationRuns[durationRuns.lastIndex] = last.first + 1 to last.second
        } else {
            durationRuns += 1 to samples.duration(index)
        }
    }
    val chunkRuns = chunks.indices.filter { it == 0 || chunks[it].samples != chunks[it - 1].samples }
    var offset = firstSampleOffset
    val offsets =
        IntArray(chunks.size) { index ->
            offset.toInt().also { offset += chunks[index].length }
        }

    val sampleTable =
        box(
            "stbl",
            track.sampleDescription,
            box("stts", ints(0, durationRuns.size), ints(*durationRuns.flatMap { listOf(it.first, it.second) }.toIntArray())),
            box("stsc", ints(0, chunkRuns.size), ints(*chunkRuns.flatMap { listOf(it + 1, chunks[it].samples, 1) }.toIntArray())),
            box("stsz", ints(0, 0, samples.count), ints(*IntArray(samples.count, samples::size))),
            box("stco", ints(0, chunks.size), ints(*offsets)),
        )
    val media =
        box(
            "mdia",
            box("mdhd", ints(0, 0, 0, track.timescale.toInt(), mediaDuration.toInt(), track.language shl 16)),
            track.handler,
            box("minf", track.mediaHeader, track.dataInformation, sampleTable),
        )
    val trackHeader =
        box(
            "tkhd",
            ints(0x000007, 0, 0, 1, 0, movieDuration.toInt(), 0, 0, 0, 0x01000000),
            matrix,
            ints(0, 0),
        )
    val movieHeader =
        box(
            "mvhd",
            ints(0, 0, 0, MOVIE_TIMESCALE.toInt(), movieDuration.toInt(), 0x10000, 0x01000000, 0, 0),
            matrix,
            ints(0, 0, 0, 0, 0, 0, 2),
        )
    return box("moov", movieHeader, box("trak", trackHeader, media))
}

private fun box(
    type: String,
    vararg parts: ByteArray,
): ByteArray {
    val bytes = ByteArrayOutputStream()
    val output = DataOutputStream(bytes)
    output.writeInt(8 + parts.sumOf { it.size })
    output.write(type.ascii())
    parts.forEach(output::write)
    return bytes.toByteArray()
}

private fun ints(vararg values: Int): ByteArray {
    val buffer = ByteBuffer.allocate(values.size * 4)
    values.forEach(buffer::putInt)
    return buffer.array()
}

private fun String.ascii() = toByteArray(Charsets.US_ASCII)
