package io.github.oorgalorg.budgie

import io.github.oorgalorg.budgie.Prefs.cleanupMode
import io.github.oorgalorg.budgie.Prefs.overlayKeyboardOnly
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Settings stored by older versions still read, migrate and restore as they did. */
class PrefsUpgradeTest {

    private fun resource(name: String): String = javaClass.classLoader!!.getResource(name)!!.readText()

    // --- Prefs.startUp ---

    @Test fun `an install from the 1_3_0 era keeps its choices`() {
        val oldDev = resource("legacy_dev_prompt.txt")
        val prefs = FakePrefs(
            "use_post_processing" to true,
            "post_processing_prompt" to oldDev,
            "overlay_mode" to "always",
            "num_threads" to 6,
            "idle_timer_mode" to "precise",
        )
        Prefs.startUp(prefs, cores = 8)

        assertEquals("always", prefs.cleanupMode())
        assertEquals(CleanupPrompts.DEV, CleanupPrompts.load(prefs).selectedId)
        assertFalse(prefs.overlayKeyboardOnly())
        // Not a fresh install: nothing seeded, the thread count stays.
        assertFalse(prefs.contains("install_thread_default"))
        assertFalse(prefs.contains("rename_notice_done"))
        assertEquals(6, prefs.getInt("num_threads", 0))
        // Keys of older versions are left as they were.
        assertEquals("precise", prefs.getString("idle_timer_mode", null))
        assertTrue(prefs.getBoolean("use_post_processing", false))
        assertEquals(oldDev, prefs.getString("post_processing_prompt", null))
    }

    @Test fun `an install from before the prompt list gets both prompts saved`() {
        val prefs = FakePrefs(
            "post_processing_prompt" to "Active custom.",
            "custom_post_processing_prompt" to "Older custom.",
            "setup_done" to true,
        )
        Prefs.startUp(prefs, cores = 8)
        val store = CleanupPrompts.load(prefs)
        assertEquals(listOf("Active custom.", "Older custom."), store.custom.map { it.text })
        assertEquals(store.custom[0].id, store.selectedId)
        assertEquals("Active custom.", CleanupPrompts.selectedText(prefs))
    }

    @Test fun `a fresh install is seeded before the migrations write`() {
        val prefs = FakePrefs()
        Prefs.startUp(prefs, cores = 6)
        assertEquals(3, prefs.getInt("num_threads", 0))
        assertTrue(prefs.getBoolean("install_thread_default", false))
        assertTrue(prefs.getBoolean("rename_notice_done", false))
        assertEquals(CleanupPrompts.SIMPLE, prefs.getString("selected_cleanup_prompt", null))
        assertFalse(prefs.contains("setup_done"))
    }

    @Test fun `a custom address saved with a user name keeps only the address`() {
        val raw = "https://user:secret@box.example/v1"
        val prefs = FakePrefs("custom_base_url" to raw, "setup_done" to true)
        Prefs.startUp(prefs, cores = 8)
        val stored = prefs.getString("custom_base_url", null)!!
        assertEquals(normalizeBaseUrl(raw), stored)
        assertFalse(stored.contains("secret"))
        assertFalse(stored.contains("user"))
    }

    @Test fun `startUp twice leaves the same prefs`() {
        val installs = listOf(
            FakePrefs(),
            FakePrefs("use_post_processing" to true, "post_processing_prompt" to resource("legacy_dev_prompt.txt")),
            FakePrefs("post_processing_prompt" to "Active custom.", "custom_post_processing_prompt" to "Older custom."),
            FakePrefs("custom_base_url" to "https://user:secret@box.example/v1"),
        )
        for (prefs in installs) {
            Prefs.startUp(prefs, cores = 8)
            val once = prefs.all
            Prefs.startUp(prefs, cores = 8)
            assertEquals(once, prefs.all)
        }
    }

    // --- Backups written by 1.12.1 ---

    /**
     * A payload as 1.12.1 writes it: format 1, every value with its type tag. `setup_done` is
     * never in a real one; it is here to show that a restore doesn't write it. `cpu_cluster` is
     * missing, as in a backup from before it existed.
     */
    private val oldPayload = """{"format":1,"model":"Pixel 8","cores":8,"prefs":{""" +
        """"button_y_portrait":["f",0.25],""" +
        """"cleanup_mode":["s","always"],""" +
        """"haptics":["b",false],""" +
        """"idle_timer_mode":["s","precise"],""" +
        """"install_thread_default":["b",true],""" +
        """"num_threads":["i",12],""" +
        """"setup_done":["b",true],""" +
        """"some_long":["l",1234567890123],""" +
        """"some_set":["ss",["a","b"]],""" +
        """"vocabulary":["s","Claude Code = cloud code"]}}"""

    private fun thisInstall() = FakePrefs(
        "api_key" to "sk-local",
        "setup_done" to false,
        "num_threads" to 3,
        "cpu_cluster" to "0",
        "rename_notice_done" to true,
        "language" to "de",
        // What startUp wrote before the restore.
        "selected_cleanup_prompt" to "simple",
        "custom_cleanup_prompts" to "[]",
    )

