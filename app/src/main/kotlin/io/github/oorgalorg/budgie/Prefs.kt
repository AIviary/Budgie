package io.github.oorgalorg.budgie

import android.content.Context
import android.content.SharedPreferences

// PR 6 (tests prep): the declarations and value lists below are data, written in the shape of
// docs/specs/06-settings-and-prefs.md (D1) and pinned by PrefsTest's golden table. Every body
// that is `TODO("PR 6")` is the implementer's.

/** What a backup does with a pref. */
enum class BackupRule { BACKED_UP, NEVER, SAME_PHONE }

/** The SharedPreferences getter a pref is read with. */
enum class PrefType { BOOLEAN, INT, FLOAT, STRING }

/** One stored setting: its key, type, default and backup rule, declared once. */
sealed class Pref<T>(val key: String, val backup: BackupRule) {
    abstract val default: T
    abstract val type: PrefType
    abstract fun read(prefs: SharedPreferences): T
    abstract fun write(editor: SharedPreferences.Editor, value: T)
}

class BooleanPref(
    key: String,
    override val default: Boolean,
    backup: BackupRule = BackupRule.BACKED_UP,
) : Pref<Boolean>(key, backup) {
    override val type: PrefType get() = PrefType.BOOLEAN
    override fun read(prefs: SharedPreferences): Boolean = TODO("PR 6")
    override fun write(editor: SharedPreferences.Editor, value: Boolean): Unit = TODO("PR 6")
}

/** [defaultOf] runs at each read, so a computed default (the thread count) is never cached. */
class IntPref(
    key: String,
    backup: BackupRule = BackupRule.BACKED_UP,
    private val defaultOf: () -> Int,
) : Pref<Int>(key, backup) {
    constructor(key: String, fixed: Int, backup: BackupRule = BackupRule.BACKED_UP) : this(key, backup, { fixed })

    override val default: Int get() = defaultOf()
    override val type: PrefType get() = PrefType.INT
    override fun read(prefs: SharedPreferences): Int = TODO("PR 6")
    override fun write(editor: SharedPreferences.Editor, value: Int): Unit = TODO("PR 6")
}

class FloatPref(
    key: String,
    override val default: Float,
    backup: BackupRule = BackupRule.BACKED_UP,
) : Pref<Float>(key, backup) {
    override val type: PrefType get() = PrefType.FLOAT
    override fun read(prefs: SharedPreferences): Float = TODO("PR 6")
    override fun write(editor: SharedPreferences.Editor, value: Float): Unit = TODO("PR 6")
}

/** A string that always has a value: absent reads as [default]. */
class StringPref(
    key: String,
    override val default: String,
    backup: BackupRule = BackupRule.BACKED_UP,
) : Pref<String>(key, backup) {
    override val type: PrefType get() = PrefType.STRING
    override fun read(prefs: SharedPreferences): String = TODO("PR 6")
    override fun write(editor: SharedPreferences.Editor, value: String): Unit = TODO("PR 6")
}

/** A string that may be absent (null); writing null removes it. */
class OptionalStringPref(
    key: String,
    backup: BackupRule = BackupRule.BACKED_UP,
) : Pref<String?>(key, backup) {
    override val default: String? get() = null
    override val type: PrefType get() = PrefType.STRING
    override fun read(prefs: SharedPreferences): String? = TODO("PR 6")
    override fun write(editor: SharedPreferences.Editor, value: String?): Unit = TODO("PR 6")
}

operator fun <T> SharedPreferences.get(pref: Pref<T>): T = TODO("PR 6")

fun <T> SharedPreferences.Editor.put(pref: Pref<T>, value: T): SharedPreferences.Editor = TODO("PR 6")

fun SharedPreferences.Editor.remove(pref: Pref<*>): SharedPreferences.Editor = TODO("PR 6")

/** Every setting the app stores, and the reads derived from them. */
object Prefs {
    /** Renaming this file would wipe every user's settings: existing installs keep theirs under it. */
    const val FILE = "phonewhisper"

    fun of(ctx: Context): SharedPreferences = TODO("PR 6")

    // --- Declarations: key, type, default, backup rule. Byte-identical to what installs stored. ---

