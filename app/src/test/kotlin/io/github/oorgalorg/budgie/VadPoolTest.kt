package io.github.oorgalorg.budgie

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** The one VAD kept between dictations, from docs/specs/03-live-transcription.md ("The voice detector and the pool"). */
internal class VadPoolTest {

    /** Loads fresh fakes, or what [next] says, and keeps count. */
    private class Loader : () -> VoiceDetector? {
        val made = mutableListOf<FakeDetector>()
        var next: (() -> FakeDetector?)? = null
        @Volatile var calls = 0
        override fun invoke(): VoiceDetector? {
            calls++
            val override = next
            return (if (override != null) override() else FakeDetector())?.also { made += it }
        }
    }

    @Test fun `the first checkout loads, and later checkouts reuse that detector, reset each time`() {
        val loader = Loader()
        val pool = VadPool(loader)
        assertFalse(pool.loaded)
        val first = pool.checkout() as FakeDetector
        assertEquals(1, loader.calls)
        assertTrue(pool.loaded)
        pool.giveBack(first)
        repeat(3) {
            val resets = first.resets
            val again = pool.checkout()
            assertSame(first, again)
            assertEquals("reset before reuse", resets + 1, first.resets)
            pool.giveBack(again!!)
        }
        assertEquals(1, loader.calls)
        assertEquals(0, first.releases)
    }

    @Test fun `a checkout while the kept detector is out gets a temporary one, released when given back`() {
        val loader = Loader()
        val pool = VadPool(loader)
        val kept = pool.checkout()!!
        val temporary = pool.checkout()!!
        assertNotSame(kept, temporary)
        assertEquals(2, loader.calls)
        pool.giveBack(temporary)
        assertEquals(1, (temporary as FakeDetector).releases)
        pool.giveBack(kept)
        assertEquals(0, (kept as FakeDetector).releases)
        assertSame("the kept one is still kept", kept, pool.checkout())
        assertEquals(2, loader.calls)
    }

    @Test fun `a detector whose reset throws is released and replaced`() {
        val loader = Loader()
        val pool = VadPool(loader)
        val first = pool.checkout() as FakeDetector
        pool.giveBack(first)
        first.throwOnReset = IllegalStateException("native reset")
        val second = pool.checkout()
        assertNotNull(second)
        assertNotSame(first, second)
        assertEquals(1, first.releases)
        assertEquals(2, loader.calls)
    }

    @Test fun `a load that gives null is not tried again until retryLoad`() {
        val loader = Loader()
        loader.next = { null }
        val pool = VadPool(loader)
        assertNull(pool.checkout())
        assertNull(pool.checkout())
        assertNull(pool.checkout())
        assertEquals(1, loader.calls)
        assertFalse(pool.loaded)

        loader.next = null
        pool.retryLoad()
        assertNotNull(pool.checkout())
        assertEquals(2, loader.calls)
        assertTrue(pool.loaded)
    }

    @Test fun `a load that throws is not tried again until retryLoad`() {
        for (failure in listOf<Throwable>(IllegalStateException("no model"), UnsatisfiedLinkError("no library"))) {
            val loader = Loader()
            loader.next = { throw failure }
            val pool = VadPool(loader)
            assertNull(pool.checkout())
            assertNull(pool.checkout())
            assertEquals(failure.javaClass.simpleName, 1, loader.calls)

            loader.next = null
            pool.retryLoad()
            assertNotNull(pool.checkout())
            assertEquals(2, loader.calls)
        }
    }

    @Test fun `release while the detector is out frees it when it comes back`() {
        val loader = Loader()
        val pool = VadPool(loader)
        val kept = pool.checkout() as FakeDetector
        pool.release()
        assertEquals("not freed while in use", 0, kept.releases)
        pool.giveBack(kept)
        assertEquals(1, kept.releases)
        assertFalse(pool.loaded)
        // The next dictation loads a new one.
        assertNotSame(kept, pool.checkout())
        assertEquals(2, loader.calls)
    }

