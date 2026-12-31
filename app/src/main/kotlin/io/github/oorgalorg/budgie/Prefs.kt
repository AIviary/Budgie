package io.github.oorgalorg.budgie

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

// Every pref is declared once below: key, type, default and backup rule
// (docs/specs/06-settings-and-prefs.md, D1). Installs and backups store these keys and types, so
// PrefsTest pins each of them; a changed type would crash an existing install.

/** What a backup does with a pref. */
enum class BackupRule { BACKED_UP, NEVER, SAME_PHONE }

/** The SharedPreferences getter a pref is read with. */
enum class PrefType { BOOLEAN, INT, FLOAT, STRING }

/** One stored setting: its key, type, default and backup rule, declared once. */
sealed class Pref<T>(val key: String, val backup: BackupRule, val type: PrefType) {
    abstract val default: T
    abstract fun read(prefs: SharedPreferences): T
    abstract fun write(editor: SharedPreferences.Editor, value: T)
}

class BooleanPref(
    key: String,
    override val default: Boolean,
    backup: BackupRule = BackupRule.BACKED_UP,
) : Pref<Boolean>(key, backup, PrefType.BOOLEAN) {
    override fun read(prefs: SharedPreferences): Boolean = prefs.getBoolean(key, default)
    override fun write(editor: SharedPreferences.Editor, value: Boolean) {
        editor.putBoolean(key, value)
    }
}

/** [defaultOf] runs at each read, so a computed default (the thread count) is never cached. */
class IntPref(
    key: String,
    backup: BackupRule = BackupRule.BACKED_UP,
    private val defaultOf: () -> Int,
) : Pref<Int>(key, backup, PrefType.INT) {
    constructor(key: String, fixed: Int, backup: BackupRule = BackupRule.BACKED_UP) : this(key, backup, { fixed })

    override val default: Int get() = defaultOf()
    // One getter call, not contains-then-get: a key removed in between would read as 0 (no
    // recording limit, never free the model). The default is cheap to compute.
    override fun read(prefs: SharedPreferences): Int = prefs.getInt(key, defaultOf())
    override fun write(editor: SharedPreferences.Editor, value: Int) {
        editor.putInt(key, value)
    }
}

class FloatPref(
    key: String,
    override val default: Float,
    backup: BackupRule = BackupRule.BACKED_UP,
) : Pref<Float>(key, backup, PrefType.FLOAT) {
    override fun read(prefs: SharedPreferences): Float = prefs.getFloat(key, default)
    override fun write(editor: SharedPreferences.Editor, value: Float) {
        editor.putFloat(key, value)
    }
}

/** A string that always has a value: absent reads as [default]. */
class StringPref(
    key: String,
    override val default: String,
    backup: BackupRule = BackupRule.BACKED_UP,
) : Pref<String>(key, backup, PrefType.STRING) {
    override fun read(prefs: SharedPreferences): String = prefs.getString(key, null) ?: default
    override fun write(editor: SharedPreferences.Editor, value: String) {
        editor.putString(key, value)
    }
}

/** A string that may be absent (null); writing null removes it. */
class OptionalStringPref(
    key: String,
    backup: BackupRule = BackupRule.BACKED_UP,
) : Pref<String?>(key, backup, PrefType.STRING) {
    override val default: String? get() = null
    override fun read(prefs: SharedPreferences): String? = prefs.getString(key, null)
    override fun write(editor: SharedPreferences.Editor, value: String?) {
        if (value == null) editor.remove(key) else editor.putString(key, value)
    }
}

/** `prefs[Prefs.HAPTICS]`: the stored value, read with the getter of the pref's type, or its default. */
operator fun <T> SharedPreferences.get(pref: Pref<T>): T = pref.read(this)

/** Writes [value] in this edit and returns the editor, so several writes go into one `apply`. */
fun <T> SharedPreferences.Editor.put(pref: Pref<T>, value: T): SharedPreferences.Editor =
    also { pref.write(it, value) }

