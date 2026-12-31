package io.github.oorgalorg.budgie

import io.github.oorgalorg.budgie.ModelSyncAction.LOAD
import io.github.oorgalorg.budgie.ModelSyncAction.NONE
import io.github.oorgalorg.budgie.ModelSyncAction.RELOAD
import io.github.oorgalorg.budgie.ModelSyncAction.UNLOAD
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The service reacts to model settings itself; screens only write prefs. */
class ModelSettingsTest {

    private val modelKeys = listOf("use_local", "model_name", "num_threads", "cpu_cluster", "language", "lazy_model_load")

    @Test fun `the model loads at start only offline, without lazy load, and not after a load that ended the process`() {
        assertTrue(loadsAtStart(useLocal = true, lazyLoad = false, diedLoading = null, selected = "a"))
        assertFalse(loadsAtStart(useLocal = true, lazyLoad = false, diedLoading = "a", selected = "a"))
        // Another model was picked since: it loads at start as usual.
        assertTrue(loadsAtStart(useLocal = true, lazyLoad = false, diedLoading = "a", selected = "b"))
        assertFalse(loadsAtStart(useLocal = true, lazyLoad = true, diedLoading = null, selected = "a"))
        assertFalse(loadsAtStart(useLocal = false, lazyLoad = false, diedLoading = null, selected = "a"))
    }

    // --- Which changes ask for a sync ---

    @Test fun `the model settings`() {
        assertEquals(modelKeys.toSet(), MODEL_SETTING_KEYS)
    }

    @Test fun `every model setting asks for a sync that doesn't load`() {
        for (key in listOf("model_name", "num_threads", "cpu_cluster", "language")) {
            assertEquals(key, ModelSyncRequest(allowLoad = false), modelSyncRequest(key, useLocal = true, lazyLoad = false))
            assertEquals(key, ModelSyncRequest(allowLoad = false), modelSyncRequest(key, useLocal = true, lazyLoad = true))
            assertEquals(key, ModelSyncRequest(allowLoad = false), modelSyncRequest(key, useLocal = false, lazyLoad = false))
        }
    }

    @Test fun `switching to offline loads at once only without lazy load`() {
        assertEquals(ModelSyncRequest(allowLoad = true), modelSyncRequest("use_local", useLocal = true, lazyLoad = false))
        assertEquals(ModelSyncRequest(allowLoad = false), modelSyncRequest("use_local", useLocal = true, lazyLoad = true))
    }

    @Test fun `switching to online asks for a sync, which frees the model`() {
        assertEquals(ModelSyncRequest(allowLoad = false), modelSyncRequest("use_local", useLocal = false, lazyLoad = false))
        assertEquals(ModelSyncRequest(allowLoad = false), modelSyncRequest("use_local", useLocal = false, lazyLoad = true))
    }

    @Test fun `turning lazy load off applies at once in offline mode`() {
        assertEquals(ModelSyncRequest(allowLoad = true), modelSyncRequest("lazy_model_load", useLocal = true, lazyLoad = false))
        assertEquals(ModelSyncRequest(allowLoad = false), modelSyncRequest("lazy_model_load", useLocal = false, lazyLoad = false))
    }

    @Test fun `turning lazy load on loads nothing`() {
        assertEquals(ModelSyncRequest(allowLoad = false), modelSyncRequest("lazy_model_load", useLocal = true, lazyLoad = true))
        assertEquals(ModelSyncRequest(allowLoad = false), modelSyncRequest("lazy_model_load", useLocal = false, lazyLoad = true))
    }

    @Test fun `cleared prefs count as every key changing`() {
        assertEquals(ModelSyncRequest(allowLoad = true), modelSyncRequest(null, useLocal = true, lazyLoad = false))
        assertEquals(ModelSyncRequest(allowLoad = false), modelSyncRequest(null, useLocal = true, lazyLoad = true))
        assertEquals(ModelSyncRequest(allowLoad = false), modelSyncRequest(null, useLocal = false, lazyLoad = false))
    }

    @Test fun `other keys ask for nothing`() {
        for (key in listOf("haptics", "overlay_mode", "idle_release_minutes", "trim_silence", "vocabulary", "", "languages")) {
            assertNull(key, modelSyncRequest(key, useLocal = true, lazyLoad = false))
        }
    }

    @Test fun `merge ORs allowLoad and keeps null as nothing`() {
        val load = ModelSyncRequest(allowLoad = true)
        val sync = ModelSyncRequest(allowLoad = false)
        val nothing: ModelSyncRequest? = null
        assertNull(nothing.merge(null))
        assertEquals(sync, nothing.merge(sync))
        assertEquals(sync, sync.merge(null))
        assertEquals(sync, sync.merge(sync))
        assertEquals(load, sync.merge(load))
        assertEquals(load, load.merge(sync))
        assertEquals(load, nothing.merge(load))
    }

    @Test fun `a preset written in one edit gives one merged request`() {
        val prefs = FakePrefs(Prefs.USE_LOCAL to true, Prefs.LAZY_MODEL_LOAD to true)
        var pending: ModelSyncRequest? = null
        var calls = 0
        prefs.registerOnSharedPreferenceChangeListener { p, key ->
            val request = modelSyncRequest(key, p.getBoolean("use_local", true), p.getBoolean("lazy_model_load", true))
            if (request != null) calls++
            pending = pending.merge(request)
        }
        prefs.edit().putInt("num_threads", 2).putString("cpu_cluster", "1").putBoolean("haptics", false).apply()
        assertEquals(2, calls)
        assertEquals(ModelSyncRequest(allowLoad = false), pending)

        // A second preset that also turns lazy load off: one request, and it may load.
        pending = null
        prefs.edit().putInt("num_threads", 4).putBoolean("lazy_model_load", false).apply()
        assertEquals(ModelSyncRequest(allowLoad = true), pending)

        // Writing what is already stored changes nothing, so nothing is asked.
        pending = null
        prefs.edit().putInt("num_threads", 4).putString("cpu_cluster", "1").apply()
        assertNull(pending)
    }

