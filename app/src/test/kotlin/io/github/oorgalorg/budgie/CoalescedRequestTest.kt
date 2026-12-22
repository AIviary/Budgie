package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Android 11–12 focus lookups: a burst of requests runs one lookup (docs/specs/01-text-insertion.md). */
class CoalescedRequestTest {

    @Test fun `the first request schedules a run`() {
        assertTrue(CoalescedRequest().request())
    }

    @Test fun `requests while one is pending are merged into it`() {
        val r = CoalescedRequest()
        assertTrue(r.request())
        repeat(10) { assertFalse(r.request()) }
    }

    @Test fun `once the run begins a new request schedules again`() {
        val r = CoalescedRequest()
        assertTrue(r.request())
        r.begin()
        assertTrue(r.request())
        assertFalse(r.request())
    }

    @Test fun `concurrent requests schedule exactly one run`() {
        val r = CoalescedRequest()
        val scheduled = AtomicInteger()
        val pool = Executors.newFixedThreadPool(8)
        val go = CountDownLatch(1)
        val done = CountDownLatch(200)
        repeat(200) {
            pool.execute {
                go.await()
                if (r.request()) scheduled.incrementAndGet()
                done.countDown()
            }
        }
        go.countDown()
        assertTrue(done.await(10, TimeUnit.SECONDS))
        pool.shutdown()
        assertEquals(1, scheduled.get())
    }
}