fun SharedPreferences.Editor.remove(pref: Pref<*>): SharedPreferences.Editor = remove(pref.key)

/** Every setting the app stores, and the reads derived from them. */
object Prefs {
    /** Renaming this file would wipe every user's settings: existing installs keep theirs under it. */
    const val FILE = "phonewhisper"

    fun of(ctx: Context): SharedPreferences = ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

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
    /** The newest list that couldn't be read in full, once the key above holds the first one. */
    val CUSTOM_CLEANUP_PROMPTS_UNREADABLE_NEWEST = OptionalStringPref("custom_cleanup_prompts_unreadable_newest")
    val SELECTED_CLEANUP_PROMPT = OptionalStringPref("selected_cleanup_prompt")
    /** The picked folder of [SharedFolder], as a tree URI. Access to it belongs to this install, so it is not backed up. */
    val PROMPT_FILE_FOLDER = OptionalStringPref("prompt_vocab_folder_uri", BackupRule.NEVER)
    val PROMPT_FILE_SYNC = BooleanPref("prompt_vocab_folder_sync", default = false, BackupRule.NEVER)
    /** The lists that this phone and the folder's file last had in common ([PromptVocabularyFile.hash]). */
    val PROMPT_FILE_SYNCED_HASH = OptionalStringPref("prompt_vocab_file_sha256", BackupRule.NEVER)
    /**
     * The user's [CleanupSettings]; the keys are 1.13.1's Simple switches. Dev, which has its own
     * values, and saved prompts ignore them. Read and written only by [CleanupPrompts].
     */
    val SIMPLE_FIX_RECOGNITION = BooleanPref("simple_fix_recognition", default = true)
    val SIMPLE_QUESTION_MARKS = BooleanPref("simple_question_marks", default = true)
    val SIMPLE_DROP_RESTARTS = BooleanPref("simple_drop_restarts", default = true)
    val SIMPLE_KEEP_CORRECTIONS = BooleanPref("simple_keep_corrections", default = true)
    val SIMPLE_FORMAT_LISTS = BooleanPref("simple_format_lists", default = true)
    val SIMPLE_SPOKEN_PUNCTUATION = BooleanPref("simple_spoken_punctuation", default = false)
    val SIMPLE_REMOVE_FILLERS = BooleanPref("simple_remove_fillers", default = true)
    /** Extra cleanup instructions. Empty or absent adds nothing. */
    val CLEANUP_EXTRA_INSTRUCTIONS = OptionalStringPref("cleanup_extra_instructions")
    /** [Wording.stored]. 1.13.1's `light` reads as [Wording.KEEP]. */
    val SIMPLE_REWRITE_LEVEL = StringPref("simple_rewrite_level", default = "standard")
    /** [Tone.stored]. */
    val CLEANUP_TONE = StringPref("cleanup_tone", default = "mine")
    val CLEANUP_TECHNICAL = BooleanPref("cleanup_technical", default = false)
    /** The user's own [CleanupSettings.encode] of versions up to 2.1.1, read by [CleanupPrompts.moveCustom] and then removed. */
    val CLEANUP_CUSTOM_STYLE = OptionalStringPref("cleanup_custom_style")
    /** [Wording.stored] of the length picked for [CleanupStyle.COMPACT]. */
    val COMPACT_LENGTH = StringPref("cleanup_compact_length", default = "shorten")
    /** What becomes of a pick on the hot bar ([Remember.stored]), for each kind of pick. */
    val REMEMBER_STYLE = StringPref("hot_bar_remember_style", default = "app")
    val REMEMBER_TONE = StringPref("hot_bar_remember_tone", default = "app")
    val REMEMBER_LANGUAGE = StringPref("hot_bar_remember_language", default = "app")
    /** The picks remembered by app, as JSON ([HotBar.parse]). */
    val HOT_BAR_APPS = OptionalStringPref("hot_bar_apps")
    /** The language remembered for every app; absent leaves the text as spoken. */
    val HOT_BAR_LANGUAGE = OptionalStringPref("hot_bar_language")
    val OVERLAY_MODE = StringPref("overlay_mode", default = "keyboard")
    /** Display name of the floating button's screen; empty is the main screen ([OverlayDisplays]). */
    val BUTTON_DISPLAY = StringPref("button_display", default = "")
    /**
     * When both paths are on, keep the floating button visible while the keyboard is open.
     * Default on.
     */
    val KEEP_BUTTON_WITH_KEYBOARD = BooleanPref("keep_button_with_keyboard", default = true)
    /** Package names, one per line ([AppFilter]). */
    val APP_LIST = StringPref("app_list", default = "")
    val APP_LIST_MODE = StringPref("app_list_mode", default = "hide")
    val CANCEL_ON_SCREEN_OFF = BooleanPref("cancel_on_screen_off", default = true)
    val HAPTICS = BooleanPref("haptics", default = true)
    val EDGE_GLOW = BooleanPref("edge_glow", default = false)
    /** How deep the glow reaches while [EDGE_GLOW] is on, in dp ([OverlaySizes.GLOW_CHOICES]). */
    val EDGE_GLOW_WIDTH_DP = IntPref("edge_glow_width_dp", fixed = OverlaySizes.GLOW_DP)
    /** The button's diameter in dp ([OverlaySizes.BUTTON_CHOICES]). */
    val BUTTON_SIZE_DP = IntPref("button_size_dp", fixed = OverlaySizes.BUTTON_DP)
    val BUTTON_OUTLINE = BooleanPref("button_outline", default = false)
    /** The label beside the button also says the state ([buttonLabel]). */
    val BUTTON_STATE_WORDS = BooleanPref("button_state_words", default = false)
    /** How long a press must last to count as a hold, in ms ([OverlaySizes.HOLD_CHOICES]). */
    val HOLD_MS = IntPref("hold_ms", fixed = OverlaySizes.HOLD_MS)
    val KEEP_SCREEN_ON = BooleanPref("keep_screen_on", default = true)
    /** The button's colors as opaque ARGB; 0 (no opaque color) follows the theme or [SignalColors]. */
    val COLOR_IDLE = IntPref("button_color_idle", fixed = 0)
    val COLOR_RECORDING = IntPref("button_color_recording", fixed = 0)
    val COLOR_CLEANUP = IntPref("button_color_cleanup", fixed = 0)
    /** Percent; read through [PaintedState.opacity]. */
    val OPACITY_IDLE = IntPref("button_opacity_idle", fixed = 100)
    val OPACITY_RECORDING = IntPref("button_opacity_recording", fixed = 100)
    val OPACITY_CLEANUP = IntPref("button_opacity_cleanup", fixed = 100)
    /** The budgie moves and the hot bar unfolds; Android's own "remove animations" stops them too. */
    val ANIMATIONS = BooleanPref("budgie_animations", default = true)
    /** How far the thumb slides to move one hot-bar row, in dp ([Perch.STEP_CHOICES]). */
    val PERCH_STEP_DP = IntPref("perch_step_dp", fixed = Perch.STEP_DP.toInt())
    /** Hot-bar text and row height, in percent ([Perch.TEXT_CHOICES]). */
    val PERCH_TEXT_PERCENT = IntPref("perch_text_percent", fixed = Perch.TEXT_PERCENT)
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
    /**
     * Setup pick: `floating`, `keyboard`, or `both`. Absent reads as `floating`, so an older
     * install still needs the accessibility service. The assistant writes it on the path page.
     */
    val INPUT_PATHS = StringPref("setup_input_paths", default = InputPaths.FLOATING.stored)
    val RENAME_NOTICE_DONE = BooleanPref("rename_notice_done", default = false)
    val BUTTON_RIGHT_EDGE_PORTRAIT = BooleanPref("button_right_edge_portrait", default = true)
    /** Its default is the portrait default; [buttonPosition] falls back to the stored portrait value. */
    val BUTTON_RIGHT_EDGE_LANDSCAPE = BooleanPref("button_right_edge_landscape", default = true)
    val BUTTON_Y_PORTRAIT = FloatPref("button_y_portrait", default = 0.5f)
    /** Its default is the portrait default; [buttonPosition] falls back to the stored portrait value. */
    val BUTTON_Y_LANDSCAPE = FloatPref("button_y_landscape", default = 0.5f)
    /** Offer GitHub pre-releases on the Updates row. Off: only the latest stable release. */
    val INCLUDE_BETA_RELEASES = BooleanPref("include_beta_releases", default = false)
    /** Epoch millis of the last GitHub Releases check, as a string. Stays on this phone. */
    val UPDATE_CHECK_AT = OptionalStringPref("update_check_at", BackupRule.NEVER)
    /** Last successful GitHub Releases list, as JSON. Stays on this phone. */
    val UPDATE_CHECK_CACHE = OptionalStringPref("update_check_cache", BackupRule.NEVER)

