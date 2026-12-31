package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

// docs/specs/09-service-and-final-check.md, "The local model (ModelHolder)" and "Release".
class ModelHolderTest {
    private val keyA = ModelLoadKey("model-a", 4, "auto", "")
    private val keyB = ModelLoadKey("model-b", 4, "auto", "")

    private class FakeModel(val key: ModelLoadKey)

    /** The service's side: what is wanted, how a load goes, and a log of what happened, in order. */
    private class FakeSource(var wanted: ModelLoadKey?) : LocalModelSource<FakeModel> {
        var local = true
        var whisper = false
        var loadResult: (ModelLoadKey) -> FakeModel? = { FakeModel(it) }
        var duringLoad: () -> Unit = {}
        var releaseThrows = false
        val events = mutableListOf<String>()
        val loads = mutableListOf<ModelLoadKey>()
        val released = mutableListOf<FakeModel>()
        var afterUnloads = 0
        var live = 0
        var maxLive = 0

        override fun useLocal() = local
        override fun wantedKey() = wanted
        override fun load(key: ModelLoadKey): FakeModel? {
            loads += key
            events += "load ${key.model}"
            duringLoad()
            val model = loadResult(key) ?: return null
            live++
            maxLive = maxOf(maxLive, live)
            return model
        }
        override fun release(model: FakeModel) {
            released += model
            events += "release ${model.key.model}"
            live--
            if (releaseThrows) throw IllegalStateException("native release failed")
        }
        override fun usesLanguage(model: FakeModel) = whisper
        override fun afterUnload() {
            afterUnloads++
            events += "afterUnload"
        }
    }

    private val queue = ArrayDeque<() -> Unit>()
    private var refuse = false
    private var destroyed = false
    private var settled = 0
    private val source = FakeSource(keyA)
    private val holder = ModelHolder(
        submit = { task -> if (refuse) false else { queue.addLast(task); true } },
        source = source,
        isDestroyed = { destroyed },
        onLoadSettled = { settled++ },
    )

    /** The model thread: runs what was queued, in order. */
    private fun runQueued() {
        while (queue.isNotEmpty()) queue.removeFirst().invoke()
    }

    private fun loadA() {
        holder.ensureLoaded()
        runQueued()
        assertEquals(keyA, holder.loadedKey)
        source.events.clear()
        settled = 0
    }

    // --- ensureLoaded ---

    @Test fun `two ensureLoaded before the model thread runs load once`() {
        var loadingDuringLoad = false
        source.duringLoad = { loadingDuringLoad = holder.loading }
        assertFalse(holder.loading)
        holder.ensureLoaded()
        holder.ensureLoaded()
        assertTrue(holder.loading)
        assertFalse(holder.loaded)
        assertEquals(2, queue.size)
        runQueued()
        assertEquals(listOf(keyA), source.loads)
        assertTrue(loadingDuringLoad)
        assertTrue(holder.loaded)
        assertEquals(keyA, holder.loadedKey)
        assertFalse(holder.loading)
        assertEquals(2, settled)
    }

    @Test fun `loading stays true until the last queued task ends`() {
        holder.ensureLoaded()
        holder.ensureLoaded()
        queue.removeFirst().invoke()
        assertTrue(holder.loading)
        queue.removeFirst().invoke()
        assertFalse(holder.loading)
    }

    @Test fun `ensureLoaded checks on the model thread, not when it is called`() {
        loadA()
        holder.ensureLoaded()
        // An unload that runs before the queued task is followed by a load.
        holder.unload()
        runQueued()
        assertEquals(listOf(keyA, keyA), source.loads)
        assertTrue(holder.loaded)
    }

    @Test fun `ensureLoaded loads nothing in cloud mode`() {
        source.local = false
        holder.ensureLoaded()
        runQueued()
        assertTrue(source.loads.isEmpty())
        assertFalse(holder.loaded)
        assertNull(holder.loadedKey)
        // Its caller cancelled the idle countdown: it starts again whatever happened.
        assertEquals(1, settled)
    }

    @Test fun `ensureLoaded loads nothing without an installed model`() {
        source.wanted = null
        holder.ensureLoaded()
        runQueued()
        assertTrue(source.loads.isEmpty())
        assertFalse(holder.loaded)
        assertNull(holder.failedKey)
        assertEquals(1, settled)
    }

