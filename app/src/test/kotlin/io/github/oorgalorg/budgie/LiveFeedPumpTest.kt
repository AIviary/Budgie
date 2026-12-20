package io.github.oorgalorg.budgie

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class LiveFeedPumpTest {
    @Test fun `the recorder does not wait when the consumer is busy`() {
        val pump = LiveFeedPump()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val released = AtomicBoolean(false)
        val drains = AtomicInteger()
        pump.start("test-feed") {
            started.countDown()
            // Checked on the test thread: a failed assert here would only end this thread.
            released.set(release.await(2, TimeUnit.SECONDS))
            while (pump.awaitDrain()) drains.incrementAndGet()
        }
        assertTrue(started.await(2, TimeUnit.SECONDS))
        val offered = CountDownLatch(1)
        thread {
            repeat(20) { pump.offerAudio() }
            offered.countDown()
        }
        assertTrue("offerAudio must not wait for the consumer", offered.await(1, TimeUnit.SECONDS))
        release.countDown()
        pump.close()
        assertTrue(pump.join(2000))
        assertTrue(released.get())
        // The 20 offers collapse into one drain; close adds one more unless it came before that one.
        assertTrue("${drains.get()} drains", drains.get() in 1..2)
    }

    @Test fun `a drain sees every wakeup in order`() {
        val pump = LiveFeedPump()
        val written = AtomicInteger()
        val seen = LinkedBlockingQueue<Int>()
        pump.start("test-feed") {
            while (pump.awaitDrain()) seen.put(written.get())
        }
        // One offer at a time, each after the drain for the one before: nothing collapses.
        for (sample in 1..3) {
            written.set(sample)
            pump.offerAudio()
            assertEquals(sample, seen.poll(2, TimeUnit.SECONDS))
        }
        pump.close()
        assertTrue(pump.join(2000))
        // Close drains once more, and then no wakeup is left over.
        assertEquals(listOf(3), seen.toList())
    }

    @Test fun `close drains remaining audio then stops`() {
        val pump = LiveFeedPump()
        val drainedAfterClose = AtomicBoolean(false)
        val finished = CountDownLatch(1)
        pump.start("test-feed") {
            while (pump.awaitDrain()) drainedAfterClose.set(true)
            finished.countDown()
        }
        pump.close()
        assertTrue(finished.await(2, TimeUnit.SECONDS))
        assertTrue(pump.join(1000))
        assertTrue(drainedAfterClose.get())
    }

    @Test fun `an interrupt ends the consumer instead of spinning`() {
        val pump = LiveFeedPump()
        val waiting = CountDownLatch(1)
        val turns = AtomicInteger()
        pump.start("test-feed") {
            waiting.countDown()
            while (pump.awaitDrain()) turns.incrementAndGet()
        }
        assertTrue(waiting.await(2, TimeUnit.SECONDS))
        pump.thread!!.interrupt()
        // The pump is still open: the thread ends because of the interrupt alone.
        assertTrue(pump.join(2000))
        assertEquals(0, turns.get())
    }

    @Test fun `join with a timeout returns while the thread still runs`() {
        val pump = LiveFeedPump()
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val released = AtomicBoolean(false)
        pump.start("test-feed") {
            started.countDown()
            released.set(release.await(2, TimeUnit.SECONDS))
        }
        assertTrue(started.await(2, TimeUnit.SECONDS))
        assertFalse(pump.join(50))
        assertTrue(pump.thread?.isAlive == true)
        release.countDown()
        assertTrue(pump.join(2000))
        assertTrue(released.get())
    }
}
