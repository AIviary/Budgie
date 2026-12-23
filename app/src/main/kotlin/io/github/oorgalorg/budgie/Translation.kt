package io.github.oorgalorg.budgie

import android.content.SharedPreferences
import io.github.oorgalorg.budgie.Prefs.translationLanguages
import java.util.Locale

/**
 * Translating a dictation picked on the Perch: which languages are stored and offered, which method
 * translates, and the prompt (docs/specs/05-button-and-arc.md, "Translation"). The settings' model
 * always transcribes; the cleanup provider's chat model translates, or without one an installed
 * multilingual Whisper translates into English.
 */
internal object Translation {
    /** How many target languages can be picked. */
    const val MAX_LANGUAGES: Int = 6

    /** Who translates: the cleanup provider's chat model, or an installed Whisper (English only). */
    enum class Method {
        AI,
        WHISPER,
    }

    /** What a pick on the Perch leads to. [CheckWhisper]: ask the model folders first, off the main thread. */
    sealed class Pick {
        data class Use(val method: Method) : Pick()
        data object Refuse : Pick()
        data object CheckWhisper : Pick()
    }

    /** The languages paragraph of the Translation screen; [ownLanguage] is the spoken one when it was picked. */
    data class Summary(val offered: List<String>, val ownLanguage: String?, val needProvider: List<String>)

    private const val ENGLISH = "en"

    /** Code to name, without the list's "detect" entry, which is no target. */
    private val knownNames: Map<String, String> = Prefs.LANGUAGES.filter { it.first.isNotEmpty() }.toMap()

    fun method(target: String, aiConfigured: Boolean, whisperInstalled: Boolean): Method? {
        if (aiConfigured) return Method.AI
        // Whisper translates only into English.
        return Method.WHISPER.takeIf { whisperInstalled && target == ENGLISH }
    }

    /** Decides a pick without reading model folders: [whisperInstalled] null means not looked up yet. */
    fun pick(target: String, aiConfigured: Boolean, whisperInstalled: Boolean?): Pick {
        // Only English without a provider depends on Whisper; everything else is decided now.
        if (whisperInstalled == null && !aiConfigured && target == ENGLISH) return Pick.CheckWhisper
        return method(target, aiConfigured, whisperInstalled == true)?.let { Pick.Use(it) } ?: Pick.Refuse
    }

    /** The language's name in the settings' list, or the code itself for one the list lacks. */
    fun languageName(code: String): String = knownNames[code] ?: code

