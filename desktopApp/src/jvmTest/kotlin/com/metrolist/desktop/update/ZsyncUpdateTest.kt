/**
 * Metrolist Project (C) 2026
 * Licensed under GPL-3.0 | See git history for contributors
 */

package com.metrolist.desktop.update

import com.sun.net.httpserver.HttpExchange
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.runBlocking
import java.net.InetAddress
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class ZsyncUpdateTest {
    @Test
    fun parsesZsyncmakeFixtureAndMd4Vectors() {
        val target = fixture("target.bin")
        val control = parseZsyncControlFile(fixture("target.bin.zsync"))

        assertEquals("0.6.6", control.version)
        assertEquals("target.bin", control.filename)
        assertEquals(2048, control.blocksize)
        assertEquals(target.size.toLong(), control.length)
        assertEquals(ZsyncHashLengths(seqMatches = 1, rsumBytes = 2, checksumBytes = 5), control.hashLengths)
        assertEquals(listOf("target.bin"), control.urls)
        assertEquals("becb048499075b4d7f31951763e8fd5d5a3341b3", control.sha1)
        assertEquals(6, control.blocks.size)
        assertEquals("31d6cfe0d16ae931b73c59d7e0c089c0", md4(ByteArray(0)).toHex())
        assertEquals("a448017aaf21d8525fc10ae87aa6729d", md4("abc".encodeToByteArray()).toHex())
    }

    @Test
    fun assemblesFromMatchingBlocksAndDownloadsOnlyMissingRanges() =
        runBlocking {
            val target = fixture("target.bin")
            val control = parseZsyncControlFile(fixture("target.bin.zsync"))
            val directory = Files.createTempDirectory("metrolist-zsync-test-")
            val source = directory.resolve("old.AppImage")
            val destination = directory.resolve("new.AppImage")
            val block = control.blocksize
            val sourceBytes =
                ByteArray(17) { 0x33 } +
                    target.copyOfRange(0, block) +
                    ByteArray(block) { 0x5A } +
                    target.copyOfRange(block * 3, block * 4)
            Files.write(source, sourceBytes)

            val requests = Collections.synchronizedList(mutableListOf<Pair<Long, Long>>())
            val server = rangeServer(target, requests)
            try {
                val progress = mutableListOf<Pair<Long, Long>>()
                assembleZsync(
                    control = control,
                    source = source,
                    destination = destination,
                    dataUrl = "http://127.0.0.1:${server.address.port}/target.bin",
                    onCall = {},
                    onProgress = { known, total -> progress.add(known to total) },
                )

                assertContentEquals(target, Files.readAllBytes(destination))
                assertEquals(listOf(2048L to 11019L), requests.toList())
                assertEquals(0L to 11020L, progress.first())
                assertEquals(4096L to 11020L, progress[1])
                assertEquals(11020L to 11020L, progress.last())
                assertTrue(progress.zipWithNext().all { (previous, next) -> next.first >= previous.first })
            } finally {
                server.stop(0)
                directory.toFile().deleteRecursively()
            }
        }

    @Test
    fun assemblesWithProductionSequentialBlockMatching() =
        runBlocking {
            val target = fixture("target.bin")
            val control = parseZsyncControlFile(fixture("target-seq2.zsync"))
            assertEquals("0.6.2", control.version)
            assertEquals(ZsyncHashLengths(seqMatches = 2, rsumBytes = 2, checksumBytes = 5), control.hashLengths)
            val directory = Files.createTempDirectory("metrolist-zsync-seq2-test-")
            val source = directory.resolve("old.AppImage")
            val destination = directory.resolve("new.AppImage")
            val block = control.blocksize
            val sourceBytes = ByteArray(17) { 0x33 } + target.copyOfRange(0, block * 2)
            Files.write(source, sourceBytes)

            val requests = Collections.synchronizedList(mutableListOf<Pair<Long, Long>>())
            val server = rangeServer(target, requests)
            try {
                val progress = mutableListOf<Pair<Long, Long>>()
                assembleZsync(
                    control = control,
                    source = source,
                    destination = destination,
                    dataUrl = "http://127.0.0.1:${server.address.port}/target.bin",
                    onCall = {},
                    onProgress = { known, total -> progress.add(known to total) },
                )

                assertContentEquals(target, Files.readAllBytes(destination))
                assertEquals(listOf(block * 2L to target.size - 1L), requests.toList())
                assertEquals(4096L to 11020L, progress[1])
                assertEquals(11020L to 11020L, progress.last())
            } finally {
                server.stop(0)
                directory.toFile().deleteRecursively()
            }
        }

    @Test
    fun rejectsServerThatIgnoresRangeRequests() =
        runBlocking {
            val target = fixture("target.bin")
            val control = parseZsyncControlFile(fixture("target.bin.zsync"))
            val directory = Files.createTempDirectory("metrolist-zsync-range-test-")
            val source = directory.resolve("old.AppImage")
            val destination = directory.resolve("new.AppImage")
            Files.write(source, target.copyOfRange(0, control.blocksize))

            val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
            server.createContext("/target.bin") { exchange ->
                exchange.responseHeaders.add("Content-Type", "application/octet-stream")
                exchange.sendResponseHeaders(200, target.size.toLong())
                exchange.responseBody.use { it.write(target) }
                exchange.close()
            }
            server.start()
            try {
                assertFailsWith<IllegalStateException> {
                    assembleZsync(
                        control = control,
                        source = source,
                        destination = destination,
                        dataUrl = "http://127.0.0.1:${server.address.port}/target.bin",
                        onCall = {},
                        onProgress = { _, _ -> },
                    )
                }
                Unit
            } finally {
                server.stop(0)
                directory.toFile().deleteRecursively()
            }
        }

    private fun fixture(name: String): ByteArray =
        checkNotNull(javaClass.getResourceAsStream("/update/$name")) { "Missing zsync fixture $name" }.use { it.readBytes() }

    private fun rangeServer(
        target: ByteArray,
        requests: MutableList<Pair<Long, Long>>,
    ): HttpServer {
        val server = HttpServer.create(InetSocketAddress(InetAddress.getLoopbackAddress(), 0), 0)
        server.createContext("/target.bin") { exchange ->
            serveRange(exchange, target, requests)
        }
        server.start()
        return server
    }

    private fun serveRange(
        exchange: HttpExchange,
        target: ByteArray,
        requests: MutableList<Pair<Long, Long>>,
    ) {
        try {
            val range = exchange.requestHeaders.getFirst("Range")
            val match = range?.let(RANGE::matchEntire)
            if (match == null) {
                exchange.sendResponseHeaders(200, target.size.toLong())
                exchange.responseBody.use { it.write(target) }
                return
            }
            val start = match.groupValues[1].toLong()
            val end = match.groupValues[2].toLong()
            check(start in 0 until target.size && end in start until target.size.toLong())
            requests.add(start to end)
            val length = (end - start + 1).toInt()
            exchange.responseHeaders.add("Content-Range", "bytes $start-$end/${target.size}")
            exchange.sendResponseHeaders(206, length.toLong())
            exchange.responseBody.use { it.write(target, start.toInt(), length) }
        } finally {
            exchange.close()
        }
    }

    private fun ByteArray.toHex(): String = joinToString("") { (it.toInt() and 0xFF).toString(16).padStart(2, '0') }

    private companion object {
        val RANGE = Regex("""bytes=(\d+)-(\d+)""")
    }
}