    /** Every declaration above plus the cloud prefs of [CloudProvider] and [CloudTask]. */
    // Lazy: built on first use, when every declaration above is initialised.
    val declared: List<Pref<*>> by lazy {
        val own = listOf(
            USE_LOCAL, MODEL_NAME, LANGUAGE, VOCABULARY, POST_PROCESSING_PROMPT, CUSTOM_POST_PROCESSING_PROMPT,
            CUSTOM_CLEANUP_PROMPTS, CUSTOM_CLEANUP_PROMPTS_UNREADABLE, CUSTOM_CLEANUP_PROMPTS_UNREADABLE_NEWEST,
            SELECTED_CLEANUP_PROMPT,
            SIMPLE_FIX_RECOGNITION, SIMPLE_QUESTION_MARKS, SIMPLE_DROP_RESTARTS, SIMPLE_KEEP_CORRECTIONS,
            SIMPLE_FORMAT_LISTS, SIMPLE_SPOKEN_PUNCTUATION, SIMPLE_REMOVE_FILLERS, CLEANUP_EXTRA_INSTRUCTIONS,
            SIMPLE_REWRITE_LEVEL, CLEANUP_TONE, CLEANUP_TECHNICAL, CLEANUP_CUSTOM_STYLE,
            COMPACT_LENGTH, REMEMBER_STYLE, REMEMBER_TONE, REMEMBER_LANGUAGE, HOT_BAR_APPS, HOT_BAR_LANGUAGE,
            OVERLAY_MODE, BUTTON_DISPLAY, KEEP_BUTTON_WITH_KEYBOARD,
            PROMPT_FILE_FOLDER, PROMPT_FILE_SYNC, PROMPT_FILE_SYNCED_HASH, APP_LIST, APP_LIST_MODE,
            CANCEL_ON_SCREEN_OFF, HAPTICS, EDGE_GLOW, EDGE_GLOW_WIDTH_DP, BUTTON_SIZE_DP, BUTTON_OUTLINE,
            BUTTON_STATE_WORDS, HOLD_MS, KEEP_SCREEN_ON,
            COLOR_IDLE, COLOR_RECORDING, COLOR_CLEANUP, OPACITY_IDLE, OPACITY_RECORDING, OPACITY_CLEANUP, ANIMATIONS,
            PERCH_STEP_DP, PERCH_TEXT_PERCENT, TRIM_SILENCE, CLEAN_AUDIO, LIVE_TRANSCRIPTION,
            NUM_THREADS, INSTALL_THREAD_DEFAULT, CPU_CLUSTER, MAX_RECORDING_MINUTES, IDLE_RELEASE_MINUTES,
            RELEASE_ON_SCREEN_OFF, LAZY_MODEL_LOAD, MIC_SOURCE, GEMINI_THINKING_LEVEL, CLEANUP_MODE,
            USE_POST_PROCESSING, TRANSLATION_LANGUAGES, SETUP_DONE, ACCESSIBILITY_CONSENT, INPUT_PATHS,
            RENAME_NOTICE_DONE,
            BUTTON_RIGHT_EDGE_PORTRAIT, BUTTON_RIGHT_EDGE_LANDSCAPE, BUTTON_Y_PORTRAIT, BUTTON_Y_LANDSCAPE,
            INCLUDE_BETA_RELEASES, UPDATE_CHECK_AT, UPDATE_CHECK_CACHE,
        )
        own + cloudDeclarations()
    }