    // --- Failed loads ---

    @Test fun `a load that returns null is remembered and not tried again`() {
        source.loadResult = { null }
        holder.ensureLoaded()
        runQueued()
        assertEquals(keyA, holder.failedKey)
        assertFalse(holder.loaded)
        assertNull(holder.loadedKey)
        assertEquals(1, settled)
        holder.ensureLoaded()
        runQueued()
        assertEquals(listOf(keyA), source.loads)
        assertEquals(2, settled)
    }

    @Test fun `a load that throws an Error is remembered and nothing escapes the task`() {
        source.loadResult = { throw OutOfMemoryError("test") }
        holder.ensureLoaded()
        runQueued()
        assertEquals(keyA, holder.failedKey)
        assertFalse(holder.loaded)
        assertNull(holder.loadedKey)
        assertFalse(holder.loading)
        assertEquals(1, settled)
        holder.ensureLoaded()
        runQueued()
        assertEquals(listOf(keyA), source.loads)
    }

    @Test fun `a load that throws an exception is remembered`() {
        source.loadResult = { throw IllegalStateException("test") }
        holder.ensureLoaded()
        runQueued()
        assertEquals(keyA, holder.failedKey)
        assertFalse(holder.loading)
    }

    @Test fun `forgetFailure lets the same key be tried again`() {
        source.loadResult = { null }
        holder.ensureLoaded()
        runQueued()
        holder.forgetFailure()
        assertNull(holder.failedKey)
        source.loadResult = { FakeModel(it) }
        holder.ensureLoaded()
        runQueued()
        assertEquals(listOf(keyA, keyA), source.loads)
        assertTrue(holder.loaded)
        assertNull(holder.failedKey)
    }

    @Test fun `a different key is tried at once after a failure`() {
        source.loadResult = { if (it == keyA) null else FakeModel(it) }
        holder.ensureLoaded()
        runQueued()
        source.wanted = keyB
        holder.ensureLoaded()
        runQueued()
        assertEquals(listOf(keyA, keyB), source.loads)
        assertEquals(keyB, holder.loadedKey)
        assertNull(holder.failedKey)
    }

    @Test fun `loadNow tries a failed key again`() {
        source.loadResult = { null }
        holder.ensureLoaded()
        runQueued()
        settled = 0
        source.loadResult = { FakeModel(it) }
        holder.loadNow()
        runQueued()
        assertEquals(listOf(keyA, keyA), source.loads)
        assertEquals(keyA, holder.loadedKey)
        assertNull(holder.failedKey)
        assertEquals(1, settled)
    }

    @Test fun `loadNow loads when nothing is loaded`() {
        holder.loadNow()
        assertTrue(holder.loading)
        runQueued()
        assertEquals(keyA, holder.loadedKey)
        assertEquals(1, settled)
    }

    // --- sync ---

    @Test fun `sync unloads in cloud mode`() {
        loadA()
        source.local = false
        holder.sync(allowLoad = false)
        runQueued()
        assertEquals(listOf("release model-a", "afterUnload"), source.events)
        assertFalse(holder.loaded)
        assertNull(holder.loadedKey)
        assertEquals(0, settled)
    }

    @Test fun `sync unloads when no model is installed any more`() {
        loadA()
        source.wanted = null
        holder.sync(allowLoad = true)
        runQueued()
        assertEquals(listOf("release model-a", "afterUnload"), source.events)
        assertFalse(holder.loaded)
    }

    @Test fun `sync loads a missing model only when allowed`() {
        holder.sync(allowLoad = false)
        assertTrue(holder.loading)
        runQueued()
        assertFalse(holder.loading)
        assertTrue(source.loads.isEmpty())
        assertEquals(0, settled)
        holder.sync(allowLoad = true)
        runQueued()
        assertEquals(listOf(keyA), source.loads)
        assertEquals(keyA, holder.loadedKey)
        assertEquals(1, settled)
    }

    @Test fun `sync loads nothing in cloud mode even when allowed`() {
        source.local = false
        holder.sync(allowLoad = true)
        runQueued()
        assertTrue(source.loads.isEmpty())
        assertEquals(0, settled)
    }

