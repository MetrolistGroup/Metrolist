package com.metrolist.shared.playback.ffmpeg

import com.metrolist.innertubex.sabr.SabrChunk
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.flow
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class SabrInputStreamPartialSegmentTest {
    /** An unfinished segment must be readable at once, and a restart inside it must ask for that segment again. */
    @Test
    fun unfinishedSegmentIsReadableAndRequestedAgainAfterARestart() {
        val starts = LinkedBlockingQueue<Long>()
        val stream =
            SabrInputStream(
                mediaSize = 10,
                streamFactory = { startMs, _ ->
                    flow {
                        starts += startMs
                        emit(SabrChunk(byteArrayOf(1, 2), 0, true, null, null, null))
                        emit(SabrChunk(byteArrayOf(3, 4), 2, false, 1, 0, 5_000, isSegmentEnd = false))
                        awaitCancellation()
                    }
                },
            )
        stream.use {
            val buffer = ByteArray(4)
            var count = 0
            while (count < 4) count += it.read(buffer, count, 4 - count)
            assertContentEquals(byteArrayOf(1, 2, 3, 4), buffer)
            assertEquals(0L, starts.poll(5, TimeUnit.SECONDS))
            it.suspendProducer()
            it.resumeProducer(0)
            assertEquals(0L, starts.poll(5, TimeUnit.SECONDS))
        }
    }
}
