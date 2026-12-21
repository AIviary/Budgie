package io.github.oorgalorg.budgie

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

/**
 * cancelLive runs on the main thread and cancels a segmenter that was handed over
 * (docs/specs/03-live-transcription.md, "Stop, cancel and abort"), so [LiveSegmenter.cancel] must
 * not wait for a feed that holds the segmenter's lock; the feed carries the cancel out.
 */
internal class LiveSegmenterCancelTest {

    @Test fun `cancel returns at once during a feed, and the feed closes the segmenter when it ends`() {
        val detector = FakeDetector()
        detector.speechSegment(16_000..71_999)
        val inDecode = CountDownLatch(1)
        val release = CountDownLatch(1)
        val part = CompletableFuture<String?>()
        val decode: (FloatArray) -> Future<String?> = {
            inDecode.countDown()
            release.await()
            part
        }
        val closed = AtomicInteger()
        val segmenter = LiveSegmenter(detector, onClosed = { closed.incrementAndGet() }, decode = decode)
        val feeder = thread(name = "test-feed") {
            val buf = FloatArray(1600)
            var fed = 0
            while (fed < 96_000) {
                segmenter.feed(buf)
                fed += buf.size
            }
        }
        try {
            assertTrue(inDecode.await(5, TimeUnit.SECONDS))
            val cancelled = CountDownLatch(1)
            thread(name = "test-main") { segmenter.cancel(); cancelled.countDown() }
            assertTrue("cancel waited for the feed", cancelled.await(2, TimeUnit.SECONDS))
            assertEquals("not closed while the feed holds the lock", 0, closed.get())
        } finally {
            release.countDown()
            feeder.join(5_000)
        }
        assertEquals(1, closed.get())
        assertTrue("the part handed out during the feed is cancelled", part.isCancelled)
        assertEquals(0, segmenter.heldSamples)
        assertEquals(LiveSegmenter.Result.Failed, segmenter.finish())
        assertEquals(1, closed.get())
    }
}