    val USE_LOCAL = BooleanPref("use_local", default = true)
    val MODEL_NAME = StringPref("model_name", default = "")
    val LANGUAGE = StringPref("language", default = "")
    val VOCABULARY = OptionalStringPref("vocabulary")
    /** Old key: read only by [CleanupPrompts.migratePrefs], to move a stored prompt into the list. */
    val POST_PROCESSING_PROMPT = OptionalStringPref("post_processing_prompt")
    /** Old key: read only by [CleanupPrompts.migratePrefs] (the single custom slot of older versions). */
    val CUSTOM_POST_PROCESSING_PROMPT = OptionalStringPref("custom_post_processing_prompt")
    val CUSTOM_CLEANUP_PROMPTS = OptionalStringPref("custom_cleanup_prompts")
    val CUSTOM_CLEANUP_PROMPTS_UNREADABLE = OptionalStringPref("custom_cleanup_prompts_unreadable")
    val SELECTED_CLEANUP_PROMPT = OptionalStringPref("selected_cleanup_prompt")
    val OVERLAY_MODE = StringPref("overlay_mode", default = "keyboard")
    val CANCEL_ON_SCREEN_OFF = BooleanPref("cancel_on_screen_off", default = true)
    val HAPTICS = BooleanPref("haptics", default = true)
    val EDGE_GLOW = BooleanPref("edge_glow", default = false)
    val KEEP_SCREEN_ON = BooleanPref("keep_screen_on", default = true)
    val TRIM_SILENCE = BooleanPref("trim_silence", default = true)
    val CLEAN_AUDIO = BooleanPref("clean_audio", default = true)
    val LIVE_TRANSCRIPTION = BooleanPref("live_transcription", default = true)
    val NUM_THREADS = IntPref("num_threads", BackupRule.SAME_PHONE) { LocalTranscriber.DEFAULT_THREADS }
    val INSTALL_THREAD_DEFAULT = BooleanPref("install_thread_default", default = false, BackupRule.SAME_PHONE)
    val CPU_CLUSTER = StringPref("cpu_cluster", default = CpuClusters.AUTO, BackupRule.SAME_PHONE)
    val MAX_RECORDING_MINUTES = IntPref("max_recording_minutes", fixed = 10)
    val IDLE_RELEASE_MINUTES = IntPref("idle_release_minutes", fixed = 5)
    val RELEASE_ON_SCREEN_OFF = BooleanPref("release_on_screen_off", default = false)
    val LAZY_MODEL_LOAD = BooleanPref("lazy_model_load", default = true)
    val MIC_SOURCE = StringPref("mic_source", default = "voice_recognition")
    val GEMINI_THINKING_LEVEL = OptionalStringPref("gemini_thinking_level")
    val CLEANUP_MODE = OptionalStringPref("cleanup_mode")
    /** Old key: the on/off switch of older versions, read only by [cleanupMode] while [CLEANUP_MODE] is absent. */
    val USE_POST_PROCESSING = BooleanPref("use_post_processing", default = false)
    val TRANSLATION_LANGUAGES = OptionalStringPref("translation_languages")
    val SETUP_DONE = BooleanPref("setup_done", default = false, BackupRule.NEVER)
    val ACCESSIBILITY_CONSENT = BooleanPref("accessibility_consent", default = false, BackupRule.NEVER)
    val RENAME_NOTICE_DONE = BooleanPref("rename_notice_done", default = false)
    val BUTTON_RIGHT_EDGE_PORTRAIT = BooleanPref("button_right_edge_portrait", default = true)
    /** Its default is the portrait default; [buttonPosition] falls back to the stored portrait value. */
    val BUTTON_RIGHT_EDGE_LANDSCAPE = BooleanPref("button_right_edge_landscape", default = true)
    val BUTTON_Y_PORTRAIT = FloatPref("button_y_portrait", default = 0.5f)
    /** Its default is the portrait default; [buttonPosition] falls back to the stored portrait value. */
    val BUTTON_Y_LANDSCAPE = FloatPref("button_y_landscape", default = 0.5f)

    /** Every declaration above plus the cloud prefs of [CloudProvider] and [CloudTask]. */
    val declared: List<Pref<*>> get() = TODO("PR 6")

    /** The backup rule of [key]; an undeclared key is backed up. */
    fun backupRule(key: String): BackupRule = TODO("PR 6")

    // --- Stored values and choice lists ---

    const val OVERLAY_ALWAYS: String = "always"
    const val OVERLAY_KEYBOARD: String = "keyboard"
    const val MIC_VOICE_RECOGNITION: String = "voice_recognition"
    const val MIC_RAW: String = "mic"
    const val CLEANUP_NEVER: String = "never"
    const val CLEANUP_ALWAYS: String = "always"
    const val CLEANUP_HOLD: String = "hold"

