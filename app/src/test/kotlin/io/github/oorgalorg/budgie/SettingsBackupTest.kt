package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsBackupTest {
    private val live = mapOf<String, Any>(
        Prefs.USE_LOCAL.key to true,
        Prefs.VOCABULARY.key to "Claude Code = cloud code",
        Prefs.CUSTOM_CLEANUP_PROMPTS.key to """[{"id":"a","name":"Notes","text":"Keep names"}]""",
        Prefs.SELECTED_CLEANUP_PROMPT.key to "a",
        Prefs.CLEANUP_MODE.key to Prefs.CLEANUP_ALWAYS,
        Prefs.NUM_THREADS.key to 2,
        Prefs.INSTALL_THREAD_DEFAULT.key to false,
        Prefs.CPU_CLUSTER.key to "1",
        Prefs.SETUP_DONE.key to true,
        Prefs.ACCESSIBILITY_CONSENT.key to true,
        "api_key" to "sk-openai",
        "openrouter_api_key" to "sk-or",
        "anthropic_api_key" to "sk-ant",
        "gemini_api_key" to "AIza",
        "custom_api_key" to "sk-custom",
        CUSTOM_BASE_URL_PREF to "https://whisper.example/v1",
        "transcription_provider" to "openai",
        "some_long" to 1234567890123L,
        "some_float" to 0.25f,
        "some_set" to setOf("b", "a"),
    )

    private fun roundTrip(map: Map<String, Any> = live, model: String = "Pixel 8", cores: Int = 8) =
        SettingsBackup.decode(SettingsBackup.encode(map, model, cores))!!

    @Test fun `backup keeps general settings and their types`() {
        val backup = roundTrip()
        assertEquals("Pixel 8", backup.model)
        assertEquals(8, backup.cores)
        assertEquals(true, backup.entries[Prefs.USE_LOCAL.key])
        assertEquals("Claude Code = cloud code", backup.entries[Prefs.VOCABULARY.key])
        assertEquals("""[{"id":"a","name":"Notes","text":"Keep names"}]""", backup.entries[Prefs.CUSTOM_CLEANUP_PROMPTS.key])
        assertEquals("a", backup.entries[Prefs.SELECTED_CLEANUP_PROMPT.key])
        assertEquals(Prefs.CLEANUP_ALWAYS, backup.entries[Prefs.CLEANUP_MODE.key])
        assertEquals("https://whisper.example/v1", backup.entries[CUSTOM_BASE_URL_PREF])
        assertEquals(2, backup.entries[Prefs.NUM_THREADS.key])
        assertEquals(1234567890123L, backup.entries["some_long"])
        assertEquals(0.25f, backup.entries["some_float"])
        assertEquals(setOf("a", "b"), backup.entries["some_set"])
    }

    @Test fun `restore keeps a Custom cleanup style`() {
        val custom = live + mapOf(
            Prefs.SELECTED_CLEANUP_PROMPT.key to "simple",
            Prefs.SIMPLE_REWRITE_LEVEL.key to "standard",
            Prefs.SIMPLE_FIX_RECOGNITION.key to true,
            Prefs.SIMPLE_QUESTION_MARKS.key to true,
            Prefs.SIMPLE_DROP_RESTARTS.key to true,
            Prefs.SIMPLE_KEEP_CORRECTIONS.key to true,
            Prefs.SIMPLE_REMOVE_FILLERS.key to true,
            Prefs.SIMPLE_FORMAT_LISTS.key to false,
            Prefs.SIMPLE_SPOKEN_PUNCTUATION.key to false,
            Prefs.CLEANUP_TONE.key to "casual",
            Prefs.CLEANUP_TECHNICAL.key to false,
            Prefs.CLEANUP_CUSTOM_STYLE.key to "standard,casual,1,1,1,1,1,0,0,0",
            Prefs.COMPACT_LENGTH.key to "shorten",
        )
        val restore = SettingsBackup.restore(roundTrip(custom), model = "Pixel 8", cores = 8)
        assertEquals("simple", restore.put[Prefs.SELECTED_CLEANUP_PROMPT.key])
        assertEquals("standard", restore.put[Prefs.SIMPLE_REWRITE_LEVEL.key])
        assertEquals(false, restore.put[Prefs.SIMPLE_FORMAT_LISTS.key])
        assertEquals("casual", restore.put[Prefs.CLEANUP_TONE.key])
        assertEquals(false, restore.put[Prefs.CLEANUP_TECHNICAL.key])
        assertEquals("standard,casual,1,1,1,1,1,0,0,0", restore.put[Prefs.CLEANUP_CUSTOM_STYLE.key])
        assertEquals("shorten", restore.put[Prefs.COMPACT_LENGTH.key])
        assertTrue(Prefs.fitsDeclaredType(Prefs.SIMPLE_FORMAT_LISTS.key, false))
        assertTrue(Prefs.fitsDeclaredType(Prefs.CLEANUP_CUSTOM_STYLE.key, "standard,casual,1,1,1,1,1,0,0,0"))
        val prefs = FakePrefs()
        SettingsBackup.applyRestore(prefs, SettingsBackup.encode(custom, "Pixel 8", 8), model = "Pixel 8", cores = 8)
        // The next start.
        CleanupPrompts.migratePrefs(prefs)
        assertEquals(CleanupPrompts.CUSTOM_TITLE, CleanupPrompts.selectedName(prefs))
    }

    @Test fun `backup leaves out API keys and the setup flags`() {
        val payload = String(SettingsBackup.encode(live, "Pixel 8", 8), Charsets.UTF_8)
        for (secret in listOf("sk-openai", "sk-or", "sk-ant", "AIza", "sk-custom")) {
            assertFalse(secret, payload.contains(secret))
        }
        val backup = roundTrip()
        for (key in SettingsBackup.NOT_BACKED_UP) assertFalse(key, backup.entries.containsKey(key))
        assertTrue(SettingsBackup.NOT_BACKED_UP.containsAll(CloudProvider.entries.map { it.keyPref }))
        assertTrue(Prefs.SETUP_DONE.key in SettingsBackup.NOT_BACKED_UP)
        assertTrue(Prefs.ACCESSIBILITY_CONSENT.key in SettingsBackup.NOT_BACKED_UP)
    }

    @Test fun `the same settings give the same payload`() {
        val shuffled = live.entries.reversed().associate { it.key to it.value }
        assertTrue(SettingsBackup.encode(live, "Pixel 8", 8).contentEquals(SettingsBackup.encode(shuffled, "Pixel 8", 8)))
    }

    @Test fun `a broken payload restores nothing`() {
        assertNull(SettingsBackup.decode("not json".toByteArray()))
        assertNull(SettingsBackup.decode("""{"format":99,"model":"x","cores":1,"prefs":{}}""".toByteArray()))
    }

    @Test fun `restore on the same phone brings back the thread count and CPU cluster`() {
        val restore = SettingsBackup.restore(roundTrip(), model = "Pixel 8", cores = 8)
        assertEquals(2, restore.put[Prefs.NUM_THREADS.key])
        assertEquals(false, restore.put[Prefs.INSTALL_THREAD_DEFAULT.key])
        assertEquals("1", restore.put[Prefs.CPU_CLUSTER.key])
        assertEquals("Claude Code = cloud code", restore.put[Prefs.VOCABULARY.key])
        assertTrue(restore.remove.isEmpty())
    }

    @Test fun `restore on the same phone removes phone settings the backup lacked`() {
        val old = live - Prefs.INSTALL_THREAD_DEFAULT.key - Prefs.CPU_CLUSTER.key
        val restore = SettingsBackup.restore(roundTrip(old), model = "Pixel 8", cores = 8)
        assertEquals(setOf(Prefs.INSTALL_THREAD_DEFAULT.key, Prefs.CPU_CLUSTER.key), restore.remove)
    }

    @Test fun `restore caps the thread count to this phone cores`() {
        val restore = SettingsBackup.restore(roundTrip(live + (Prefs.NUM_THREADS.key to 12)), model = "Pixel 8", cores = 8)
        assertEquals(8, restore.put[Prefs.NUM_THREADS.key])
    }

    @Test fun `restore on another model keeps this phone settings`() {
        val restore = SettingsBackup.restore(roundTrip(), model = "Pixel 7", cores = 8)
        for (key in SettingsBackup.PHONE_SPECIFIC) assertFalse(key, restore.put.containsKey(key))
        assertTrue(restore.remove.isEmpty())
        assertEquals(true, restore.put[Prefs.USE_LOCAL.key])
    }

    @Test fun `restore with another core count keeps this phone settings`() {
        val restore = SettingsBackup.restore(roundTrip(), model = "Pixel 8", cores = 6)
        for (key in SettingsBackup.PHONE_SPECIFIC) assertFalse(key, restore.put.containsKey(key))
    }

    @Test fun `restore never writes API keys or setup flags, even from a payload that has them`() {
        val forged = """{"format":1,"model":"Pixel 8","cores":8,"prefs":{
            "api_key":["s","leaked"],"setup_done":["b",true],"accessibility_consent":["b",true],
            "vocabulary":["s","X = y"]}}"""
        val restore = SettingsBackup.restore(SettingsBackup.decode(forged.toByteArray())!!, "Pixel 8", 8)
        assertEquals(mapOf<String, Any>(Prefs.VOCABULARY.key to "X = y"), restore.put.filterKeys { it !in SettingsBackup.PHONE_SPECIFIC })
    }

    @Test fun `restore skips values whose type differs from the declaration (review round 1)`() {
        // A typed read of such a value would throw at every start of the app.
        val damaged = """{"format":1,"model":"Pixel 8","cores":8,"prefs":{
            "haptics":["s","yes"],"max_recording_minutes":["s","10"],"button_y_portrait":["i",1],
            "language":["b",true],"num_threads":["s","4"],"cpu_cluster":["i",1],
            "edge_glow":["b",true],"made_up_key":["i",7]}}"""
        val restore = SettingsBackup.restore(SettingsBackup.decode(damaged.toByteArray())!!, "Pixel 8", 8)
        assertEquals(mapOf<String, Any>(Prefs.EDGE_GLOW.key to true, "made_up_key" to 7), restore.put)
        // A same-phone key with a wrong type is neither written nor removed: this install keeps its own.
        assertEquals(setOf(Prefs.INSTALL_THREAD_DEFAULT.key), restore.remove)
    }

    @Test fun `applyRestore of a wrong type leaves typed reads working (review round 1)`() {
        val prefs = FakePrefs(Prefs.HAPTICS to false)
        val damaged = """{"format":1,"model":"Pixel 8","cores":8,"prefs":{"haptics":["i",1],"edge_glow":["b",true]}}"""
        SettingsBackup.applyRestore(prefs, damaged.toByteArray(), model = "Pixel 8", cores = 8)
        assertEquals(false, prefs[Prefs.HAPTICS])
        assertEquals(true, prefs[Prefs.EDGE_GLOW])
    }

    @Test fun `applyRestore overlays the backup and keeps this install's keys`() {
        val prefs = FakePrefs(
            "api_key" to "sk-local",
            Prefs.NUM_THREADS.key to 3,
            Prefs.INSTALL_THREAD_DEFAULT.key to true,
            Prefs.RENAME_NOTICE_DONE.key to true,
        )
        SettingsBackup.applyRestore(prefs, SettingsBackup.encode(live, "Pixel 8", 8), model = "Pixel 7", cores = 8)
        assertEquals("sk-local", prefs.getString("api_key", null))
        assertEquals(3, prefs.getInt(Prefs.NUM_THREADS.key, 0))
        assertEquals(true, prefs.getBoolean(Prefs.INSTALL_THREAD_DEFAULT.key, false))
        assertEquals(true, prefs.getBoolean(Prefs.RENAME_NOTICE_DONE.key, false))
        assertEquals("Claude Code = cloud code", prefs.getString(Prefs.VOCABULARY.key, null))
        assertFalse(prefs.contains(Prefs.SETUP_DONE.key))
        assertFalse(prefs.contains("openrouter_api_key"))
    }

    @Test fun `changes to API keys and setup flags schedule no backup`() {
        assertFalse(SettingsBackup.affectsBackup("api_key"))
        assertFalse(SettingsBackup.affectsBackup(Prefs.SETUP_DONE.key))
        assertTrue(SettingsBackup.affectsBackup(Prefs.VOCABULARY.key))
        assertTrue(SettingsBackup.affectsBackup(null))
    }

    // --- PR 6: the sets come from the declarations and keep their contents ---

    @Test fun `the never and same-phone sets are exactly these`() {
        assertEquals(
            setOf(
                "api_key", "openrouter_api_key", "anthropic_api_key", "gemini_api_key", "custom_api_key",
                "setup_done", "accessibility_consent",
                "prompt_vocab_folder_uri", "prompt_vocab_folder_sync", "prompt_vocab_file_sha256",
                "update_check_at", "update_check_cache",
            ),
            SettingsBackup.NOT_BACKED_UP,
        )
        assertEquals(setOf("num_threads", "install_thread_default", "cpu_cluster"), SettingsBackup.PHONE_SPECIFIC)
    }

    @Test fun `the sets are derived from the declared backup rules`() {
        fun keysWith(rule: BackupRule) = Prefs.declared.filter { it.backup == rule }.map { it.key }.toSet()
        assertEquals(keysWith(BackupRule.NEVER), SettingsBackup.NOT_BACKED_UP)
        assertEquals(keysWith(BackupRule.SAME_PHONE), SettingsBackup.PHONE_SPECIFIC)
        for (key in SettingsBackup.NOT_BACKED_UP) assertEquals(key, BackupRule.NEVER, Prefs.backupRule(key))
        for (key in SettingsBackup.PHONE_SPECIFIC) assertEquals(key, BackupRule.SAME_PHONE, Prefs.backupRule(key))
    }
}