    @Test fun `sync reloads a changed key, freeing the old model first`() {
        loadA()
        source.wanted = keyB
        holder.sync(allowLoad = false)
        runQueued()
        assertEquals(listOf("release model-a", "afterUnload", "load model-b"), source.events)
        assertEquals(1, source.maxLive)
        assertEquals(keyB, holder.loadedKey)
        assertEquals(1, settled)
    }

    @Test fun `a reload whose new load fails leaves nothing loaded`() {
        loadA()
        source.wanted = keyB
        source.loadResult = { null }
        holder.sync(allowLoad = false)
        runQueued()
        assertFalse(holder.loaded)
        assertNull(holder.loadedKey)
        assertEquals(keyB, holder.failedKey)
        assertEquals(0, settled)
    }

    @Test fun `sync does nothing for the same key`() {
        loadA()
        holder.sync(allowLoad = false)
        holder.sync(allowLoad = true)
        runQueued()
        assertTrue(source.events.isEmpty())
        assertEquals(keyA, holder.loadedKey)
        assertEquals(0, settled)
    }

    @Test fun `the language counts only for a Whisper model`() {
        loadA()
        source.wanted = keyA.copy(language = "de")
        holder.sync(allowLoad = false)
        runQueued()
        assertTrue(source.events.isEmpty())
        source.whisper = true
        holder.sync(allowLoad = false)
        runQueued()
        assertEquals(listOf("release model-a", "afterUnload", "load model-a"), source.events)
        assertEquals(keyA.copy(language = "de"), holder.loadedKey)
    }

    @Test fun `sync keeps the failure of the key it still wants`() {
        source.loadResult = { null }
        holder.ensureLoaded()
        runQueued()
        source.loadResult = { FakeModel(it) }
        holder.sync(allowLoad = true)
        runQueued()
        assertEquals(listOf(keyA), source.loads)
        assertEquals(keyA, holder.failedKey)
        assertFalse(holder.loaded)
    }

    @Test fun `sync forgets the failure when another key is wanted`() {
        source.loadResult = { null }
        holder.ensureLoaded()
        runQueued()
        source.loadResult = { FakeModel(it) }
        source.wanted = keyB
        holder.sync(allowLoad = false)
        runQueued()
        assertNull(holder.failedKey)
        assertTrue(source.loads.size == 1)
        // Going back to the model that failed tries it again.
        source.wanted = keyA
        holder.ensureLoaded()
        runQueued()
        assertEquals(listOf(keyA, keyA), source.loads)
        assertTrue(holder.loaded)
    }

    @Test fun `sync in cloud mode forgets a failure`() {
        source.loadResult = { null }
        holder.ensureLoaded()
        runQueued()
        source.local = false
        holder.sync(allowLoad = false)
        runQueued()
        assertNull(holder.failedKey)
    }

    // --- Destroy and refused submissions ---

    @Test fun `a model loaded after destroy is released and not kept`() {
        source.duringLoad = { destroyed = true }
        holder.ensureLoaded()
        runQueued()
        assertEquals(1, source.released.size)
        assertEquals(keyA, source.released.single().key)
        assertFalse(holder.loaded)
        assertNull(holder.loadedKey)
        assertEquals(0, source.live)
        assertEquals(0, settled)
        assertFalse(holder.loading)
    }

    @Test fun `queued work finds the service destroyed and does nothing`() {
        holder.ensureLoaded()
        holder.sync(allowLoad = true)
        holder.loadNow()
        destroyed = true
        runQueued()
        assertTrue(source.loads.isEmpty())
        assertFalse(holder.loading)
        assertEquals(0, settled)
    }

    @Test fun `a refused submission puts the pending count back`() {
        refuse = true
        holder.ensureLoaded()
        assertFalse(holder.loading)
        holder.sync(allowLoad = true)
        assertFalse(holder.loading)
        holder.loadNow()
        assertFalse(holder.loading)
        assertTrue(queue.isEmpty())
        assertTrue(source.loads.isEmpty())
        assertEquals(0, settled)
    }

    // --- unload and use ---

    @Test fun `unload releases once, clears the key and always unpins`() {
        loadA()
        holder.unload()
        assertEquals(1, source.released.size)
        assertFalse(holder.loaded)
        assertNull(holder.loadedKey)
        assertEquals(1, source.afterUnloads)
        holder.unload()
        assertEquals(1, source.released.size)
        assertEquals(2, source.afterUnloads)
    }