    // --- The load key ---

    private val parakeet = ModelLoadKey(model = "parakeet-0.6b", threads = 4, cluster = "auto", language = "")

    @Test fun `the same key needs no reload`() {
        assertFalse(needsReload(parakeet, loadedUsesLanguage = false, wanted = parakeet.copy()))
        assertFalse(needsReload(parakeet, loadedUsesLanguage = true, wanted = parakeet.copy()))
    }

    @Test fun `a different model, thread count or cluster needs a reload`() {
        for (whisper in listOf(false, true)) {
            assertTrue(needsReload(parakeet, whisper, parakeet.copy(model = "whisper-base")))
            assertTrue(needsReload(parakeet, whisper, parakeet.copy(threads = 2)))
            assertTrue(needsReload(parakeet, whisper, parakeet.copy(cluster = "1")))
        }
    }

    @Test fun `the language counts only for a model that uses it`() {
        assertFalse(needsReload(parakeet, loadedUsesLanguage = false, wanted = parakeet.copy(language = "de")))
        assertTrue(needsReload(parakeet, loadedUsesLanguage = true, wanted = parakeet.copy(language = "de")))
    }

    // --- What the sync does ---

    @Test fun `cloud mode keeps no model`() {
        assertEquals(UNLOAD, modelSyncAction(false, parakeet, false, parakeet, allowLoad = false))
        assertEquals(UNLOAD, modelSyncAction(false, parakeet, false, parakeet, allowLoad = true))
        assertEquals(UNLOAD, modelSyncAction(false, parakeet, false, null, allowLoad = false))
        assertEquals(NONE, modelSyncAction(false, null, false, parakeet, allowLoad = true))
        assertEquals(NONE, modelSyncAction(false, null, false, null, allowLoad = false))
    }

    @Test fun `local mode with nothing loaded loads only when allowed`() {
        assertEquals(LOAD, modelSyncAction(true, null, false, parakeet, allowLoad = true))
        assertEquals(NONE, modelSyncAction(true, null, false, parakeet, allowLoad = false))
    }

    @Test fun `with no installed model there is nothing to load`() {
        assertEquals(NONE, modelSyncAction(true, null, false, null, allowLoad = true))
        assertEquals(NONE, modelSyncAction(true, null, false, null, allowLoad = false))
    }

    @Test fun `a loaded model goes when no installed model is wanted`() {
        assertEquals(UNLOAD, modelSyncAction(true, parakeet, false, null, allowLoad = false))
        assertEquals(UNLOAD, modelSyncAction(true, parakeet, true, null, allowLoad = true))
    }

    @Test fun `a loaded model reloads when its key changed, whether or not loading is allowed`() {
        val fewer = parakeet.copy(threads = 2)
        assertEquals(RELOAD, modelSyncAction(true, parakeet, false, fewer, allowLoad = false))
        assertEquals(RELOAD, modelSyncAction(true, parakeet, false, fewer, allowLoad = true))
        assertEquals(RELOAD, modelSyncAction(true, parakeet, true, parakeet.copy(language = "fr"), allowLoad = false))
    }

    @Test fun `a loaded model with the same key stays`() {
        assertEquals(NONE, modelSyncAction(true, parakeet, false, parakeet.copy(), allowLoad = true))
        assertEquals(NONE, modelSyncAction(true, parakeet, false, parakeet.copy(language = "fr"), allowLoad = false))
    }

    @Test fun `threads are compared after the cap, so the same effective count reloads nothing`() {
        // A stored 8 and a stored 6 both run 6 threads on a 6-core phone.
        val loaded = parakeet.copy(threads = CpuClusters.cappedThreads(8, cores = 6, clusterSize = null))
        val wanted = parakeet.copy(threads = CpuClusters.cappedThreads(6, cores = 6, clusterSize = null))
        assertEquals(NONE, modelSyncAction(true, loaded, false, wanted, allowLoad = false))
    }

    // --- Building the key (review round 1) ---

    @Test fun `the key holds the stored threads within the cores (review round 1)`() {
        assertEquals(parakeet, modelLoadKey("parakeet-0.6b", storedThreads = 4, cores = 8, cluster = "auto", language = ""))
        assertEquals(6, modelLoadKey("m", storedThreads = 8, cores = 6, cluster = "auto", language = "").threads)
        assertEquals(1, modelLoadKey("m", storedThreads = 0, cores = 6, cluster = "auto", language = "").threads)
    }

    @Test fun `a cluster pin does not shrink the key, so a language change keeps Parakeet (review round 1)`() {
        // The usable cores of a cluster depend on the cgroup Android has put the app in; the load
        // applies that cap, the key doesn't, so a key built in another cgroup still matches.
        val loaded = modelLoadKey("parakeet-0.6b", storedThreads = 4, cores = 8, cluster = "1", language = "")
        val wanted = modelLoadKey("parakeet-0.6b", storedThreads = 4, cores = 8, cluster = "1", language = "de")
        assertEquals(4, wanted.threads)
        assertEquals(NONE, modelSyncAction(true, loaded, loadedUsesLanguage = false, wanted = wanted, allowLoad = false))
        assertEquals(RELOAD, modelSyncAction(true, loaded, loadedUsesLanguage = true, wanted = wanted, allowLoad = false))
    }
}
