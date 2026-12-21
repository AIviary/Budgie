package io.github.oorgalorg.budgie

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * Keys and defaults of the settings that the settings screens edit and the service reads, and
 * the flags the setup assistant and the update receiver keep.
 * The cloud keys (providers, models, API keys) are in [CloudProvider].
 */
object Prefs {
    const val FILE = "phonewhisper"

    /** Transcribe on the phone (true) or with a cloud provider. */
    const val USE_LOCAL = "use_local"
    /** The selected local model: its catalog `archive`, or a folder pushed with `make push-model`. */
    const val MODEL_NAME = "model_name"

    /** Your words and names, one per line: `Term = heard1, heard2`. See [Vocabulary]. */
    const val VOCABULARY = "vocabulary"

    /** Old cleanup prompt text. [CleanupPrompts.migratePrefs] reads it while no prompt is selected; it is never removed. */
    const val POST_PROCESSING_PROMPT = "post_processing_prompt"
    /** Last custom prompt from versions that stored only one custom slot. Left after migration. */
    const val CUSTOM_POST_PROCESSING_PROMPT = "custom_post_processing_prompt"
    /** JSON array of saved custom prompts: `{id, name, text}`. See [CleanupPrompts]. */
    const val CUSTOM_CLEANUP_PROMPTS = "custom_cleanup_prompts"
    /** `simple`, `dev`, or the id of a saved custom prompt. */
    const val SELECTED_CLEANUP_PROMPT = "selected_cleanup_prompt"

    /** Persistable tree URI of the folder that holds [PromptVocabularyFile.FILE_NAME]. */
    const val PROMPT_VOCAB_FOLDER_URI = "prompt_vocab_folder_uri"
    /** When true, Budgie watches that folder and replaces the lists from a new file. */
    const val PROMPT_VOCAB_FOLDER_SYNC = "prompt_vocab_folder_sync"
    /** SHA-256 of the last prompts-and-vocabulary file Budgie wrote or loaded. */
    const val PROMPT_VOCAB_FILE_SHA256 = "prompt_vocab_file_sha256"

    /** "always" or "keyboard" (only while typing in a text field; the value predates that rule). */
    const val OVERLAY_MODE = "overlay_mode"
    const val OVERLAY_ALWAYS = "always"
    const val OVERLAY_KEYBOARD = "keyboard"

    const val CANCEL_ON_SCREEN_OFF = "cancel_on_screen_off"
    const val HAPTICS = "haptics"
    const val EDGE_GLOW = "edge_glow"
    /** Keep the screen on while recording and transcribing, so it doesn't time out mid-dictation. */
    const val KEEP_SCREEN_ON = "keep_screen_on"
    const val TRIM_SILENCE = "trim_silence"
    /** High-pass filter while recording and level normalization before transcription ([Audio]). */
    const val CLEAN_AUDIO = "clean_audio"
    /** Local models transcribe each part of a dictation after a pause, while the user keeps talking. */
    const val LIVE_TRANSCRIPTION = "live_transcription"
    const val NUM_THREADS = "num_threads"
    /** Set with the first-install thread count, so Advanced can label that install's real default. */
    const val INSTALL_THREAD_DEFAULT = "install_thread_default"
    /**
     * Local transcription CPU cluster: [CpuClusters.AUTO] (the default) or a detected cluster index.
     * A cluster choice pins the model threads. Automatic leaves core choice to the phone.
     */
    const val CPU_CLUSTER = "cpu_cluster"

    /**
     * Minutes after which a recording stops and is transcribed; 0 = no limit. A forgotten recording
     * would otherwise run on, and OpenAI refuses uploads over 25 MB (about 13 minutes untrimmed).
     */
    const val MAX_RECORDING_MINUTES = "max_recording_minutes"
    val MAX_RECORDING_CHOICES = listOf(0, 2, 5, 10, 20, 30)

    /** Minutes without dictation before the local model is unloaded; 0 = never. */
    const val IDLE_RELEASE_MINUTES = "idle_release_minutes"
    val IDLE_RELEASE_CHOICES = listOf(0, 2, 5, 15, 30)