    @Test fun `unload with nothing loaded still unpins`() {
        holder.unload()
        assertTrue(source.released.isEmpty())
        assertEquals(1, source.afterUnloads)
    }

    @Test fun `use passes the model or null and returns the block's value`() {
        assertNull(holder.use { it })
        assertEquals("none", holder.use { model -> model?.key?.model ?: "none" })
        loadA()
        val model = holder.use { it }
        assertSame(keyA, model!!.key)
        assertEquals("model-a", holder.use { it?.key?.model })
        holder.unload()
        assertNull(holder.use { it })
    }

    // --- Release rules ---

    @Test fun `the release reasons`() {
        assertEquals("inactivity", REASON_INACTIVITY)
        assertEquals("screen off", REASON_SCREEN_OFF)
    }

    @Test fun `releaseDecision, row by row`() {
        val memory = "memory trim 15"
        // Destroyed: nothing, whatever else holds.
        for (reason in listOf(REASON_INACTIVITY, REASON_SCREEN_OFF, memory)) {
            for (hasNative in listOf(false, true)) for (loading in listOf(false, true)) for (holds in listOf(false, true)) {
                assertEquals(ReleaseDecision.NOTHING, releaseDecision(reason, destroyed = true, hasNative = hasNative, loading = loading, holdsNative = holds))
            }
        }
        // Nothing loaded and nothing loading.
        for (reason in listOf(REASON_INACTIVITY, REASON_SCREEN_OFF, memory, "low memory")) {
            for (holds in listOf(false, true)) {
                assertEquals(ReleaseDecision.NOTHING, releaseDecision(reason, destroyed = false, hasNative = false, loading = false, holdsNative = holds))
            }
        }
        // A pending load counts as something to free.
        assertEquals(ReleaseDecision.NOW, releaseDecision(REASON_SCREEN_OFF, destroyed = false, hasNative = false, loading = true, holdsNative = false))
        assertEquals(ReleaseDecision.NOW, releaseDecision(REASON_INACTIVITY, destroyed = false, hasNative = false, loading = true, holdsNative = false))
        // A dictation holds the models: the idle timer has nothing to catch up on, other reasons wait.
        for ((hasNative, loading) in listOf(true to false, false to true, true to true)) {
            assertEquals(ReleaseDecision.NOTHING, releaseDecision(REASON_INACTIVITY, false, hasNative, loading, holdsNative = true))
            assertEquals(ReleaseDecision.LATER, releaseDecision(REASON_SCREEN_OFF, false, hasNative, loading, holdsNative = true))
            assertEquals(ReleaseDecision.LATER, releaseDecision(memory, false, hasNative, loading, holdsNative = true))
            assertEquals(ReleaseDecision.LATER, releaseDecision("low memory", false, hasNative, loading, holdsNative = true))
        }
        // Idle and loaded.
        for (reason in listOf(REASON_INACTIVITY, REASON_SCREEN_OFF, memory, "low memory")) {
            assertEquals(ReleaseDecision.NOW, releaseDecision(reason, destroyed = false, hasNative = true, loading = false, holdsNative = false))
            assertEquals(ReleaseDecision.NOW, releaseDecision(reason, destroyed = false, hasNative = true, loading = true, holdsNative = false))
        }
    }

    @Test fun `releaseAtEnd releases what waited, except a screen-off release with the screen on again`() {
        assertNull(releaseAtEnd(null, screenOn = true))
        assertNull(releaseAtEnd(null, screenOn = false))
        assertNull(releaseAtEnd(REASON_SCREEN_OFF, screenOn = true))
        assertEquals(REASON_SCREEN_OFF, releaseAtEnd(REASON_SCREEN_OFF, screenOn = false))
        assertEquals("memory trim 80", releaseAtEnd("memory trim 80", screenOn = true))
        assertEquals("memory trim 80", releaseAtEnd("memory trim 80", screenOn = false))
        assertEquals("low memory", releaseAtEnd("low memory", screenOn = true))
    }

