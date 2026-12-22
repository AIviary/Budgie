package io.github.oorgalorg.budgie

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

/**
 * The capture buffer and the live-segmenter thread, from docs/specs/03-live-transcription.md
 * ("The live feed", "Stop, cancel and abort" and "Tests (JVM)").
 */
internal class LiveCaptureTest {

    /** Records what it is fed; can block inside [feed] or throw from it. */
    private class Sink(
        private val blockFeed: Boolean = false,
        private val throwOnFeed: Throwable? = null,
    ) : LiveSink {
        val samples = mutableListOf<Float>()
        val arrays = mutableListOf<FloatArray>()
        val lengths = mutableListOf<Int>()
        val threads = mutableSetOf<String>()
        val feeds = AtomicInteger()
        val cancels = AtomicInteger()
        val entered = CountDownLatch(1)
        private val unblock = CountDownLatch(1)

        fun unblock() = unblock.countDown()

        override fun feed(samples: FloatArray, length: Int) {
            feeds.incrementAndGet()
            entered.countDown()
            if (blockFeed) unblock.await()
            throwOnFeed?.let { throw it }
            synchronized(this) {
                threads += Thread.currentThread().name
                arrays += samples
                lengths += length
                for (i in 0 until length) this.samples += samples[i]
            }
        }

        override fun cancel() {
            cancels.incrementAndGet()
        }
    }

    /** Sample i of a test recording; never 0. */
    private fun value(i: Int) = i % 30_000 + 1

    /** Little-endian PCM16 of samples [from] until [from] + [count]. */
    private fun pcm(from: Int, count: Int) = ByteArray(count * 2).also { bytes ->
        for (k in 0 until count) {
            val v = value(from + k)
            bytes[2 * k] = (v and 0xFF).toByte()
            bytes[2 * k + 1] = (v shr 8).toByte()
        }
    }

    private fun expected(count: Int) = List(count) { value(it) / 32768f }

    /** Runs [block] on another thread; true if it returned within [ms]. */
    private fun returnsWithin(ms: Long, block: () -> Unit): Boolean {
        val worker = thread(name = "test-caller") { block() }
        worker.join(ms)
        return !worker.isAlive
    }

    /** Keeps appending small chunks, as a recorder would, until [done] or 5 s passed. */
    private fun appendUntil(capture: LiveCapture<*>, done: () -> Boolean) {
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        var next = 0
        while (!done() && System.nanoTime() < deadline) {
            capture.append(pcm(next, 160), 320)
            next += 160
            Thread.sleep(10)
        }
    }