    /** Release loaded native models when the screen turns off. */
    const val RELEASE_ON_SCREEN_OFF = "release_on_screen_off"

    /** Skip model load when the service connects; load on first dictation instead. */
    const val LAZY_MODEL_LOAD = "lazy_model_load"

    /** "voice_recognition" (tuned for speech recognition) or "mic" (the raw microphone). */
    const val MIC_SOURCE = "mic_source"
    const val MIC_VOICE_RECOGNITION = "voice_recognition"
    const val MIC_RAW = "mic"

    /** ISO 639-1 code of the spoken language, or "" to let the model detect it. */
    const val LANGUAGE = "language"
    val LANGUAGES = listOf(
        "" to "Detect automatically",
        "en" to "English", "de" to "German", "fr" to "French", "es" to "Spanish", "it" to "Italian",
        "nl" to "Dutch", "pl" to "Polish", "pt" to "Portuguese", "cs" to "Czech", "sv" to "Swedish",
        "da" to "Danish", "fi" to "Finnish", "hu" to "Hungarian", "ro" to "Romanian", "el" to "Greek",
        "uk" to "Ukrainian", "ru" to "Russian", "tr" to "Turkish", "ar" to "Arabic", "hi" to "Hindi",
        "zh" to "Chinese", "ja" to "Japanese", "ko" to "Korean",
    )

    /**
     * Gemini thinking level: MINIMAL, LOW, MEDIUM or HIGH. Empty or unset uses the
     * lowest level the selected model accepts.
     */
    const val GEMINI_THINKING_LEVEL = "gemini_thinking_level"

    /** When dictations are cleaned up by a chat model: "never", "always", or "hold" (only when the button is held). */
    const val CLEANUP_MODE = "cleanup_mode"
    const val CLEANUP_NEVER = "never"
    const val CLEANUP_ALWAYS = "always"
    const val CLEANUP_HOLD = "hold"

    /** The on/off switch of older versions, read by [cleanupMode] while [CLEANUP_MODE] is unset. */
    const val USE_POST_PROCESSING = "use_post_processing"

    /** Older versions stored an on/off switch in [USE_POST_PROCESSING]: on becomes "always", off "hold". */
    fun SharedPreferences.cleanupMode(): String = getString(CLEANUP_MODE, null)
        ?: if (getBoolean(USE_POST_PROCESSING, false)) CLEANUP_ALWAYS else CLEANUP_HOLD

    /** Stored Gemini thinking level, or null to use the lowest level the model accepts. */
    fun SharedPreferences.geminiThinkingLevel(): String? =
        getString(GEMINI_THINKING_LEVEL, null)?.trim()?.takeIf { it.isNotEmpty() }?.uppercase()

    val CLEANUP_CHOICES = listOf(
        CLEANUP_HOLD to "Only when I hold the button",
        CLEANUP_ALWAYS to "Always",
        CLEANUP_NEVER to "Never",
    )

    /** Target languages offered on the arc when the button is held, comma-separated in arc order. */
    const val TRANSLATION_LANGUAGES = "translation_languages"

    /** Set once the setup assistant was finished or skipped. */
    const val SETUP_DONE = "setup_done"
    /** Set once the update that renamed the service class was handled; the notice is not posted again. */
    const val RENAME_NOTICE_DONE = "rename_notice_done"

    fun SharedPreferences.translationLanguages() = Translation.parse(getString(TRANSLATION_LANGUAGES, null))

    fun SharedPreferences.useLocal() = getBoolean(USE_LOCAL, true)
    fun SharedPreferences.modelName() = getString(MODEL_NAME, "").orEmpty()
    fun SharedPreferences.language() = getString(LANGUAGE, "").orEmpty()
    fun SharedPreferences.overlayKeyboardOnly() = getString(OVERLAY_MODE, OVERLAY_KEYBOARD) == OVERLAY_KEYBOARD
    fun SharedPreferences.cancelOnScreenOff() = getBoolean(CANCEL_ON_SCREEN_OFF, true)
    fun SharedPreferences.haptics() = getBoolean(HAPTICS, true)
    fun SharedPreferences.edgeGlow() = getBoolean(EDGE_GLOW, false)
    fun SharedPreferences.keepScreenOn() = getBoolean(KEEP_SCREEN_ON, true)

