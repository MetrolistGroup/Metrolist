package com.metrolist.shared.cast

import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.nio.ByteBuffer

// YouTube serves AAC as fragmented (DASH) MP4. Small DLNA renderers, internet radios in particular, accept the track but
// never start playing it, so they get the same samples behind a plain MP4 index.

private const val MOVIE_TIMESCALE = 1_000L
private const val WINDOW_BYTES = 4 * 1024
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

/**
 * A progressive MP4 made of a new [header] and byte ranges of the fragmented source, so the proxy can serve it without
 * storing a copy. The [runs] of sample data are in source order.
 */
internal class ProgressiveMp4(
    val header: ByteArray,
    private val runs: List<ByteRange>,
) {
    val length: Long = header.size + runs.sumOf { it.length }

    /** The source bytes that hold the sample data of [range], or null when the header covers all of it. */
    fun sourceRange(range: ByteRange): ByteRange? {
        if (range.endInclusive < header.size) return null
        return ByteRange(sourceOffset(maxOf(range.start, header.size.toLong())), sourceOffset(range.endInclusive))
    }

    /** Passes on the sample data among [count] source bytes read from [position], without the fragment headers between it. */
    fun copySamples(
        position: Long,
        count: Int,
        write: (offset: Int, count: Int) -> Unit,
    ) {
        val end = position + count
        // The first run that ends behind the position.
        var index = runs.binarySearch { if (it.endInclusive < position) -1 else 1 }.inv()
        while (index < runs.size && runs[index].start < end) {
            val run = runs[index++]
            val from = maxOf(run.start, position)
            write((from - position).toInt(), (minOf(run.endInclusive + 1L, end) - from).toInt())
        }
    }

    private fun sourceOffset(position: Long): Long {
        var remaining = position - header.size
        runs.forEach { run ->
            if (remaining < run.length) return run.start + remaining
            remaining -= run.length
        }
        error("Position is outside the MP4")
    }
}

/**
 * Builds the progressive form of the MP4 behind [read], or returns null when it is not fragmented. Only the index boxes
 * are read. The segment index of YouTube's files locates every fragment, so these reads run in parallel.
 */
internal suspend fun readProgressiveMp4(
    length: Long,
    maxFragments: Int = Int.MAX_VALUE,
    read: (offset: Long, count: Int) -> ByteArray,
): ProgressiveMp4? {
    val reader = BoxReader(length, read)
    var movie: ByteArray? = null
    var position = 0L
    while (position < length) {
        val box = reader.box(position)
        check(position > 0L || box.type == "ftyp") { "File is not an MP4" }
        when (box.type) {
            "moov" -> {
                movie = reader.payload(box)
                if (movie.children().none { it.type == "mvex" }) return null
            }

            "sidx", "moof" -> {
                break
            }
        }
        position += box.size
    }
    if (position >= length) return null
    val track = readTrack(movie ?: error("MP4 has no movie header"))
    val index = reader.box(position)
    val segments =
        if (index.type == "sidx") {
            segmentOffsets(reader.payload(index), position + index.size)
        } else {
            listOf(position)
        }
    // The last offset only marks where the final segment ends.
    check(segments.size - 1 <= maxFragments) { "MP4 has too many fragments" }
    check(segments.last() <= length) { "MP4 is truncated" }
    val fragments =
        coroutineScope {
            segments
                .mapIndexed { number, start ->
                    async { readFragments(BoxReader(length, read), start, segments.getOrElse(number + 1) { length }) }
                }.awaitAll()
        }.flatten()

    val samples = SampleTable()
    val chunks = ArrayList<Chunk>()
    fragments.forEach { (box, payload) -> readFragment(payload, box, track, samples, chunks) }
    check(samples.count > 0) { "MP4 fragments hold no samples" }

    val runs = ArrayList<ByteRange>()
    chunks.forEach { chunk ->
        val last = runs.lastOrNull()
        check(last == null || chunk.sourceOffset > last.endInclusive) { "MP4 samples are out of order" }
        val end = chunk.sourceOffset + chunk.length - 1L
        check(end < length) { "MP4 sample data is truncated" }
        if (last?.endInclusive == chunk.sourceOffset - 1L) {
            runs[runs.lastIndex] = ByteRange(last.start, end)
        } else {
            runs += ByteRange(chunk.sourceOffset, end)
        }
    }

    val fileType = box("ftyp", "M4A ".ascii(), ints(0x200), "M4A mp42isom".ascii())
    val mediaLength = runs.sumOf { it.length }
    // The index size does not depend on the offsets it holds, so build it once to learn where the media starts.
    val mediaStart = fileType.size + movieBox(track, samples, chunks, firstSampleOffset = 0L).size + 8L
    // Chunk offsets are 32-bit, and they count the index in front of the media.
    check(mediaStart + mediaLength <= MAX_MP4_BYTES) { "MP4 is too large" }
    val movieHeader = movieBox(track, samples, chunks, firstSampleOffset = mediaStart)
    return ProgressiveMp4(fileType + movieHeader + ints((mediaLength + 8L).toInt()) + "mdat".ascii(), runs)
}