    /**
     * The cloud prefs, taken from the provider table ([CloudProvider], [CloudTask]) so a new
     * provider is covered without an edit here. Their defaults live in that table; declared here
     * they are absent until set.
     */
    private fun cloudDeclarations(): List<Pref<*>> {
        val keys = CloudProvider.entries.map { OptionalStringPref(it.keyPref, BackupRule.NEVER) }
        val choices = CloudTask.entries.flatMap { task ->
            listOf(task.providerPref) + task.providers.map { task.modelPref(it) }
        }.map { OptionalStringPref(it) }
        return keys + choices + OptionalStringPref(CUSTOM_BASE_URL_PREF)
    }

    private val byKey: Map<String, Pref<*>> by lazy { declared.associateBy { it.key } }

    /** The backup rule of [key]; an undeclared key is backed up. */
    fun backupRule(key: String): BackupRule = byKey[key]?.backup ?: BackupRule.BACKED_UP

    /**
     * False when [key] is declared with another type than [value] has, so its typed read would
     * throw on every start. An undeclared key accepts any value.
     */
    fun fitsDeclaredType(key: String, value: Any): Boolean = when (byKey[key]?.type) {
        null -> true
        PrefType.BOOLEAN -> value is Boolean
        PrefType.INT -> value is Int
        PrefType.FLOAT -> value is Float
        PrefType.STRING -> value is String
    }