    @Test fun `a failed load is tried again after a release`() {
        val loader = Loader()
        loader.next = { null }
        val pool = VadPool(loader)
        assertNull(pool.checkout())
        loader.next = null
        pool.release()
        assertNotNull(pool.checkout())
        assertEquals(2, loader.calls)
    }

    @Test fun `release while the detector is free frees it at once`() {
        val loader = Loader()
        val pool = VadPool(loader)
        val kept = pool.checkout() as FakeDetector
        pool.giveBack(kept)
        assertTrue(pool.loaded)
        pool.release()
        assertEquals(1, kept.releases)
        assertFalse(pool.loaded)
        pool.release()
        assertEquals(1, kept.releases)
        assertNotNull(pool.checkout())
        assertTrue(pool.loaded)
    }

    @Test fun `after close, checkouts are null and a detector given back is released`() {
        val loader = Loader()
        val pool = VadPool(loader)
        val kept = pool.checkout() as FakeDetector
        val temporary = pool.checkout() as FakeDetector
        pool.close()
        assertNull(pool.checkout())
        assertEquals(2, loader.calls)
        pool.giveBack(kept)
        pool.giveBack(temporary)
        assertEquals(1, kept.releases)
        assertEquals(1, temporary.releases)
        assertFalse(pool.loaded)
        pool.retryLoad()
        assertNull("closed stays closed", pool.checkout())
    }

    @Test fun `close frees a free detector at once`() {
        val pool = VadPool(Loader())
        val kept = pool.checkout() as FakeDetector
        pool.giveBack(kept)
        pool.close()
        assertEquals(1, kept.releases)
        assertFalse(pool.loaded)
    }

    @Test fun `a detector given back twice, or one the pool doesn't know, is ignored`() {
        val pool = VadPool(Loader())
        val kept = pool.checkout() as FakeDetector
        val temporary = pool.checkout() as FakeDetector
        pool.giveBack(temporary)
        pool.giveBack(temporary)
        assertEquals(1, temporary.releases)

        pool.release()
        pool.giveBack(kept)
        pool.giveBack(kept)
        assertEquals(1, kept.releases)

        val stranger = FakeDetector()
        pool.giveBack(stranger)
        assertEquals(0, stranger.releases)
    }

    @Test fun `loaded and retryLoad return at once while a load is blocked on another thread`() {
        val entered = CountDownLatch(1)
        val unblock = CountDownLatch(1)
        val loader = Loader()
        loader.next = { entered.countDown(); unblock.await(); FakeDetector() }
        val pool = VadPool(loader)
        var checkedOut: VoiceDetector? = null
        val loading = thread(name = "test-load") { checkedOut = pool.checkout() }
        try {
            assertTrue(entered.await(5, TimeUnit.SECONDS))
            val done = CountDownLatch(1)
            thread(name = "test-main") {
                pool.loaded
                pool.retryLoad()
                pool.loaded
                done.countDown()
            }
            assertTrue("loaded and retryLoad did not wait for the load", done.await(2, TimeUnit.SECONDS))
        } finally {
            unblock.countDown()
            loading.join(5_000)
        }
        assertNotNull(checkedOut)
    }

    // --- Review round 1 ---

    @Test fun `a temporary load that fails is not remembered, and the kept detector is still handed out`() {
        val loader = Loader()
        val pool = VadPool(loader)
        val kept = pool.checkout()!!
        loader.next = { null }
        assertNull("the temporary load failed", pool.checkout())
        loader.next = null
        pool.giveBack(kept)
        assertSame("the kept one, free again", kept, pool.checkout())
        assertEquals(2, loader.calls)
        val temporary = pool.checkout()
        assertNotNull("a new temporary load is tried", temporary)
        assertEquals(3, loader.calls)
        assertTrue(pool.loaded)
    }

    @Test fun `giving back the kept detector while it isn't checked out changes nothing`() {
        val pool = VadPool(Loader())
        val kept = pool.checkout()!!
        pool.giveBack(kept)
        pool.giveBack(kept)
        assertSame(kept, pool.checkout())
        // Still out: a second checkout gets a temporary one, not the kept one again.
        assertNotSame(kept, pool.checkout())
    }
}