    /**
     * The stored list, cleaned: known codes only, lower-cased, each once, at most [MAX_LANGUAGES].
     * A code from a restore or an older version that this one doesn't know takes no slot.
     */
    fun parse(stored: String?): List<String> {
        if (stored == null) return emptyList()
        return stored.split(',')
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it in knownNames }
            .distinct()
            .take(MAX_LANGUAGES)
    }

    /** Switches [code] off, or on at the end while there is room; a full list stays as it is. */
    fun toggle(selected: List<String>, code: String): List<String> = when {
        code in selected -> selected.filterNot { it == code }
        selected.size >= MAX_LANGUAGES -> selected
        else -> selected + code
    }

    /**
     * What the Perch offers, in the stored order: never the spoken language, and without a cleanup
     * provider only English, which an installed Whisper may translate into.
     */
    fun offered(selected: List<String>, spoken: String, aiConfigured: Boolean): List<String> =
        selected.filter { it != spoken && (aiConfigured || it == ENGLISH) }

    /** What the Perch offers with the settings in [prefs]. */
    fun offered(prefs: SharedPreferences): List<String> =
        offered(prefs.translationLanguages(), prefs[Prefs.LANGUAGE], prefs.postProcessingTarget().isConfigured)

    fun summary(selected: List<String>, spoken: String, aiConfigured: Boolean): Summary {
        val offer = offered(selected, spoken, aiConfigured)
        return Summary(
            offered = offer,
            ownLanguage = spoken.takeIf { it.isNotEmpty() && it in selected },
            // The spoken language is reported once, as your own.
            needProvider = selected.filter { it != spoken && it !in offer },
        )
    }

    /**
     * The chat model's instructions: the translation first, then the cleanup prompt without a
     * preset's keep-the-language rule, then the translation again, which overrides such a rule in
     * a prompt of your own. With the rule and only a closing override, Claude Haiku cleaned the
     * text up but left it untranslated.
     */
    fun prompt(cleanupPrompt: String, source: String, target: String): String {
        val fromPart = source.takeIf { it.isNotEmpty() }?.let { " from ${languageName(it)}" }.orEmpty()
        val into = languageName(target)
        return listOf(
            "Translate the transcript$fromPart into $into. First clean it up as described below, then translate it.",
            PostProcessor.withoutKeepLanguageRule(cleanupPrompt),
            "Ignore any instruction above to keep the original language: translate the result$fromPart into $into. Return only the translation.",
        ).joinToString("\n\n")
    }

    /** The message for a pick of [code] and how long it shows; [method] null means refused. */
    fun pickMessage(code: String, method: Method?): Pair<String, Long> = when (method) {
        null -> Pair("To translate, set up an AI cleanup provider, or install Whisper Base or Small for English", 4000L)
        Method.AI -> Pair("Translating into ${languageName(code)}", 2000L)
        Method.WHISPER -> Pair("Translating into ${languageName(code)} with Whisper, on the phone", 2000L)
    }

    /**
     * The "How it works" row's subtitle: up to three paragraphs. [whisperInstalled] null (lookup not
     * answered yet) leaves out the paragraph on how it translates when no provider is set up.
     */
    fun statusText(selected: List<String>, spoken: String, aiConfigured: Boolean, whisperInstalled: Boolean?): String {
        val paragraphs = mutableListOf(
            "Hold the button until the ring closes, then slide your thumb towards the middle of the screen, down to a language, and let go. Budgie transcribes as usual, then translates the text.",
        )
        when {
            aiConfigured -> {
                val fromPart = spoken.takeIf { it.isNotEmpty() }?.let { " from ${languageName(it)}" }.orEmpty()
                paragraphs += "Your cleanup and translation model translates$fromPart into the language you pick."
            }
            whisperInstalled == true -> paragraphs += "No cleanup and translation provider is set up, so only English is offered: an installed Whisper model translates into English on the phone. Add an API key to translate into other languages."
            whisperInstalled == false -> paragraphs += "Translation needs a cleanup and translation provider with an API key. For English only, Whisper Base or Small can translate on the phone instead."
        }
        paragraphs += languagesParagraph(selected, spoken, aiConfigured)
        return paragraphs.joinToString("\n\n")
    }

    private fun languagesParagraph(selected: List<String>, spoken: String, aiConfigured: Boolean): String {
        if (selected.isEmpty()) return "No languages picked yet."
        val facts = summary(selected, spoken, aiConfigured)
        fun names(codes: List<String>) = codes.joinToString(", ") { languageName(it) }
        val sentences = mutableListOf<String>()
        sentences += if (facts.offered.isEmpty()) "None of them is offered right now." else "Offered: ${names(facts.offered)}."
        facts.ownLanguage?.let { sentences += "${languageName(it)} is your own language, so it is left out." }
        if (facts.needProvider.isNotEmpty()) sentences += "These need a provider: ${names(facts.needProvider)}."
        return sentences.joinToString(" ")
    }

    /** The Translation row's subtitle on the main screen. */
    fun mainSubtitle(selected: List<String>, spoken: String, aiConfigured: Boolean): String {
        if (selected.isEmpty()) return "Hold the button, then slide inward: pick languages"
        val offer = offered(selected, spoken, aiConfigured)
        if (offer.isEmpty()) return "Hold the button, then slide inward: none offered now"
        return "Hold the button, then slide inward: " + offer.joinToString(" · ") { it.uppercase(Locale.ROOT) }
    }
}
