package io.github.oorgalorg.budgie

import org.junit.Assert.*
import org.junit.Test

class CpuPinTest {
    @Test fun `pins the model thread and new native workers only`() {
        val before = setOf(1, 2, 3)
        val pinned = mapOf(10 to "anything")
        assertTrue(CpuPin.shouldPin(4, CpuPin.MODEL_THREAD, current = 4, before, pinned))
        // A native worker keeps the name of the thread that started it unless the runtime renames it.
        assertTrue(CpuPin.shouldPin(11, CpuPin.MODEL_THREAD, current = 4, before, pinned))
        assertTrue(CpuPin.shouldPin(12, "onnxrt-worker", current = 4, before, pinned))
        assertTrue(CpuPin.shouldPin(10, "anything", current = 4, before, pinned))
        assertFalse(CpuPin.shouldPin(5, "Budgie:recorder", current = 4, before, pinned))
        assertFalse(CpuPin.shouldPin(6, "Budgie:segmenter", current = 4, before, pinned))
        assertFalse(CpuPin.shouldPin(7, "Budgie:insert", current = 4, before, pinned))
        assertFalse(CpuPin.shouldPin(2, "binder:123", current = 4, before, pinned))
        assertFalse(CpuPin.shouldPin(3, "HeapTaskDaemon", current = 4, before, pinned))
        // A thread named like the model thread that ran before the load is not a new worker.
        assertFalse(CpuPin.shouldPin(1, CpuPin.MODEL_THREAD, current = 4, before, pinned))
    }

    @Test fun `unrelated threads born during a load stay unpinned`() {
        val before = setOf(1, 2, 3)
        for (name in listOf(
            "Okio Watchdog", "hwuiTask0", "hwuiTask1", "RenderThread", "Thread-12", "pool-2-thread-1",
            "OkHttp TaskRunn", "queued-work-loo", "AudioRecord", "Budgie:transcri", "Budgie:abort",
        )) {
            assertFalse(name, CpuPin.shouldPin(30, name, current = 4, before, emptyMap()))
        }
    }

    @Test fun `the main thread is known by its id, not its name`() {
        val before = setOf(1, 2, 3)
        // Its kernel name is the cut process name, the same name an unrenamed thread of it has.
        assertFalse(CpuPin.shouldPin(40, "oorgalorg.budgi", current = 4, before, emptyMap(), pid = 40))
        assertTrue(CpuPin.shouldPin(41, "oorgalorg.budgi", current = 4, before, emptyMap(), pid = 40))
    }

    @Test fun `a pinned worker named like the model thread stays pinned after the load`() {
        val pinned = mapOf(10 to CpuPin.MODEL_THREAD)
        assertTrue(CpuPin.shouldPin(10, CpuPin.MODEL_THREAD, current = 4, beforeLoad = null, pinned))
        assertFalse(CpuPin.shouldPin(11, CpuPin.MODEL_THREAD, current = 4, beforeLoad = null, pinned))
    }

    @Test fun `threads born after the load stay unpinned`() {
        // After the load there is no snapshot: only the caller and threads pinned during the load.
        val pinned = mapOf(10 to "oorgalorg.budgi")
        assertFalse(CpuPin.shouldPin(20, "RenderThread", current = 4, beforeLoad = null, pinned))
        assertTrue(CpuPin.shouldPin(10, "oorgalorg.budgi", current = 4, beforeLoad = null, pinned))
        assertTrue(CpuPin.shouldPin(4, CpuPin.MODEL_THREAD, current = 4, beforeLoad = null, pinned))
    }

    @Test fun `a reused thread id is not pinned again`() {
        val pinned = mapOf(10 to "oorgalorg.budgi")
        // The worker ended and id 10 now belongs to another thread.
        assertFalse(CpuPin.shouldPin(10, "Budgie:recorder", current = 4, beforeLoad = null, pinned))
        assertFalse(CpuPin.shouldPin(10, "queued-work-loo", current = 4, beforeLoad = null, pinned))
    }
}