    val MAX_RECORDING_CHOICES: List<Int> = listOf(0, 2, 5, 10, 20, 30)
    val IDLE_RELEASE_CHOICES: List<Int> = listOf(0, 2, 5, 15, 30)

    val CLEANUP_CHOICES: List<Pair<String, String>> = listOf(
        Pair(CLEANUP_HOLD, "Only when I hold the button"),
        Pair(CLEANUP_ALWAYS, "Always"),
        Pair(CLEANUP_NEVER, "Never"),
    )

    /** ISO 639-1 code and name; "" lets the model detect the language. */
    val LANGUAGES: List<Pair<String, String>> = listOf(
        Pair("", "Detect automatically"),
        Pair("en", "English"), Pair("de", "German"), Pair("fr", "French"),
        Pair("es", "Spanish"), Pair("it", "Italian"), Pair("nl", "Dutch"),
        Pair("pl", "Polish"), Pair("pt", "Portuguese"), Pair("cs", "Czech"),
        Pair("sv", "Swedish"), Pair("da", "Danish"), Pair("fi", "Finnish"),
        Pair("hu", "Hungarian"), Pair("ro", "Romanian"), Pair("el", "Greek"),
        Pair("uk", "Ukrainian"), Pair("ru", "Russian"), Pair("tr", "Turkish"),
        Pair("ar", "Arabic"), Pair("hi", "Hindi"), Pair("zh", "Chinese"),
        Pair("ja", "Japanese"), Pair("ko", "Korean"),
    )

    // --- Derived reads ---

    /** Where the button sits: its screen edge, and its height as a fraction of the usable height. */
    data class ButtonPosition(
        val rightEdge: Boolean,
        val yFraction: Float,
    )

    fun SharedPreferences.cleanupMode(): String = TODO("PR 6")
    fun SharedPreferences.geminiThinkingLevel(): String? = TODO("PR 6")
    fun SharedPreferences.overlayKeyboardOnly(): Boolean = TODO("PR 6")
    fun SharedPreferences.translationLanguages(): List<String> = TODO("PR 6")
    fun SharedPreferences.buttonPosition(landscape: Boolean): ButtonPosition = TODO("PR 6")
    fun SharedPreferences.Editor.putButtonPosition(landscape: Boolean, position: ButtonPosition): SharedPreferences.Editor =
        TODO("PR 6")
    fun SharedPreferences.threadChoiceDefault(cores: Int): Int = TODO("PR 6")
    fun SharedPreferences.seedInstallThreads(cores: Int = Runtime.getRuntime().availableProcessors()): Unit =
        TODO("PR 6")

    /** The sentence after "A language model fixes …" for a cleanup mode. */
    fun cleanupHint(mode: String): String = TODO("PR 6")

    /** First start of the process: seed a fresh install, then the upgrades, in that order. */
    fun startUp(prefs: SharedPreferences, cores: Int): Unit = TODO("PR 6")

    // --- (tests prep) Old plain accessors, kept only so the callers outside PR 6's files compile.
    // D1 removes them: each caller reads `prefs[Prefs.X]` instead. ---

    fun SharedPreferences.useLocal(): Boolean = TODO("PR 6")
    fun SharedPreferences.modelName(): String = TODO("PR 6")
    fun SharedPreferences.language(): String = TODO("PR 6")
    fun SharedPreferences.cancelOnScreenOff(): Boolean = TODO("PR 6")
    fun SharedPreferences.haptics(): Boolean = TODO("PR 6")
    fun SharedPreferences.edgeGlow(): Boolean = TODO("PR 6")
    fun SharedPreferences.keepScreenOn(): Boolean = TODO("PR 6")
    fun SharedPreferences.trimSilence(): Boolean = TODO("PR 6")
    fun SharedPreferences.cleanAudio(): Boolean = TODO("PR 6")
    fun SharedPreferences.liveTranscription(): Boolean = TODO("PR 6")
    fun SharedPreferences.numThreads(): Int = TODO("PR 6")
    fun SharedPreferences.cpuCluster(): String = TODO("PR 6")
    fun SharedPreferences.idleReleaseMinutes(): Int = TODO("PR 6")
    fun SharedPreferences.releaseOnScreenOff(): Boolean = TODO("PR 6")
    fun SharedPreferences.lazyModelLoad(): Boolean = TODO("PR 6")
    fun SharedPreferences.maxRecordingMinutes(): Int = TODO("PR 6")
    fun SharedPreferences.micSource(): String = TODO("PR 6")
}
