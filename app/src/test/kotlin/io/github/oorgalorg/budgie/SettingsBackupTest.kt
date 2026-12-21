package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
        "api_key" to "sk-openai",
        "openrouter_api_key" to "sk-or",
        "anthropic_api_key" to "sk-ant",
        "gemini_api_key" to "AIza",
        "custom_api_key" to "sk-custom",
        CUSTOM_BASE_URL_PREF to "https://whisper.example/v1",
        "transcription_provider" to "openai",
    )

    @Test fun `backup keeps general settings and custom prompts`() {
        val backup = SettingsBackup.backupEntries(live, model = "Pixel 8", cores = 8)
        assertEquals(true, backup[Prefs.USE_LOCAL])
        assertEquals("Claude Code = cloud code", backup[Prefs.VOCABULARY])
        assertEquals("""[{"id":"a","name":"Notes","text":"Keep names"}]""", backup[Prefs.CUSTOM_CLEANUP_PROMPTS])
        assertEquals("a", backup[Prefs.SELECTED_CLEANUP_PROMPT])
        assertEquals(Prefs.CLEANUP_ALWAYS, backup[Prefs.CLEANUP_MODE])
        assertEquals("https://whisper.example/v1", backup[CUSTOM_BASE_URL_PREF])
        assertEquals("openai", backup["transcription_provider"])
        assertEquals(2, backup[Prefs.NUM_THREADS])
        assertEquals("Pixel 8", backup[SettingsBackup.BACKUP_DEVICE_MODEL])
        assertEquals(8, backup[SettingsBackup.BACKUP_CORE_COUNT])
    }

    @Test fun `backup leaves out API keys`() {
        val backup = SettingsBackup.backupEntries(live, model = "Pixel 8", cores = 8)
        for (key in SettingsBackup.EXCLUDED_KEYS) {
            assertFalse(key, backup.containsKey(key))
        }
        assertTrue(SettingsBackup.EXCLUDED_KEYS.containsAll(CloudProvider.entries.map { it.keyPref }))
    }

    @Test fun `restore keeps this phone thread count and API keys`() {
        val backup = SettingsBackup.backupEntries(live, model = "Pixel 8", cores = 8) + mapOf(
            Prefs.NUM_THREADS to 8,
            "api_key" to "leaked",
        )
        val phone = mapOf<String, Any>(
            Prefs.NUM_THREADS to 3,
            Prefs.INSTALL_THREAD_DEFAULT to true,
            "api_key" to "sk-local",
        )
        val restored = SettingsBackup.restoredSettings(backup, phone, cores = 8, model = "Pixel 8")
        assertEquals(3, restored[Prefs.NUM_THREADS])
        assertEquals(true, restored[Prefs.INSTALL_THREAD_DEFAULT])
        assertEquals("sk-local", restored["api_key"])
        assertEquals("Claude Code = cloud code", restored[Prefs.VOCABULARY])
        assertFalse(restored.containsKey("openrouter_api_key"))
        assertFalse(restored.containsKey(SettingsBackup.BACKUP_DEVICE_MODEL))
    }

    @Test fun `restore copies the thread count when model and cores match`() {
        val backup = SettingsBackup.backupEntries(live, model = "Pixel 8", cores = 8)
        val restored = SettingsBackup.restoredSettings(backup, emptyMap<String, Any>(), cores = 8, model = "Pixel 8")
        assertEquals(2, restored[Prefs.NUM_THREADS])
        assertEquals(false, restored[Prefs.INSTALL_THREAD_DEFAULT])
        assertEquals("Claude Code = cloud code", restored[Prefs.VOCABULARY])
        assertFalse(restored.containsKey("api_key"))
    }

    @Test fun `restore caps a matching thread count to this phone cores`() {
        val backup = SettingsBackup.backupEntries(live + (Prefs.NUM_THREADS to 12), model = "Pixel 8", cores = 8)
        val restored = SettingsBackup.restoredSettings(backup, emptyMap<String, Any>(), cores = 8, model = "Pixel 8")
        assertEquals(8, restored[Prefs.NUM_THREADS])
    }

    @Test fun `restore keeps this phone thread count when the model differs`() {
        val backup = SettingsBackup.backupEntries(live, model = "Pixel 8", cores = 8)
        val restored = SettingsBackup.restoredSettings(backup, emptyMap<String, Any>(), cores = 8, model = "Pixel 7")
        assertEquals(LocalTranscriber.defaultThreadsForInstall(8), restored[Prefs.NUM_THREADS])
        assertEquals(true, restored[Prefs.INSTALL_THREAD_DEFAULT])
    }

    @Test fun `restore keeps this phone thread count when the core count differs`() {
        val backup = SettingsBackup.backupEntries(live, model = "Pixel 8", cores = 8)
        val restored = SettingsBackup.restoredSettings(backup, emptyMap<String, Any>(), cores = 6, model = "Pixel 8")
        assertEquals(LocalTranscriber.defaultThreadsForInstall(6), restored[Prefs.NUM_THREADS])
        assertEquals(true, restored[Prefs.INSTALL_THREAD_DEFAULT])
        assertEquals(3, restored[Prefs.NUM_THREADS])
    }
}