    @Test fun `idleReleaseDelayMs follows the minutes while something is loaded and idle`() {
        assertNull(idleReleaseDelayMs(0, hasNative = true, holdsNative = false))
        assertNull(idleReleaseDelayMs(-1, hasNative = true, holdsNative = false))
        assertNull(idleReleaseDelayMs(5, hasNative = false, holdsNative = false))
        assertNull(idleReleaseDelayMs(5, hasNative = true, holdsNative = true))
        assertEquals(300_000L, idleReleaseDelayMs(5, hasNative = true, holdsNative = false))
        assertEquals(60_000L, idleReleaseDelayMs(1, hasNative = true, holdsNative = false))
        assertEquals(1440L * 60_000L, idleReleaseDelayMs(1440, hasNative = true, holdsNative = false))
    }

    // --- Review round 1 ---

    @Test fun `unload still unpins and forgets the model when release throws`() {
        loadA()
        source.releaseThrows = true
        val thrown = runCatching { holder.unload() }.exceptionOrNull()
        assertTrue(thrown is IllegalStateException)
        assertEquals(listOf("release model-a", "afterUnload"), source.events)
        assertFalse(holder.loaded)
        assertNull(holder.loadedKey)
    }

    @Test fun `loadWantedHere loads the wanted model at once, on the calling thread`() {
        assertTrue(holder.loadWantedHere())
        assertTrue(queue.isEmpty())
        assertEquals(keyA, holder.loadedKey)
        // Already loaded: nothing more, nothing tried.
        assertFalse(holder.loadWantedHere())
        assertEquals(listOf(keyA), source.loads)
    }

    @Test fun `loadWantedHere tries nothing in cloud mode or after destroy, and a failed key had its try`() {
        source.local = false
        assertFalse(holder.loadWantedHere())
        source.local = true
        destroyed = true
        assertFalse(holder.loadWantedHere())
        destroyed = false
        source.loadResult = { null }
        assertTrue(holder.loadWantedHere())
        // Not loaded again, but still reported as tried: the folder isn't loaded a second time.
        assertTrue(holder.loadWantedHere())
        assertEquals(listOf(keyA), source.loads)
    }

    @Test fun `mergeDeferred keeps another reason over screen off`() {
        assertEquals(REASON_SCREEN_OFF, mergeDeferred(null, REASON_SCREEN_OFF))
        assertEquals("low memory", mergeDeferred("low memory", REASON_SCREEN_OFF))
        assertEquals("low memory", mergeDeferred(REASON_SCREEN_OFF, "low memory"))
        assertEquals("trim memory", mergeDeferred("low memory", "trim memory"))
        assertEquals(REASON_SCREEN_OFF, mergeDeferred(REASON_SCREEN_OFF, REASON_SCREEN_OFF))
        // What the end of the dictation then does with it.
        assertEquals("low memory", releaseAtEnd(mergeDeferred("low memory", REASON_SCREEN_OFF), screenOn = true))
    }

    // --- Review round 2 ---

    @Test fun `loadWantedHere counts as loading while it runs and settles once it loaded`() {
        var loadingDuringLoad = false
        source.duringLoad = { loadingDuringLoad = holder.loading }
        assertTrue(holder.loadWantedHere())
        assertTrue(loadingDuringLoad)
        assertFalse(holder.loading)
        assertEquals(1, settled)
    }

    @Test fun `loadWantedHere does not settle when it loaded nothing`() {
        source.loadResult = { null }
        assertTrue(holder.loadWantedHere())
        assertFalse(holder.loading)
        assertEquals(0, settled)
        // Already loaded: nothing to settle either.
        source.loadResult = { FakeModel(it) }
        holder.forgetFailure()
        assertTrue(holder.loadWantedHere())
        settled = 0
        assertFalse(holder.loadWantedHere())
        assertEquals(0, settled)
        // No model installed: nothing loads, and the count still goes back.
        holder.unload()
        source.wanted = null
        assertFalse(holder.loadWantedHere())
        assertFalse(holder.loading)
    }

    // --- Deep review ---

    @Test fun `in cloud mode loadWantedHere reports nothing tried, even with a translator installed`() {
        // The service then may load the same folder as a temporary Whisper for the translation.
        source.local = false
        assertFalse(holder.loadWantedHere())
        assertTrue(source.loads.isEmpty())
        assertNull(holder.failedKey)
        assertFalse(holder.loaded)
    }
}
