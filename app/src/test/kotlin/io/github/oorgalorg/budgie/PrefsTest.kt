package io.github.oorgalorg.budgie

import io.github.oorgalorg.budgie.BackupRule.BACKED_UP
import io.github.oorgalorg.budgie.BackupRule.NEVER
import io.github.oorgalorg.budgie.BackupRule.SAME_PHONE
import io.github.oorgalorg.budgie.PrefType.BOOLEAN
import io.github.oorgalorg.budgie.PrefType.FLOAT
import io.github.oorgalorg.budgie.PrefType.INT
import io.github.oorgalorg.budgie.PrefType.STRING
import io.github.oorgalorg.budgie.Prefs.ButtonPosition
import io.github.oorgalorg.budgie.Prefs.buttonPosition
import io.github.oorgalorg.budgie.Prefs.cleanupMode
import io.github.oorgalorg.budgie.Prefs.cleanupModeStored
import io.github.oorgalorg.budgie.Prefs.geminiThinkingLevel
import io.github.oorgalorg.budgie.Prefs.overlayKeyboardOnly
import io.github.oorgalorg.budgie.Prefs.putButtonPosition
import io.github.oorgalorg.budgie.Prefs.seedInstallThreads
import io.github.oorgalorg.budgie.Prefs.threadChoiceDefault
import io.github.oorgalorg.budgie.Prefs.translationLanguages
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PrefsTest {

    /** One line of the table in docs/specs/06-settings-and-prefs.md, "The prefs". */
    private data class Golden(val key: String, val type: PrefType, val default: Any?, val backup: BackupRule)

    /**
     * Every key, type, default and backup rule, written out. These strings and types are in the
     * prefs of existing installs and in their backups: a change here wipes a setting or crashes
     * the app with ClassCastException. Change this table only with an upgrade path.
     */
    private val goldenTable: List<Golden> = listOf(
        Golden("use_local", BOOLEAN, true, BACKED_UP),
        Golden("model_name", STRING, "", BACKED_UP),
        Golden("language", STRING, "", BACKED_UP),
        Golden("vocabulary", STRING, null, BACKED_UP),
        Golden("post_processing_prompt", STRING, null, BACKED_UP),
        Golden("custom_post_processing_prompt", STRING, null, BACKED_UP),
        Golden("custom_cleanup_prompts", STRING, null, BACKED_UP),
        Golden("custom_cleanup_prompts_unreadable", STRING, null, BACKED_UP),
        Golden("custom_cleanup_prompts_unreadable_newest", STRING, null, BACKED_UP),
        Golden("selected_cleanup_prompt", STRING, null, BACKED_UP),
        Golden("simple_fix_recognition", BOOLEAN, true, BACKED_UP),
        Golden("simple_question_marks", BOOLEAN, true, BACKED_UP),
        Golden("simple_drop_restarts", BOOLEAN, true, BACKED_UP),
        Golden("simple_keep_corrections", BOOLEAN, true, BACKED_UP),
        Golden("simple_format_lists", BOOLEAN, true, BACKED_UP),
        Golden("simple_spoken_punctuation", BOOLEAN, false, BACKED_UP),
        Golden("simple_remove_fillers", BOOLEAN, true, BACKED_UP),
        Golden("cleanup_extra_instructions", STRING, null, BACKED_UP),
        Golden("simple_rewrite_level", STRING, "standard", BACKED_UP),
        Golden("cleanup_tone", STRING, "mine", BACKED_UP),
        Golden("cleanup_technical", BOOLEAN, false, BACKED_UP),
        Golden("cleanup_custom_style", STRING, null, BACKED_UP),
        Golden("cleanup_compact_length", STRING, "shorten", BACKED_UP),
        Golden("hot_bar_remember_style", STRING, "app", BACKED_UP),
        Golden("hot_bar_remember_tone", STRING, "app", BACKED_UP),
        Golden("hot_bar_remember_language", STRING, "app", BACKED_UP),
        Golden("hot_bar_apps", STRING, null, BACKED_UP),
        Golden("hot_bar_language", STRING, null, BACKED_UP),
        Golden("overlay_mode", STRING, "keyboard", BACKED_UP),
        Golden("keep_button_with_keyboard", BOOLEAN, true, BACKED_UP),
        Golden("prompt_vocab_folder_uri", STRING, null, NEVER),
        Golden("prompt_vocab_folder_sync", BOOLEAN, false, NEVER),
        Golden("prompt_vocab_file_sha256", STRING, null, NEVER),
        Golden("app_list", STRING, "", BACKED_UP),
        Golden("app_list_mode", STRING, "hide", BACKED_UP),
        Golden("cancel_on_screen_off", BOOLEAN, true, BACKED_UP),
        Golden("haptics", BOOLEAN, true, BACKED_UP),
        Golden("edge_glow", BOOLEAN, false, BACKED_UP),
        Golden("edge_glow_width_dp", INT, 14, BACKED_UP),
        Golden("button_size_dp", INT, 44, BACKED_UP),
        Golden("button_outline", BOOLEAN, false, BACKED_UP),
        Golden("button_state_words", BOOLEAN, false, BACKED_UP),
        Golden("hold_ms", INT, 800, BACKED_UP),
        Golden("keep_screen_on", BOOLEAN, true, BACKED_UP),
        Golden("button_color_idle", INT, 0, BACKED_UP),
        Golden("button_color_recording", INT, 0, BACKED_UP),
        Golden("button_color_cleanup", INT, 0, BACKED_UP),
        Golden("button_opacity_idle", INT, 100, BACKED_UP),
        Golden("button_opacity_recording", INT, 100, BACKED_UP),
        Golden("button_opacity_cleanup", INT, 100, BACKED_UP),
        Golden("budgie_animations", BOOLEAN, true, BACKED_UP),
        Golden("perch_step_dp", INT, 40, BACKED_UP),
        Golden("perch_text_percent", INT, 100, BACKED_UP),
        Golden("trim_silence", BOOLEAN, true, BACKED_UP),
        Golden("clean_audio", BOOLEAN, true, BACKED_UP),
        Golden("live_transcription", BOOLEAN, true, BACKED_UP),
        Golden("num_threads", INT, LocalTranscriber.DEFAULT_THREADS, SAME_PHONE),
        Golden("install_thread_default", BOOLEAN, false, SAME_PHONE),
        Golden("cpu_cluster", STRING, "auto", SAME_PHONE),
        Golden("max_recording_minutes", INT, 10, BACKED_UP),
        Golden("idle_release_minutes", INT, 5, BACKED_UP),
        Golden("release_on_screen_off", BOOLEAN, false, BACKED_UP),
        Golden("lazy_model_load", BOOLEAN, true, BACKED_UP),
        Golden("mic_source", STRING, "voice_recognition", BACKED_UP),
        Golden("gemini_thinking_level", STRING, null, BACKED_UP),
        Golden("cleanup_mode", STRING, null, BACKED_UP),
        Golden("use_post_processing", BOOLEAN, false, BACKED_UP),
        Golden("translation_languages", STRING, null, BACKED_UP),
        Golden("setup_done", BOOLEAN, false, NEVER),
        Golden("accessibility_consent", BOOLEAN, false, NEVER),
        Golden("setup_input_paths", STRING, "floating", BACKED_UP),
        Golden("rename_notice_done", BOOLEAN, false, BACKED_UP),
        Golden("button_right_edge_portrait", BOOLEAN, true, BACKED_UP),
        Golden("button_right_edge_landscape", BOOLEAN, true, BACKED_UP),
        Golden("button_y_portrait", FLOAT, 0.5f, BACKED_UP),
        Golden("button_y_landscape", FLOAT, 0.5f, BACKED_UP),
        Golden("button_display", STRING, "", BACKED_UP),
        Golden("include_beta_releases", BOOLEAN, false, BACKED_UP),
        Golden("update_check_at", STRING, null, NEVER),
        Golden("update_check_cache", STRING, null, NEVER),
        // The cloud prefs of PR 2's provider table: absent until set; their defaults live in the table.
        Golden("transcription_provider", STRING, null, BACKED_UP),
        Golden("post_processing_provider", STRING, null, BACKED_UP),
        Golden("openai_transcription_model", STRING, null, BACKED_UP),
        Golden("openai_post_processing_model", STRING, null, BACKED_UP),
        Golden("openrouter_transcription_model", STRING, null, BACKED_UP),
        Golden("openrouter_post_processing_model", STRING, null, BACKED_UP),
        Golden("anthropic_post_processing_model", STRING, null, BACKED_UP),
        Golden("gemini_transcription_model", STRING, null, BACKED_UP),
        Golden("gemini_post_processing_model", STRING, null, BACKED_UP),
        Golden("custom_transcription_model", STRING, null, BACKED_UP),
        Golden("custom_post_processing_model", STRING, null, BACKED_UP),
        Golden("custom_base_url", STRING, null, BACKED_UP),
        Golden("api_key", STRING, null, NEVER),
        Golden("openrouter_api_key", STRING, null, NEVER),
        Golden("anthropic_api_key", STRING, null, NEVER),
        Golden("gemini_api_key", STRING, null, NEVER),
        Golden("custom_api_key", STRING, null, NEVER),
    )

    private fun Pref<*>.golden() = Golden(key, type, default, backup)

    // --- The declarations ---

    @Test fun `every declaration matches the golden table`() {
        val declared = Prefs.declared.map { it.golden() }.sortedBy { it.key }
        assertEquals(goldenTable.sortedBy { it.key }, declared)
    }

    @Test fun `declared keys are unique and none is missing from the list`() {
        val keys = Prefs.declared.map { it.key }
        assertEquals(keys.size, keys.toSet().size)
        // `declared` built before the declarations it lists would hold nulls.
        assertFalse(Prefs.declared.any { (it as Pref<*>?) == null })
    }

    @Test fun `the named declarations carry the table's keys`() {
        val named = mapOf(
            Prefs.USE_LOCAL to "use_local", Prefs.MODEL_NAME to "model_name", Prefs.LANGUAGE to "language",
            Prefs.VOCABULARY to "vocabulary", Prefs.POST_PROCESSING_PROMPT to "post_processing_prompt",
            Prefs.CUSTOM_POST_PROCESSING_PROMPT to "custom_post_processing_prompt",
            Prefs.CUSTOM_CLEANUP_PROMPTS to "custom_cleanup_prompts",
            Prefs.CUSTOM_CLEANUP_PROMPTS_UNREADABLE to "custom_cleanup_prompts_unreadable",
            Prefs.SELECTED_CLEANUP_PROMPT to "selected_cleanup_prompt", Prefs.OVERLAY_MODE to "overlay_mode",
            Prefs.KEEP_BUTTON_WITH_KEYBOARD to "keep_button_with_keyboard",
            Prefs.BUTTON_DISPLAY to "button_display",
            Prefs.SIMPLE_FIX_RECOGNITION to "simple_fix_recognition",
            Prefs.SIMPLE_QUESTION_MARKS to "simple_question_marks",
            Prefs.SIMPLE_DROP_RESTARTS to "simple_drop_restarts",
            Prefs.SIMPLE_KEEP_CORRECTIONS to "simple_keep_corrections",
            Prefs.SIMPLE_FORMAT_LISTS to "simple_format_lists",
            Prefs.SIMPLE_SPOKEN_PUNCTUATION to "simple_spoken_punctuation",
            Prefs.SIMPLE_REMOVE_FILLERS to "simple_remove_fillers",
            Prefs.CLEANUP_EXTRA_INSTRUCTIONS to "cleanup_extra_instructions",
            Prefs.SIMPLE_REWRITE_LEVEL to "simple_rewrite_level", Prefs.CLEANUP_TONE to "cleanup_tone",
            Prefs.CLEANUP_TECHNICAL to "cleanup_technical", Prefs.CLEANUP_CUSTOM_STYLE to "cleanup_custom_style",
            Prefs.COMPACT_LENGTH to "cleanup_compact_length", Prefs.REMEMBER_STYLE to "hot_bar_remember_style",
            Prefs.REMEMBER_TONE to "hot_bar_remember_tone", Prefs.REMEMBER_LANGUAGE to "hot_bar_remember_language",
            Prefs.HOT_BAR_APPS to "hot_bar_apps", Prefs.HOT_BAR_LANGUAGE to "hot_bar_language",
            Prefs.PROMPT_FILE_FOLDER to "prompt_vocab_folder_uri", Prefs.PROMPT_FILE_SYNC to "prompt_vocab_folder_sync",
            Prefs.PROMPT_FILE_SYNCED_HASH to "prompt_vocab_file_sha256",
            Prefs.APP_LIST to "app_list", Prefs.APP_LIST_MODE to "app_list_mode",
            Prefs.CANCEL_ON_SCREEN_OFF to "cancel_on_screen_off", Prefs.HAPTICS to "haptics",
            Prefs.EDGE_GLOW to "edge_glow", Prefs.KEEP_SCREEN_ON to "keep_screen_on",
            Prefs.EDGE_GLOW_WIDTH_DP to "edge_glow_width_dp", Prefs.BUTTON_SIZE_DP to "button_size_dp",
            Prefs.BUTTON_OUTLINE to "button_outline", Prefs.BUTTON_STATE_WORDS to "button_state_words",
            Prefs.HOLD_MS to "hold_ms",
            Prefs.COLOR_IDLE to "button_color_idle", Prefs.COLOR_RECORDING to "button_color_recording",
            Prefs.COLOR_CLEANUP to "button_color_cleanup", Prefs.OPACITY_IDLE to "button_opacity_idle",
            Prefs.OPACITY_RECORDING to "button_opacity_recording", Prefs.OPACITY_CLEANUP to "button_opacity_cleanup",
            Prefs.ANIMATIONS to "budgie_animations",
            Prefs.PERCH_STEP_DP to "perch_step_dp", Prefs.PERCH_TEXT_PERCENT to "perch_text_percent",
            Prefs.TRIM_SILENCE to "trim_silence", Prefs.CLEAN_AUDIO to "clean_audio",
            Prefs.LIVE_TRANSCRIPTION to "live_transcription", Prefs.NUM_THREADS to "num_threads",
            Prefs.INSTALL_THREAD_DEFAULT to "install_thread_default", Prefs.CPU_CLUSTER to "cpu_cluster",
            Prefs.MAX_RECORDING_MINUTES to "max_recording_minutes", Prefs.IDLE_RELEASE_MINUTES to "idle_release_minutes",
            Prefs.RELEASE_ON_SCREEN_OFF to "release_on_screen_off", Prefs.LAZY_MODEL_LOAD to "lazy_model_load",
            Prefs.MIC_SOURCE to "mic_source", Prefs.GEMINI_THINKING_LEVEL to "gemini_thinking_level",
            Prefs.CLEANUP_MODE to "cleanup_mode", Prefs.USE_POST_PROCESSING to "use_post_processing",
            Prefs.TRANSLATION_LANGUAGES to "translation_languages", Prefs.SETUP_DONE to "setup_done",
            Prefs.ACCESSIBILITY_CONSENT to "accessibility_consent", Prefs.INPUT_PATHS to "setup_input_paths",
            Prefs.RENAME_NOTICE_DONE to "rename_notice_done",
            Prefs.BUTTON_RIGHT_EDGE_PORTRAIT to "button_right_edge_portrait",
            Prefs.BUTTON_RIGHT_EDGE_LANDSCAPE to "button_right_edge_landscape",
            Prefs.BUTTON_Y_PORTRAIT to "button_y_portrait", Prefs.BUTTON_Y_LANDSCAPE to "button_y_landscape",
            Prefs.INCLUDE_BETA_RELEASES to "include_beta_releases",
            Prefs.UPDATE_CHECK_AT to "update_check_at", Prefs.UPDATE_CHECK_CACHE to "update_check_cache",
        )
        assertEquals(79, named.size)
        for ((pref, key) in named) {
            assertEquals(key, pref.key)
            assertTrue(key, Prefs.declared.any { it === pref })
        }
    }

    @Test fun `the cloud prefs come from PR 2's table`() {
        val keys = Prefs.declared.associateBy { it.key }
        for (provider in CloudProvider.entries) {
            assertEquals(provider.keyPref, NEVER, keys.getValue(provider.keyPref).backup)
        }
        for (task in CloudTask.entries) {
            assertEquals(BACKED_UP, keys.getValue(task.providerPref).backup)
            for (provider in task.providers) assertEquals(BACKED_UP, keys.getValue(task.modelPref(provider)).backup)
        }
        assertEquals(BACKED_UP, keys.getValue(CUSTOM_BASE_URL_PREF).backup)
    }

    @Test fun `the thread default is computed when read, as LocalTranscriber's`() {
        assertEquals(LocalTranscriber.DEFAULT_THREADS, Prefs.NUM_THREADS.default)
        assertEquals(LocalTranscriber.DEFAULT_THREADS, FakePrefs()[Prefs.NUM_THREADS])
    }

    // --- Reads and writes ---

    @Test fun `every declaration reads its default from empty prefs`() {
        val empty = FakePrefs()
        for (pref in Prefs.declared) assertEquals(pref.key, pref.default, empty[pref])
    }

    @Test fun `a written value reads back, stored with its own type`() {
        val prefs = FakePrefs()
        prefs.edit()
            .put(Prefs.HAPTICS, false)
            .put(Prefs.IDLE_RELEASE_MINUTES, 15)
            .put(Prefs.BUTTON_Y_LANDSCAPE, 0.75f)
            .put(Prefs.MIC_SOURCE, "mic")
            .put(Prefs.CLEANUP_MODE, "never")
            .apply()
        assertFalse(prefs[Prefs.HAPTICS])
        assertEquals(15, prefs[Prefs.IDLE_RELEASE_MINUTES])
        assertEquals(0.75f, prefs[Prefs.BUTTON_Y_LANDSCAPE])
        assertEquals("mic", prefs[Prefs.MIC_SOURCE])
        assertEquals("never", prefs[Prefs.CLEANUP_MODE])
        // The raw values have the getter types Android reads them with.
        assertEquals(false, prefs.all["haptics"])
        assertEquals(15, prefs.all["idle_release_minutes"])
        assertEquals(0.75f, prefs.all["button_y_landscape"])
        assertEquals("mic", prefs.all["mic_source"])
        assertEquals("never", prefs.all["cleanup_mode"])
    }

    @Test fun `put returns the editor so writes chain into one edit`() {
        val editor = FakePrefs().edit()
        assertSame(editor, editor.put(Prefs.HAPTICS, true))
        assertSame(editor, editor.remove(Prefs.HAPTICS))
    }

    @Test fun `stored values are read back as they are`() {
        val prefs = FakePrefs(
            "use_local" to false, "num_threads" to 7, "button_y_portrait" to 0.2f, "model_name" to "whisper-base",
            "translation_languages" to "de,fr",
        )
        assertFalse(prefs[Prefs.USE_LOCAL])
        assertEquals(7, prefs[Prefs.NUM_THREADS])
        assertEquals(0.2f, prefs[Prefs.BUTTON_Y_PORTRAIT])
        assertEquals("whisper-base", prefs[Prefs.MODEL_NAME])
        assertEquals("de,fr", prefs[Prefs.TRANSLATION_LANGUAGES])
    }

    @Test fun `an optional string written null is absent`() {
        val prefs = FakePrefs(Prefs.GEMINI_THINKING_LEVEL to "HIGH")
        prefs.edit().put(Prefs.GEMINI_THINKING_LEVEL, null).apply()
        assertFalse(prefs.contains("gemini_thinking_level"))
        assertNull(prefs[Prefs.GEMINI_THINKING_LEVEL])
    }

    @Test fun `remove takes the declaration`() {
        val prefs = FakePrefs(Prefs.CPU_CLUSTER to "2")
        prefs.edit().remove(Prefs.CPU_CLUSTER).apply()
        assertFalse(prefs.contains("cpu_cluster"))
        assertEquals("auto", prefs[Prefs.CPU_CLUSTER])
    }

    @Test fun `a pref is read with the getter of its type`() {
        // Android throws ClassCastException for a stored value of another type; so does FakePrefs.
        assertThrows(ClassCastException::class.java) { FakePrefs("haptics" to "true")[Prefs.HAPTICS] }
        assertThrows(ClassCastException::class.java) { FakePrefs("num_threads" to 4L)[Prefs.NUM_THREADS] }
        assertThrows(ClassCastException::class.java) { FakePrefs("button_y_portrait" to 1)[Prefs.BUTTON_Y_PORTRAIT] }
        assertThrows(ClassCastException::class.java) { FakePrefs("cpu_cluster" to 1)[Prefs.CPU_CLUSTER] }
    }

    @Test fun `backup rules of declared and undeclared keys`() {
        assertEquals(NEVER, Prefs.backupRule("api_key"))
        assertEquals(NEVER, Prefs.backupRule("setup_done"))
        assertEquals(NEVER, Prefs.backupRule("accessibility_consent"))
        assertEquals(SAME_PHONE, Prefs.backupRule("num_threads"))
        assertEquals(SAME_PHONE, Prefs.backupRule("cpu_cluster"))
        assertEquals(BACKED_UP, Prefs.backupRule("vocabulary"))
        assertEquals(BACKED_UP, Prefs.backupRule("custom_base_url"))
        // A key of an older version, or of a newer one, is backed up.
        assertEquals(BACKED_UP, Prefs.backupRule("idle_timer_mode"))
        assertEquals(BACKED_UP, Prefs.backupRule("some_new_key"))
        for (row in goldenTable) assertEquals(row.key, row.backup, Prefs.backupRule(row.key))
    }

    // --- Literals ---

    @Test fun `the file name and the stored values`() {
        assertEquals("phonewhisper", Prefs.FILE)
        assertEquals("always", Prefs.OVERLAY_ALWAYS)
        assertEquals("keyboard", Prefs.OVERLAY_KEYBOARD)
        assertEquals("voice_recognition", Prefs.MIC_VOICE_RECOGNITION)
        assertEquals("mic", Prefs.MIC_RAW)
        assertEquals("never", Prefs.CLEANUP_NEVER)
        assertEquals("always", Prefs.CLEANUP_ALWAYS)
        assertEquals("hold", Prefs.CLEANUP_HOLD)
    }

    @Test fun `choice lists`() {
        assertEquals(listOf(0, 2, 5, 10, 20, 30), Prefs.MAX_RECORDING_CHOICES)
        assertEquals(listOf(0, 2, 5, 15, 30), Prefs.IDLE_RELEASE_CHOICES)
        assertEquals(
            listOf("hold" to "Only when I hold the button", "always" to "Always", "never" to "Never"),
            Prefs.CLEANUP_CHOICES.map { (mode, name) -> mode to name.shown },
        )
    }

    @Test fun `the language list has each language once, by name, after detection`() {
        assertEquals("" to "Detect automatically", Prefs.LANGUAGES.first())
        val rest = Prefs.LANGUAGES.drop(1)
        assertEquals("Whisper's 99 and Cantonese", 100, rest.map { it.first }.distinct().size)
        assertEquals(rest.map { it.second }.distinct().sorted(), rest.map { it.second })
        val earlier = "en de fr es it nl pl pt cs sv da fi hu ro el uk ru tr ar hi zh ja ko".split(" ")
        val added = "bg hr et lv lt mt sk sl vi th id ms yue".split(" ")
        assertTrue(rest.map { it.first }.containsAll(earlier + added))
    }

    @Test fun `the recording limit is the minutes in milliseconds, at most an eighth of the heap`() {
        assertEquals(600_000L, recordingLimitMs(FakePrefs()[Prefs.MAX_RECORDING_MINUTES], 256L shl 20))
        // Off: an eighth of the heap as 16 kHz PCM16, 32,000 bytes a second.
        assertEquals(1_048_000L, recordingLimitMs(0, 256L shl 20))
        assertEquals(2_097_000L, recordingLimitMs(0, 512L shl 20))
        // A set limit past the ceiling: 30 and 20 minutes on a 256 MB heap, 10 minutes on 128 MB.
        assertEquals(1_048_000L, recordingLimitMs(30, 256L shl 20))
        assertEquals(1_048_000L, recordingLimitMs(20, 256L shl 20))
        assertEquals(524_000L, recordingLimitMs(10, 128L shl 20))
    }

    @Test fun `cloud mode caps the recording at the provider upload limit`() {
        val heap = 256L shl 20
        val openAiLimit = 25_000_000L
        assertEquals(openAiLimit, CloudProvider.OPENAI.transcriptionUploadLimitBytes)
        val openAiCap = cloudRecordingMs(openAiLimit)
        val wavAtCap = WavWriter.HEADER_SIZE + openAiCap / 1000 * Audio.SAMPLE_RATE * 2L
        assertTrue(wavAtCap + CLOUD_UPLOAD_SLACK_BYTES <= openAiLimit)
        assertEquals(openAiLimit, CloudProvider.OPENROUTER.transcriptionUploadLimitBytes)
        assertEquals(openAiLimit, CloudProvider.CUSTOM.transcriptionUploadLimitBytes)
        assertNull(CloudProvider.GEMINI.transcriptionUploadLimitBytes)
        assertNull(CloudProvider.ANTHROPIC.transcriptionUploadLimitBytes)

        // Local mode keeps the minutes and the heap ceiling.
        assertEquals(600_000L, recordingLimitMs(10, heap, useLocal = true, CloudProvider.OPENAI))
        assertEquals(1_048_000L, recordingLimitMs(20, heap, useLocal = true, CloudProvider.OPENAI))
        assertEquals(1_048_000L, recordingLimitMs(0, heap, useLocal = true, CloudProvider.OPENAI))

        // Cloud: 10 minutes still fit; 20, 30 and Off stop at the provider cap.
        assertEquals(600_000L, recordingLimitMs(10, heap, useLocal = false, CloudProvider.OPENAI))
        assertEquals(openAiCap, recordingLimitMs(20, heap, useLocal = false, CloudProvider.OPENAI))
        assertEquals(openAiCap, recordingLimitMs(30, heap, useLocal = false, CloudProvider.OPENAI))
        assertEquals(openAiCap, recordingLimitMs(0, heap, useLocal = false, CloudProvider.OPENAI))
        assertEquals(openAiCap, recordingLimitMs(20, heap, useLocal = false, CloudProvider.OPENROUTER))
        assertEquals(openAiCap, recordingLimitMs(20, heap, useLocal = false, CloudProvider.CUSTOM))
        assertEquals(openAiCap, recordingLimitMs(20, heap, useLocal = false, provider = null))

        // Gemini Files API is far above the heap, so 20 minutes still stop at the heap ceiling.
        assertEquals(1_048_000L, recordingLimitMs(20, heap, useLocal = false, CloudProvider.GEMINI))
        // A heap ceiling tighter than the provider cap still wins.
        assertEquals(524_000L, recordingLimitMs(10, 128L shl 20, useLocal = false, CloudProvider.OPENAI))
    }

    // --- Derived reads ---

    @Test fun `cleanup mode reads the old switch while no mode is stored`() {
        assertEquals("always", FakePrefs("use_post_processing" to true).cleanupMode())
        assertEquals("hold", FakePrefs("use_post_processing" to false).cleanupMode())
        assertEquals("hold", FakePrefs().cleanupMode())
        assertEquals("never", FakePrefs("cleanup_mode" to "never", "use_post_processing" to true).cleanupMode())
        assertEquals("hold", FakePrefs("cleanup_mode" to "hold", "use_post_processing" to true).cleanupMode())
    }

    @Test fun `a cleanup mode counts as chosen when stored or when the old switch is on`() {
        assertTrue(FakePrefs("cleanup_mode" to "never").cleanupModeStored())
        assertTrue(FakePrefs("use_post_processing" to true).cleanupModeStored())
        assertFalse(FakePrefs("use_post_processing" to false).cleanupModeStored())
        assertFalse(FakePrefs().cleanupModeStored())
    }

    @Test fun `an unknown cleanup mode is returned unchanged`() {
        assertEquals("sometimes", FakePrefs("cleanup_mode" to "sometimes").cleanupMode())
    }

    @Test fun `the Gemini level is trimmed and upper-cased, blank is none`() {
        assertEquals("LOW", FakePrefs("gemini_thinking_level" to " low ").geminiThinkingLevel())
        assertEquals("MEDIUM", FakePrefs("gemini_thinking_level" to "MEDIUM").geminiThinkingLevel())
        assertNull(FakePrefs("gemini_thinking_level" to "").geminiThinkingLevel())
        assertNull(FakePrefs("gemini_thinking_level" to " \t").geminiThinkingLevel())
        assertNull(FakePrefs().geminiThinkingLevel())
    }

    @Test fun `the button follows typing only for the keyboard mode`() {
        assertTrue(FakePrefs().overlayKeyboardOnly())
        assertTrue(FakePrefs("overlay_mode" to "keyboard").overlayKeyboardOnly())
        assertFalse(FakePrefs("overlay_mode" to "always").overlayKeyboardOnly())
        assertFalse(FakePrefs("overlay_mode" to "Keyboard").overlayKeyboardOnly())
    }

    @Test fun `translation languages are parsed by Translation`() {
        assertEquals(emptyList<String>(), FakePrefs().translationLanguages())
        val stored = "de, fr,,ja"
        assertEquals(Translation.parse(stored), FakePrefs("translation_languages" to stored).translationLanguages())
    }

    @Test fun `landscape falls back to portrait field by field`() {
        val onlyEdge = FakePrefs(
            "button_right_edge_portrait" to false, "button_y_portrait" to 0.3f, "button_right_edge_landscape" to true,
        )
        assertEquals(ButtonPosition(rightEdge = true, yFraction = 0.3f), onlyEdge.buttonPosition(landscape = true))
        val onlyHeight = FakePrefs("button_right_edge_portrait" to false, "button_y_landscape" to 0.9f)
        assertEquals(ButtonPosition(rightEdge = false, yFraction = 0.9f), onlyHeight.buttonPosition(landscape = true))
        // Portrait never reads landscape.
        assertEquals(ButtonPosition(true, 0.5f), FakePrefs("button_y_landscape" to 0.9f).buttonPosition(landscape = false))
    }

    @Test fun `the height is clamped on read`() {
        assertEquals(0f, FakePrefs("button_y_portrait" to -0.4f).buttonPosition(false).yFraction)
        assertEquals(1f, FakePrefs("button_y_landscape" to 3f).buttonPosition(true).yFraction)
    }

    @Test fun `putButtonPosition writes both fields of one orientation`() {
        val prefs = FakePrefs()
        prefs.edit().putButtonPosition(landscape = true, ButtonPosition(rightEdge = false, yFraction = 0.25f)).apply()
        assertEquals(mapOf("button_right_edge_landscape" to false, "button_y_landscape" to 0.25f), prefs.all)
        prefs.edit().putButtonPosition(landscape = false, ButtonPosition(rightEdge = true, yFraction = 0.6f)).apply()
        assertEquals(true, prefs.all["button_right_edge_portrait"])
        assertEquals(0.6f, prefs.all["button_y_portrait"])
        assertEquals(ButtonPosition(false, 0.25f), prefs.buttonPosition(landscape = true))
    }

    @Test fun `the cleanup note follows the mode`() {
        val hold = "Tap the button for a plain dictation; hold it to dictate with cleanup (the button turns purple)."
        val always = "Every dictation is cleaned up (the button turns purple). " +
            "To skip cleanup once, hold the button and slide to As spoken."
        val never = "Dictations are inserted as recognized, without cleanup."
        assertShown(hold, Prefs.cleanupHint("hold"))
        assertShown(always, Prefs.cleanupHint("always"))
        assertShown(never, Prefs.cleanupHint("never"))
        assertShown(hold, Prefs.cleanupHint("sometimes"))
        assertShown(hold, Prefs.cleanupHint(""))
    }

    // --- First start ---

    @Test fun `a fresh install is seeded with exactly three keys`() {
        val prefs = FakePrefs()
        prefs.seedInstallThreads(cores = 6)
        assertEquals(
            mapOf("num_threads" to 3, "install_thread_default" to true, "rename_notice_done" to true),
            prefs.all,
        )
    }

    @Test fun `the seeded thread count is half the cores, 1 to 4`() {
        fun seeded(cores: Int) = FakePrefs().apply { seedInstallThreads(cores) }.getInt("num_threads", -1)
        assertEquals(1, seeded(1))
        assertEquals(1, seeded(3))
        assertEquals(4, seeded(8))
        assertEquals(4, seeded(16))
    }

    @Test fun `an install that has prefs is not seeded`() {
        val prefs = FakePrefs(Prefs.SETUP_DONE to true)
        prefs.seedInstallThreads(cores = 6)
        assertEquals(mapOf("setup_done" to true), prefs.all)
    }

    @Test fun `a second start does not seed again`() {
        val prefs = FakePrefs()
        prefs.seedInstallThreads(cores = 6)
        prefs.seedInstallThreads(cores = 16)
        assertEquals(3, prefs.getInt("num_threads", 0))
    }

    @Test fun `seeding writes in one edit`() {
        val prefs = FakePrefs()
        val heard = mutableListOf<Int>()
        // Each listener call sees every seeded key already there: the three were written together.
        prefs.registerOnSharedPreferenceChangeListener { p, _ -> heard += p.all.size }
        prefs.seedInstallThreads(cores = 4)
        assertEquals(listOf(3, 3, 3), heard)
    }

    @Test fun `the default thread label follows how the install was seeded`() {
        assertEquals(LocalTranscriber.defaultThreadsForInstall(6), FakePrefs("install_thread_default" to true).threadChoiceDefault(6))
        assertEquals(3, FakePrefs("install_thread_default" to true).threadChoiceDefault(6))
        assertEquals(4, FakePrefs("install_thread_default" to true).threadChoiceDefault(12))
        // Installs from before 1.11: the old fallback, never above the cores.
        assertEquals(LocalTranscriber.DEFAULT_THREADS.coerceIn(1, 6), FakePrefs().threadChoiceDefault(6))
        assertEquals(LocalTranscriber.DEFAULT_THREADS.coerceIn(1, 6), FakePrefs("install_thread_default" to false).threadChoiceDefault(6))
        assertEquals(1, FakePrefs().threadChoiceDefault(1))
        val seeded = FakePrefs().apply { seedInstallThreads(cores = 6) }
        assertEquals(3, seeded.threadChoiceDefault(6))
    }
}
