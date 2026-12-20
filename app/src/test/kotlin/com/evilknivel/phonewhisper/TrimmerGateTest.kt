package com.evilknivel.phonewhisper

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import kotlin.concurrent.thread

class TrimmerGateTest {
    @Test fun `only one trim runs at a time`() {
        val gate = TrimmerGate()
        val firstStarted = CountDownLatch(1)
        val releaseFirst = CountDownLatch(1)
        val concurrent = AtomicInteger()
        val maxConcurrent = AtomicInteger()
        val first = thread {
            gate.run {
                val now = concurrent.incrementAndGet()
                maxConcurrent.updateAndGet { maxOf(it, now) }
                firstStarted.countDown()
                assertTrue(releaseFirst.await(2, TimeUnit.SECONDS))
                concurrent.decrementAndGet()
            }
        }
        assertTrue(firstStarted.await(2, TimeUnit.SECONDS))
        val secondDone = CountDownLatch(1)
        thread {
            gate.run {
                val now = concurrent.incrementAndGet()
                maxConcurrent.updateAndGet { maxOf(it, now) }
                concurrent.decrementAndGet()
            }
            secondDone.countDown()
        }
        assertFalse(secondDone.await(150, TimeUnit.MILLISECONDS))
        releaseFirst.countDown()
        first.join(2000)
        assertTrue(secondDone.await(2, TimeUnit.SECONDS))
        assertEquals(1, maxConcurrent.get())
    }

    @Test fun `unload waits until the current trim finishes`() {
        val gate = TrimmerGate()
        val trimStarted = CountDownLatch(1)
        val releaseTrim = CountDownLatch(1)
        val trimRunning = AtomicBoolean(false)
        val trim = thread {
            gate.run {
                trimRunning.set(true)
                trimStarted.countDown()
                assertTrue(releaseTrim.await(2, TimeUnit.SECONDS))
                trimRunning.set(false)
            }
        }
        assertTrue(trimStarted.await(2, TimeUnit.SECONDS))
        val unloaded = AtomicBoolean(false)
        val unloadDone = CountDownLatch(1)
        thread {
            gate.awaitIdleThen {
                assertFalse(trimRunning.get())
                unloaded.set(true)
            }
            unloadDone.countDown()
        }
        assertFalse(unloadDone.await(150, TimeUnit.MILLISECONDS))
        assertFalse(unloaded.get())
        releaseTrim.countDown()
        trim.join(2000)
        assertTrue(unloadDone.await(2, TimeUnit.SECONDS))
        assertTrue(unloaded.get())
    }
}