    // --- Stored values and choice lists ---

    const val OVERLAY_ALWAYS: String = "always"
    const val OVERLAY_KEYBOARD: String = "keyboard"
    const val APPS_HIDE: String = "hide"
    const val APPS_SHOW_ONLY: String = "show"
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

    /**
     * Code (ISO 639-1, or 639-3 where it has none) and English name: every language a local model
     * knows. "" lets the model detect the language.
     */
    val LANGUAGES: List<Pair<String, String>> = listOf(
        Pair("", "Detect automatically"),
        Pair("af", "Afrikaans"), Pair("sq", "Albanian"), Pair("am", "Amharic"), Pair("ar", "Arabic"),
        Pair("hy", "Armenian"), Pair("as", "Assamese"), Pair("az", "Azerbaijani"), Pair("ba", "Bashkir"),
        Pair("eu", "Basque"), Pair("be", "Belarusian"), Pair("bn", "Bengali"), Pair("bs", "Bosnian"),
        Pair("br", "Breton"), Pair("bg", "Bulgarian"), Pair("my", "Burmese"), Pair("yue", "Cantonese"),
        Pair("ca", "Catalan"), Pair("zh", "Chinese"), Pair("hr", "Croatian"), Pair("cs", "Czech"),
        Pair("da", "Danish"), Pair("nl", "Dutch"), Pair("en", "English"), Pair("et", "Estonian"),
        Pair("fo", "Faroese"), Pair("fi", "Finnish"), Pair("fr", "French"), Pair("gl", "Galician"),
        Pair("ka", "Georgian"), Pair("de", "German"), Pair("el", "Greek"), Pair("gu", "Gujarati"),
        Pair("ht", "Haitian Creole"), Pair("ha", "Hausa"), Pair("haw", "Hawaiian"), Pair("he", "Hebrew"),
        Pair("hi", "Hindi"), Pair("hu", "Hungarian"), Pair("is", "Icelandic"), Pair("id", "Indonesian"),
        Pair("it", "Italian"), Pair("ja", "Japanese"), Pair("jv", "Javanese"), Pair("kn", "Kannada"),
        Pair("kk", "Kazakh"), Pair("km", "Khmer"), Pair("ko", "Korean"), Pair("lo", "Lao"),
        Pair("la", "Latin"), Pair("lv", "Latvian"), Pair("ln", "Lingala"), Pair("lt", "Lithuanian"),
        Pair("lb", "Luxembourgish"), Pair("mk", "Macedonian"), Pair("mg", "Malagasy"), Pair("ms", "Malay"),
        Pair("ml", "Malayalam"), Pair("mt", "Maltese"), Pair("mi", "Maori"), Pair("mr", "Marathi"),
        Pair("mn", "Mongolian"), Pair("ne", "Nepali"), Pair("no", "Norwegian"), Pair("nn", "Norwegian Nynorsk"),
        Pair("oc", "Occitan"), Pair("ps", "Pashto"), Pair("fa", "Persian"), Pair("pl", "Polish"),
        Pair("pt", "Portuguese"), Pair("pa", "Punjabi"), Pair("ro", "Romanian"), Pair("ru", "Russian"),
        Pair("sa", "Sanskrit"), Pair("sr", "Serbian"), Pair("sn", "Shona"), Pair("sd", "Sindhi"),
        Pair("si", "Sinhala"), Pair("sk", "Slovak"), Pair("sl", "Slovenian"), Pair("so", "Somali"),
        Pair("es", "Spanish"), Pair("su", "Sundanese"), Pair("sw", "Swahili"), Pair("sv", "Swedish"),
        Pair("tl", "Tagalog"), Pair("tg", "Tajik"), Pair("ta", "Tamil"), Pair("tt", "Tatar"),
        Pair("te", "Telugu"), Pair("th", "Thai"), Pair("bo", "Tibetan"), Pair("tr", "Turkish"),
        Pair("tk", "Turkmen"), Pair("uk", "Ukrainian"), Pair("ur", "Urdu"), Pair("uz", "Uzbek"),
        Pair("vi", "Vietnamese"), Pair("cy", "Welsh"), Pair("yi", "Yiddish"), Pair("yo", "Yoruba"),
    )