    /** Where the button sits: its screen edge and its height as a fraction of the usable screen height. */
    data class ButtonPosition(val rightEdge: Boolean, val yFraction: Float)

    /** Which edge the button sits on and how far down, each followed by `portrait` or `landscape`. */
    const val BUTTON_RIGHT_EDGE_PREFIX = "button_right_edge_"
    const val BUTTON_Y_PREFIX = "button_y_"

    private fun orientation(landscape: Boolean) = if (landscape) "landscape" else "portrait"

    /**
     * The position is kept per orientation, so turning the phone brings the button back to where
     * it was in that orientation. Until it is placed in landscape, landscape uses the portrait spot.
     */
    fun SharedPreferences.buttonPosition(landscape: Boolean): ButtonPosition {
        val o = orientation(landscape)
        val fallback = if (landscape) buttonPosition(false) else ButtonPosition(rightEdge = true, yFraction = 0.5f)
        return ButtonPosition(
            getBoolean(BUTTON_RIGHT_EDGE_PREFIX + o, fallback.rightEdge),
            getFloat(BUTTON_Y_PREFIX + o, fallback.yFraction).coerceIn(0f, 1f),
        )
    }

    fun SharedPreferences.Editor.putButtonPosition(landscape: Boolean, position: ButtonPosition): SharedPreferences.Editor {
        val o = orientation(landscape)
        return putBoolean(BUTTON_RIGHT_EDGE_PREFIX + o, position.rightEdge).putFloat(BUTTON_Y_PREFIX + o, position.yFraction)
    }
    fun SharedPreferences.trimSilence() = getBoolean(TRIM_SILENCE, true)
    fun SharedPreferences.cleanAudio() = getBoolean(CLEAN_AUDIO, true)
    fun SharedPreferences.liveTranscription() = getBoolean(LIVE_TRANSCRIPTION, true)
    fun SharedPreferences.numThreads() = getInt(NUM_THREADS, LocalTranscriber.DEFAULT_THREADS)
    fun SharedPreferences.cpuCluster() = getString(CPU_CLUSTER, CpuClusters.AUTO) ?: CpuClusters.AUTO
    fun SharedPreferences.idleReleaseMinutes() = getInt(IDLE_RELEASE_MINUTES, 5)
    fun SharedPreferences.releaseOnScreenOff() = getBoolean(RELEASE_ON_SCREEN_OFF, false)
    fun SharedPreferences.lazyModelLoad() = getBoolean(LAZY_MODEL_LOAD, true)

    /**
     * On a fresh install, store the first-install thread count. An existing install keeps
     * its stored value, or the older [LocalTranscriber.DEFAULT_THREADS] fallback. A fresh
     * install also never had the renamed service class, so the one-time [UpdateNotice] counts
     * as handled: otherwise its first update would say "tap to turn it back on".
     */
    fun SharedPreferences.seedInstallThreads(cores: Int = Runtime.getRuntime().availableProcessors()) {
        if (all.isNotEmpty()) return
        edit {
            putInt(NUM_THREADS, LocalTranscriber.defaultThreadsForInstall(cores))
            putBoolean(INSTALL_THREAD_DEFAULT, true)
            putBoolean(RENAME_NOTICE_DONE, true)
        }
    }

    /** The thread count this install treats as the default in Advanced. */
    fun SharedPreferences.threadChoiceDefault(cores: Int): Int =
        if (getBoolean(INSTALL_THREAD_DEFAULT, false)) LocalTranscriber.defaultThreadsForInstall(cores)
        else LocalTranscriber.DEFAULT_THREADS.coerceIn(1, cores)
    fun SharedPreferences.maxRecordingMinutes() = getInt(MAX_RECORDING_MINUTES, 10)
    fun SharedPreferences.micSource() = getString(MIC_SOURCE, MIC_VOICE_RECOGNITION) ?: MIC_VOICE_RECOGNITION

    fun of(ctx: Context): SharedPreferences = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