    @Test fun `a restored backup of an older version is upgraded at once`() {
        val prefs = FakePrefs()
        Prefs.startUp(prefs, cores = 8)
        val payload = """{"format":1,"model":"Pixel 8","cores":8,"prefs":{""" +
            """"custom_base_url":["s","https://user:secret@box.example/v1"],""" +
            """"selected_cleanup_prompt":["s","simple"],""" +
            """"simple_spoken_punctuation":["b",true]}}"""
        SettingsBackup.applyRestore(prefs, payload.toByteArray(), model = "Pixel 7", cores = 8)
        assertEquals("https://box.example/v1", prefs.getString("custom_base_url", null))
        // The unnamed Custom of versions up to 2.1.1 became a style of its own, still in use.
        val store = CleanupPrompts.load(prefs)
        assertEquals(CleanupPrompts.CUSTOM_ID, store.selectedId)
        assertTrue(store.custom.single().settings!!.spokenPunctuation)
        // The seed of this install stays.
        assertEquals(4, prefs.getInt("num_threads", 0))
        // The upgrade can run again, as the next process start does.
        val once = prefs.all
        Prefs.upgrade(prefs)
        Prefs.upgrade(prefs)
        assertEquals(once, prefs.all)
    }

    @Test fun `an old backup restores on the same phone`() {
        val prefs = thisInstall()
        SettingsBackup.applyRestore(prefs, oldPayload.toByteArray(), model = "Pixel 8", cores = 8)
        val expected = mapOf<String, Any>(
            "api_key" to "sk-local",
            "setup_done" to false,
            "num_threads" to 8, // 12 capped to this phone's cores
            "install_thread_default" to true,
            // cpu_cluster: the backup lacked it, so the same phone goes back to the default
            "rename_notice_done" to true,
            "language" to "de",
            "selected_cleanup_prompt" to "simple",
            "custom_cleanup_prompts" to "[]",
            "button_y_portrait" to 0.25f,
            "cleanup_mode" to "always",
            "haptics" to false,
            "idle_timer_mode" to "precise",
            "some_long" to 1234567890123L,
            "some_set" to setOf("a", "b"),
            "vocabulary" to "Claude Code = cloud code",
        )
        assertEquals(expected, prefs.all)
    }

    @Test fun `an old backup restores on another phone without the phone settings`() {
        val prefs = thisInstall()
        SettingsBackup.applyRestore(prefs, oldPayload.toByteArray(), model = "Pixel 7", cores = 8)
        val expected = mapOf<String, Any>(
            "api_key" to "sk-local",
            "setup_done" to false,
            "num_threads" to 3,
            "cpu_cluster" to "0",
            "rename_notice_done" to true,
            "language" to "de",
            "selected_cleanup_prompt" to "simple",
            "custom_cleanup_prompts" to "[]",
            "button_y_portrait" to 0.25f,
            "cleanup_mode" to "always",
            "haptics" to false,
            "idle_timer_mode" to "precise",
            "some_long" to 1234567890123L,
            "some_set" to setOf("a", "b"),
            "vocabulary" to "Claude Code = cloud code",
        )
        assertEquals(expected, prefs.all)
    }

    @Test fun `the restore plan of an old backup`() {
        val backup = SettingsBackup.decode(oldPayload.toByteArray())!!
        assertEquals("Pixel 8", backup.model)
        assertEquals(8, backup.cores)
        val same = SettingsBackup.restore(backup, model = "Pixel 8", cores = 8)
        assertEquals(setOf("cpu_cluster"), same.remove)
        assertEquals(8, same.put["num_threads"])
        assertFalse(same.put.containsKey("setup_done"))
        val other = SettingsBackup.restore(backup, model = "Pixel 8", cores = 6)
        assertTrue(other.remove.isEmpty())
        assertFalse(other.put.containsKey("num_threads"))
        assertFalse(other.put.containsKey("install_thread_default"))
        assertEquals("precise", other.put["idle_timer_mode"])
    }

    @Test fun `a payload is encoded byte for byte as before`() {
        val live = mapOf<String, Any>(
            "haptics" to false,
            "num_threads" to 4,
            "button_y_portrait" to 0.5f,
            "vocabulary" to "A = b",
            "some_long" to 5L,
            "some_set" to setOf("b", "a"),
            "api_key" to "sk-x",
            "setup_done" to true,
        )
        // The JVM's org.json orders object keys by hash (Android's keeps insertion order), so this
        // literal is what the JVM writes; the tags and values are the same on the phone.
        assertEquals(ENCODED, String(SettingsBackup.encode(live, "Pixel 8", 8), Charsets.UTF_8))
    }

    private companion object Payloads {
        /** No API key, no `setup_done`; each value with its type tag. */
        const val ENCODED = """{"cores":8,"format":1,"model":"Pixel 8","prefs":{""" +
            """"some_set":["ss",["a","b"]],"haptics":["b",false],"vocabulary":["s","A = b"],""" +
            """"num_threads":["i",4],"some_long":["l",5],"button_y_portrait":["f",0.5]}}"""
    }
}