/** Reads boxes through a small window, because a fragment header and the media header behind it fit in one request. */
private class BoxReader(
    private val length: Long,
    private val read: (offset: Long, count: Int) -> ByteArray,
) {
    private var windowStart = 0L
    private var window = ByteArray(0)

    fun box(offset: Long): TopBox {
        val header = bytes(offset, minOf(16L, length - offset).toInt())
        check(header.size >= 8) { "MP4 is truncated" }
        var size = header.uint(0)
        var headerSize = 8
        if (size == 1L) {
            check(header.size == 16) { "MP4 is truncated" }
            size = header.long(8)
            headerSize = 16
        } else if (size == 0L) {
            size = length - offset
        }
        check(size in headerSize..length - offset) { "MP4 is truncated" }
        return TopBox(String(header, 4, 4, Charsets.ISO_8859_1), offset, headerSize, size)
    }

    fun payload(box: TopBox): ByteArray {
        check(box.size <= MAX_INDEX_BOX_BYTES) { "MP4 index box is too large" }
        return bytes(box.offset + box.headerSize, (box.size - box.headerSize).toInt())
    }

    private fun bytes(
        offset: Long,
        count: Int,
    ): ByteArray {
        if (offset < windowStart || offset + count > windowStart + window.size) {
            window = read(offset, minOf(maxOf(count, WINDOW_BYTES).toLong(), length - offset).toInt())
            windowStart = offset
        }
        val from = (offset - windowStart).toInt()
        return window.copyOfRange(from, from + count)
    }
}

/** Where each segment listed in a segment index starts, plus the end of the last one when bytes may follow it. */
private fun segmentOffsets(
    index: ByteArray,
    indexEnd: Long,
): List<Long> {
    val longTimes = index[0].toInt() == 1
    var offset = indexEnd + if (longTimes) index.long(20) else index.uint(16)
    val countAt = if (longTimes) 30 else 22
    val count = index.int(countAt - 2) and 0xFFFF
    return buildList {
        repeat(count) { number ->
            add(offset)
            offset += index.uint(countAt + 2 + number * 12) and 0x7FFF_FFFFL
        }
        add(offset)
    }
}

private fun readFragments(
    reader: BoxReader,
    start: Long,
    end: Long,
): List<Pair<TopBox, ByteArray>> {
    val fragments = ArrayList<Pair<TopBox, ByteArray>>()
    var position = start
    var boxes = 0
    while (position < end) {
        check(boxes++ < MAX_BOXES) { "MP4 has too many boxes" }
        val box = reader.box(position)
        if (box.type == "moof") fragments += box to reader.payload(box)
        position += box.size
    }
    check(position == end) { "MP4 segment index does not match its fragments" }
    return fragments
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
        listOf("stts", "stsc", "stco", "co64").none { type ->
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
    box: TopBox,
    track: SourceTrack,
    samples: SampleTable,
    chunks: MutableList<Chunk>,
) {
    fragment.children().filter { it.type == "traf" }.forEachIndexed { number, trackFragment ->
        val header = fragment.child(trackFragment, "tfhd")
        val headerFlags = fragment.int(header.start) and 0xFF_FFFF
        if (fragment.int(header.start + 4) != track.id) return@forEachIndexed
        check(number == 0 || headerFlags and 0x020001 != 0) { "MP4 fragment has no data base" }
        var cursor = header.start + 8
        var base = box.offset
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
            check(count in 0..MAX_SAMPLES - samples.count) { "MP4 has too many samples" }
            check(dataPosition >= box.offset + box.size) { "MP4 sample data overlaps its index" }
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
    check(mediaDuration in 1L..0xFFFF_FFFFL) { "MP4 has an invalid duration" }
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