    // --- Derived reads ---

    /** Where the button sits: its screen edge, and its height as a fraction of the usable height. */
    data class ButtonPosition(
        val rightEdge: Boolean,
        val yFraction: Float,
    )

    /** The stored mode as it is; without one, the on/off switch of older versions decides. */
    fun SharedPreferences.cleanupMode(): String =
        this[CLEANUP_MODE] ?: if (this[USE_POST_PROCESSING]) CLEANUP_ALWAYS else CLEANUP_HOLD

    /** Whether a cleanup mode was ever chosen, in this version or as the on/off switch of older ones; [cleanupMode] has a default. */
    fun SharedPreferences.cleanupModeStored(): Boolean = contains(CLEANUP_MODE.key) || this[USE_POST_PROCESSING]

    /** The picked Gemini level in upper case, or null when none is stored (the model's lowest applies). */
    fun SharedPreferences.geminiThinkingLevel(): String? =
        this[GEMINI_THINKING_LEVEL]?.trim()?.takeIf { it.isNotEmpty() }?.uppercase()

    /** "Only while typing": the default, and the stored `keyboard`. Anything else shows the button always. */
    fun SharedPreferences.overlayKeyboardOnly(): Boolean = this[OVERLAY_MODE] == OVERLAY_KEYBOARD

    fun SharedPreferences.translationLanguages(): List<String> = Translation.parse(this[TRANSLATION_LANGUAGES])

