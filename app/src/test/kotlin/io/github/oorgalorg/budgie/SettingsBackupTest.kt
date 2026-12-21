package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SettingsBackupTest {
    private val live = mapOf<String, Any>(
        Prefs.USE_LOCAL to true,
        Prefs.VOCABULARY to "Claude Code = cloud code",
        Prefs.CUSTOM_CLEANUP_PROMPTS to """[{"id":"a","name":"Notes","text":"Keep names"}]""",
        Prefs.SELECTED_CLEANUP_PROMPT to "a",
        Prefs.CLEANUP_MODE to Prefs.CLEANUP_ALWAYS,
        Prefs.NUM_THREADS to 2,
        Prefs.INSTALL_THREAD_DEFAULT to false,
        Prefs.CPU_CLUSTER to "1",
        Prefs.SETUP_DONE to true,
        AccessibilityDisclosure.CONSENT_PREF to true,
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
        assertEquals(true, backup.entries[Prefs.USE_LOCAL])
        assertEquals("Claude Code = cloud code", backup.entries[Prefs.VOCABULARY])
        assertEquals("""[{"id":"a","name":"Notes","text":"Keep names"}]""", backup.entries[Prefs.CUSTOM_CLEANUP_PROMPTS])
        assertEquals("a", backup.entries[Prefs.SELECTED_CLEANUP_PROMPT])
        assertEquals(Prefs.CLEANUP_ALWAYS, backup.entries[Prefs.CLEANUP_MODE])
        assertEquals("https://whisper.example/v1", backup.entries[CUSTOM_BASE_URL_PREF])
        assertEquals(2, backup.entries[Prefs.NUM_THREADS])
        assertEquals(1234567890123L, backup.entries["some_long"])
        assertEquals(0.25f, backup.entries["some_float"])
        assertEquals(setOf("a", "b"), backup.entries["some_set"])
    }

    @Test fun `backup leaves out API keys and the setup flags`() {
        val payload = String(SettingsBackup.encode(live, "Pixel 8", 8), Charsets.UTF_8)
        for (secret in listOf("sk-openai", "sk-or", "sk-ant", "AIza", "sk-custom")) {
            assertFalse(secret, payload.contains(secret))
        }
        val backup = roundTrip()
        for (key in SettingsBackup.NOT_BACKED_UP) assertFalse(key, backup.entries.containsKey(key))
        assertTrue(SettingsBackup.NOT_BACKED_UP.containsAll(CloudProvider.entries.map { it.keyPref }))
        assertTrue(Prefs.SETUP_DONE in SettingsBackup.NOT_BACKED_UP)
        assertTrue(AccessibilityDisclosure.CONSENT_PREF in SettingsBackup.NOT_BACKED_UP)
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
        assertEquals(2, restore.put[Prefs.NUM_THREADS])
        assertEquals(false, restore.put[Prefs.INSTALL_THREAD_DEFAULT])
        assertEquals("1", restore.put[Prefs.CPU_CLUSTER])
        assertEquals("Claude Code = cloud code", restore.put[Prefs.VOCABULARY])
        assertTrue(restore.remove.isEmpty())
    }

    @Test fun `restore on the same phone removes phone settings the backup lacked`() {
        val old = live - Prefs.INSTALL_THREAD_DEFAULT - Prefs.CPU_CLUSTER
        val restore = SettingsBackup.restore(roundTrip(old), model = "Pixel 8", cores = 8)
        assertEquals(setOf(Prefs.INSTALL_THREAD_DEFAULT, Prefs.CPU_CLUSTER), restore.remove)
    }

    @Test fun `restore caps the thread count to this phone cores`() {
        val restore = SettingsBackup.restore(roundTrip(live + (Prefs.NUM_THREADS to 12)), model = "Pixel 8", cores = 8)
        assertEquals(8, restore.put[Prefs.NUM_THREADS])
    }

    @Test fun `restore on another model keeps this phone settings`() {
        val restore = SettingsBackup.restore(roundTrip(), model = "Pixel 7", cores = 8)
        for (key in SettingsBackup.PHONE_SPECIFIC) assertFalse(key, restore.put.containsKey(key))
        assertTrue(restore.remove.isEmpty())
        assertEquals(true, restore.put[Prefs.USE_LOCAL])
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
        assertEquals(mapOf<String, Any>(Prefs.VOCABULARY to "X = y"), restore.put.filterKeys { it !in SettingsBackup.PHONE_SPECIFIC })
    }

    @Test fun `applyRestore overlays the backup and keeps this install's keys`() {
        val prefs = FakePrefs(
            "api_key" to "sk-local",
            Prefs.NUM_THREADS to 3,
            Prefs.INSTALL_THREAD_DEFAULT to true,
            Prefs.RENAME_NOTICE_DONE to true,
        )
        SettingsBackup.applyRestore(prefs, SettingsBackup.encode(live, "Pixel 8", 8), model = "Pixel 7", cores = 8)
        assertEquals("sk-local", prefs.getString("api_key", null))
        assertEquals(3, prefs.getInt(Prefs.NUM_THREADS, 0))
        assertEquals(true, prefs.getBoolean(Prefs.INSTALL_THREAD_DEFAULT, false))
        assertEquals(true, prefs.getBoolean(Prefs.RENAME_NOTICE_DONE, false))
        assertEquals("Claude Code = cloud code", prefs.getString(Prefs.VOCABULARY, null))
        assertFalse(prefs.contains(Prefs.SETUP_DONE))
        assertFalse(prefs.contains("openrouter_api_key"))
    }

    @Test fun `changes to API keys and setup flags schedule no backup`() {
        assertFalse(SettingsBackup.affectsBackup("api_key"))
        assertFalse(SettingsBackup.affectsBackup(Prefs.SETUP_DONE))
        assertTrue(SettingsBackup.affectsBackup(Prefs.VOCABULARY))
        assertTrue(SettingsBackup.affectsBackup(null))
    }
}