    /** Fails the test if a thread ends with an uncaught exception while [block] runs. */
    private fun noUncaughtExceptions(block: () -> Unit) {
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        val uncaught = AtomicReference<Throwable?>()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught.compareAndSet(null, e) }
        try {
            block()
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(previous)
        }
        assertNull("uncaught: ${uncaught.get()}", uncaught.get())
    }

    // --- Order ---

    @Test fun `every appended sample reaches the sink once, in order, whatever the read sizes`() {
        val bytes = pcm(0, 20_000)
        val sizes = listOf(2, 4, 998, 1000, 6, 1602, 2, 640, 8)
        val capture = LiveCapture<Sink>()
        val sink = Sink()
        // The recorder's buffer is reused and longer than each read.
        val buf = ByteArray(2048)
        var pos = 0
        var i = 0
        fun appendNext() {
            val n = minOf(sizes[i++ % sizes.size], bytes.size - pos)
            buf.fill(0x55)
            bytes.copyInto(buf, 0, pos, pos + n)
            capture.append(buf, n)
            pos += n
        }
        repeat(4) { appendNext() } // recorded before the segmenter exists
        capture.startLive { sink }
        while (pos < bytes.size) appendNext()
        assertSame(sink, capture.takeSegmenter())
        assertEquals(expected(20_000), sink.samples)
        assertEquals(setOf("Budgie:segmenter"), sink.threads)
        assertEquals(0, sink.cancels.get())
    }

    // --- The reader never waits ---

    @Test fun `append returns at once while the sink is busy in feed`() {
        val capture = LiveCapture<Sink>()
        val sink = Sink(blockFeed = true)
        capture.startLive { sink }
        try {
            appendUntil(capture) { sink.entered.count == 0L }
            assertEquals(0L, sink.entered.count)
            assertTrue("append waited for the segmenter", returnsWithin(1_000) {
                repeat(100) { capture.append(pcm(it * 160, 160), 320) }
            })
        } finally {
            sink.unblock()
            capture.cancelLive()
            capture.joinLive(5_000)
        }
    }

    // --- Slices ---

    @Test fun `a backlog is fed in slices from one float buffer`() {
        val capture = LiveCapture<Sink>(sliceSamples = 4_000)
        val total = 5 * Audio.SAMPLE_RATE
        val bytes = pcm(0, total)
        var pos = 0
        while (pos < bytes.size) {
            val n = minOf(3_200, bytes.size - pos)
            capture.append(bytes.copyOfRange(pos, pos + n), n)
            pos += n
        }
        val sink = Sink()
        capture.startLive { sink }
        assertSame(sink, capture.takeSegmenter())
        assertEquals(expected(total), sink.samples)
        assertTrue("slices of ${sink.lengths.max()}", sink.lengths.all { it in 1..4_000 })
        assertTrue(sink.lengths.size >= total / 4_000)
        assertTrue("one buffer for the whole capture", sink.arrays.all { it === sink.arrays[0] })
    }

    // --- No segmenter ---

    @Test fun `when create gives no sink the thread ends and takeSegmenter is null`() {
        val capture = LiveCapture<Sink>()
        capture.startLive { null }
        capture.append(pcm(0, 1_000), 2_000)
        assertTrue(capture.joinLive(5_000))
        capture.append(pcm(1_000, 1_000), 2_000)
        assertNull(capture.takeSegmenter())
    }

    @Test fun `without startLive there is no thread to wait for`() {
        val capture = LiveCapture<Sink>()
        capture.append(pcm(0, 100), 200)
        assertTrue(capture.joinLive(1_000))
        assertNull(capture.takeSegmenter())
    }

    // --- takeSegmenter ---

    @Test fun `takeSegmenter hands over the sink once every stored sample was fed`() {
        val capture = LiveCapture<Sink>()
        val sink = Sink()
        capture.startLive { sink }
        appendUntil(capture) { sink.feeds.get() > 0 }
        val stored = capture.snapshot().size / 2
        capture.append(pcm(stored, 333), 666)
        assertSame(sink, capture.takeSegmenter())
        assertEquals(expected(stored + 333), sink.samples)
        assertTrue(capture.joinLive(1_000))
    }

    @Test fun `takeSegmenter gives up on a sink stuck in feed within its timeout`() {
        val capture = LiveCapture<Sink>(joinTimeoutMs = 300)
        val sink = Sink(blockFeed = true)
        capture.startLive { sink }
        try {
            appendUntil(capture) { sink.entered.count == 0L }
            capture.append(pcm(50_000, 1_000), 2_000)
            val start = System.nanoTime()
            val taken = capture.takeSegmenter()
            val ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
            assertNull(taken)
            assertTrue("took $ms ms", ms < 300 + 700)
        } finally {
            sink.unblock()
        }
        assertTrue(capture.joinLive(5_000))
        assertEquals("cancelled by the thread once it got to it", 1, sink.cancels.get())
        assertEquals("no feed after the stuck one", 1, sink.feeds.get())
    }

    // --- Errors on the segmenter thread (§5.1) ---

    @Test fun `an Error thrown by feed is caught, the sink cancelled once, and nothing handed over`() {
        noUncaughtExceptions {
            val capture = LiveCapture<Sink>()
            val sink = Sink(throwOnFeed = OutOfMemoryError("test"))
            capture.startLive { sink }
            appendUntil(capture) { sink.feeds.get() > 0 && capture.joinLive(10) }
            assertTrue(capture.joinLive(5_000))
            assertNull(capture.takeSegmenter())
            assertEquals(1, sink.cancels.get())
            assertEquals(1, sink.feeds.get())
        }
    }

    @Test fun `a create that throws is caught, and nothing handed over`() {
        noUncaughtExceptions {
            val capture = LiveCapture<Sink>()
            capture.startLive { throw UnsatisfiedLinkError("no VAD") }
            capture.append(pcm(0, 1_000), 2_000)
            assertTrue(capture.joinLive(5_000))
            assertNull(capture.takeSegmenter())
        }
    }

    // --- cancelLive ---

    @Test fun `cancelLive returns at once while create is blocked, and the late sink is cancelled, never fed`() {
        val capture = LiveCapture<Sink>()
        val sink = Sink()
        val inCreate = CountDownLatch(1)
        val release = CountDownLatch(1)
        capture.startLive { inCreate.countDown(); release.await(); sink }
        try {
            capture.append(pcm(0, 1_000), 2_000)
            assertTrue(inCreate.await(5, TimeUnit.SECONDS))
            assertTrue("cancelLive waited for create", returnsWithin(1_000) { capture.cancelLive() })
            capture.append(pcm(1_000, 1_000), 2_000)
        } finally {
            release.countDown()
        }
        assertTrue(capture.joinLive(5_000))
        assertEquals(1, sink.cancels.get())
        assertEquals(0, sink.feeds.get())
        assertNull(capture.takeSegmenter())
    }

    @Test fun `cancelLive returns at once while the sink is stuck in feed`() {
        val capture = LiveCapture<Sink>()
        val sink = Sink(blockFeed = true)
        capture.startLive { sink }
        try {
            appendUntil(capture) { sink.entered.count == 0L }
            assertTrue("cancelLive waited for feed", returnsWithin(1_000) { capture.cancelLive() })
        } finally {
            sink.unblock()
        }
        assertTrue(capture.joinLive(5_000))
        assertEquals(1, sink.cancels.get())
    }

    @Test fun `cancelLive after the handover cancels the sink that was handed over`() {
        val capture = LiveCapture<Sink>()
        val sink = Sink()
        capture.startLive { sink }
        capture.append(pcm(0, 1_000), 2_000)
        assertSame(sink, capture.takeSegmenter())
        assertEquals(0, sink.cancels.get())
        capture.cancelLive()
        assertEquals(1, sink.cancels.get())
    }

    // --- snapshot and drop ---

    @Test fun `snapshot holds what was appended, and drop empties the buffer`() {
        val capture = LiveCapture<Sink>(initialBytes = 4)
        val bytes = pcm(0, 4)
        capture.append(bytes, 2)
        assertArrayEquals(bytes.copyOfRange(0, 2), capture.snapshot())
        capture.append(bytes.copyOfRange(2, 8), 6)
        assertArrayEquals("grown past its first size", bytes, capture.snapshot())
        capture.drop()
        assertEquals(0, capture.snapshot().size)
    }

    // --- Review round 1 ---

    /** A sink that reports itself closed after its first feed, as a segmenter does after a failed part. */
    private class ClosingSink : LiveSink {
        val feeds = AtomicInteger()
        val cancels = AtomicInteger()
        override fun feed(samples: FloatArray, length: Int) {
            feeds.incrementAndGet()
        }
        override fun cancel() {
            cancels.incrementAndGet()
        }
        override val closed: Boolean get() = feeds.get() > 0
    }

    @Test fun `feeding stops once the sink is closed, and nothing is handed over`() {
        val capture = LiveCapture<ClosingSink>()
        val sink = ClosingSink()
        capture.startLive { sink }
        appendUntil(capture) { sink.feeds.get() > 0 }
        assertTrue("the thread ended", capture.joinLive(5_000))
        repeat(50) { capture.append(pcm(it * 160, 160), 320) }
        assertEquals(1, sink.feeds.get())
        assertNull(capture.takeSegmenter())
        assertEquals(1, sink.cancels.get())
    }

    @Test fun `takeSegmenter after cancelLive returns at once`() {
        val capture = LiveCapture<Sink>(joinTimeoutMs = 2_000)
        val sink = Sink(blockFeed = true)
        capture.startLive { sink }
        try {
            appendUntil(capture) { sink.entered.count == 0L }
            capture.cancelLive()
            val start = System.nanoTime()
            assertNull(capture.takeSegmenter())
            val ms = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - start)
            assertTrue("took $ms ms", ms < 500)
        } finally {
            sink.unblock()
        }
        assertTrue(capture.joinLive(5_000))
        assertEquals(1, sink.cancels.get())
    }

    @Test fun `the buffer grows by about half, or to what is needed`() {
        val capture = LiveCapture<Sink>(initialBytes = 100)
        val bytes = pcm(0, 500) // 1000 bytes
        capture.append(bytes, 102)
        assertEquals(151, capture.capacity)
        capture.append(bytes.copyOfRange(102, 1_000), 898)
        assertEquals("a large append grows to fit it", 1_000, capture.capacity)
        assertArrayEquals(bytes, capture.snapshot())
    }

    // --- Deep review ---

    @Test fun `create is told once the sink is no longer wanted, after takeSegmenter gave up`() {
        val capture = LiveCapture<Sink>(joinTimeoutMs = 200)
        val inCreate = CountDownLatch(1)
        val release = CountDownLatch(1)
        val wantedAtStart = AtomicReference<Boolean?>()
        val wantedAfter = AtomicReference<Boolean?>()
        capture.startLive { stillWanted ->
            wantedAtStart.set(stillWanted())
            inCreate.countDown()
            release.await()
            wantedAfter.set(stillWanted())
            null
        }
        try {
            assertTrue(inCreate.await(5, TimeUnit.SECONDS))
            assertNull(capture.takeSegmenter())
        } finally {
            release.countDown()
        }
        assertTrue(capture.joinLive(5_000))
        assertEquals(true, wantedAtStart.get())
        assertEquals(false, wantedAfter.get())
    }

    @Test fun `create is told once the sink is no longer wanted, after cancelLive`() {
        val capture = LiveCapture<Sink>()
        val inCreate = CountDownLatch(1)
        val release = CountDownLatch(1)
        val wantedAfter = AtomicReference<Boolean?>()
        capture.startLive { stillWanted ->
            inCreate.countDown()
            release.await()
            wantedAfter.set(stillWanted())
            null
        }
        try {
            assertTrue(inCreate.await(5, TimeUnit.SECONDS))
            capture.cancelLive()
        } finally {
            release.countDown()
        }
        assertTrue(capture.joinLive(5_000))
        assertEquals(false, wantedAfter.get())
    }
}