    /**
     * Landscape takes each field from portrait until landscape has stored its own, so turning the
     * phone keeps the button where the user put it. The height is clamped, whatever was stored.
     */
    fun SharedPreferences.buttonPosition(landscape: Boolean): ButtonPosition {
        val portraitEdge = this[BUTTON_RIGHT_EDGE_PORTRAIT]
        val portraitHeight = this[BUTTON_Y_PORTRAIT]
        val edge = if (landscape && contains(BUTTON_RIGHT_EDGE_LANDSCAPE.key)) this[BUTTON_RIGHT_EDGE_LANDSCAPE] else portraitEdge
        val height = if (landscape && contains(BUTTON_Y_LANDSCAPE.key)) this[BUTTON_Y_LANDSCAPE] else portraitHeight
        val safeHeight = if (height.isNaN()) BUTTON_Y_PORTRAIT.default else height.coerceIn(0f, 1f)
        return ButtonPosition(rightEdge = edge, yFraction = safeHeight)
    }

    /** Stores the edge and height of one orientation; the other keeps its own (or its fallback). */
    fun SharedPreferences.Editor.putButtonPosition(landscape: Boolean, position: ButtonPosition): SharedPreferences.Editor {
        val edgePref = if (landscape) BUTTON_RIGHT_EDGE_LANDSCAPE else BUTTON_RIGHT_EDGE_PORTRAIT
        val heightPref = if (landscape) BUTTON_Y_LANDSCAPE else BUTTON_Y_PORTRAIT
        return put(edgePref, position.rightEdge).put(heightPref, position.yFraction)
    }

    /**
     * The count Battery and speed labels "(default)": what a seeded install started with (since 1.11), or
     * the older fallback, never above [cores].
     */
    fun SharedPreferences.threadChoiceDefault(cores: Int): Int =
        if (this[INSTALL_THREAD_DEFAULT]) LocalTranscriber.defaultThreadsForInstall(cores)
        else LocalTranscriber.DEFAULT_THREADS.coerceIn(1, cores.coerceAtLeast(1))

    /**
     * A fresh install (no prefs at all) starts with half the cores as threads, and is marked so it
     * never gets the notice meant for updates. One edit, so nothing sees a partial seed.
     */
    fun SharedPreferences.seedInstallThreads(cores: Int = Runtime.getRuntime().availableProcessors()) {
        if (all.isNotEmpty()) return
        edit {
            put(NUM_THREADS, LocalTranscriber.defaultThreadsForInstall(cores))
            put(INSTALL_THREAD_DEFAULT, true)
            put(RENAME_NOTICE_DONE, true)
        }
    }

    /** The sentence after "A language model fixes …" for a cleanup mode; an unknown mode reads as hold. */
    fun cleanupHint(mode: String): String = when (mode) {
        CLEANUP_ALWAYS -> "Every dictation is cleaned up (the button turns purple). " +
            "To skip cleanup once, hold the button and slide to As spoken."
        CLEANUP_NEVER -> "Dictations are inserted as recognized, without cleanup."
        else -> "Tap the button for a plain dictation; hold it to dictate with cleanup (the button turns purple)."
    }

    /**
     * First start of the process: seed a fresh install, then the upgrades, in that order. The seed
     * goes first because it recognises a fresh install by its empty prefs, and the steps after it
     * write some. Running it again changes nothing.
     */
    fun startUp(prefs: SharedPreferences, cores: Int) {
        prefs.seedInstallThreads(cores)
        upgrade(prefs)
    }

    /** Brings values stored by older versions up to date; also after a restore. Running it again changes nothing. */
    fun upgrade(prefs: SharedPreferences) {
        CleanupPrompts.migratePrefs(prefs)
        // An address saved with a user name and password keeps only the address: those were never
        // sent, and this takes them out of the prefs and the next backup too.
        migrateCustomAddress(prefs.getString(CUSTOM_BASE_URL_PREF, null))?.let { cleaned ->
            prefs.edit { putString(CUSTOM_BASE_URL_PREF, cleaned) }
        }
    }
}
