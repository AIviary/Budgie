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
    fun pickMessage(code: String, method: Method?): Pair<UiText, Long> = when (method) {
        null -> Pair(UiText(R.string.to_translate_set_up_an), 4000L)
        Method.AI -> Pair(UiText(R.string.translating_into, UiText.Language(code)), 2000L)
        Method.WHISPER -> Pair(UiText(R.string.translating_into_with_whisper_on, UiText.Language(code)), 2000L)
    }

    /**
     * The "How it works" row's subtitle: up to three paragraphs. [whisperInstalled] null (lookup not
     * answered yet) leaves out the paragraph on how it translates when no provider is set up.
     */
    fun statusText(selected: List<String>, spoken: String, aiConfigured: Boolean, whisperInstalled: Boolean?): UiText {
        val paragraphs = mutableListOf<UiText>(
            UiText(R.string.hold_the_button_until_the),
        )
        when {
            aiConfigured -> paragraphs +=
                if (spoken.isEmpty()) UiText(R.string.your_cleanup_and_translation_model)
                else UiText(R.string.your_cleanup_and_translation_model_translates, UiText.Language(spoken))
            whisperInstalled == true -> paragraphs += UiText(R.string.no_cleanup_and_translation_provider)
            whisperInstalled == false -> paragraphs += UiText(R.string.translation_needs_a_cleanup_and)
        }
        paragraphs += languagesParagraph(selected, spoken, aiConfigured)
        return paragraphs.joined("\n\n")
    }

    private fun languagesParagraph(selected: List<String>, spoken: String, aiConfigured: Boolean): UiText {
        if (selected.isEmpty()) return UiText(R.string.no_languages_picked_yet)
        val facts = summary(selected, spoken, aiConfigured)
        fun names(codes: List<String>) = codes.map(UiText::Language).joined(", ")
        val sentences = mutableListOf<UiText>()
        sentences += if (facts.offered.isEmpty()) UiText(R.string.none_of_them_is_offered) else UiText(R.string.offered, names(facts.offered))
        facts.ownLanguage?.let { sentences += UiText(R.string.is_your_own_language_so, UiText.Language(it)) }
        if (facts.needProvider.isNotEmpty()) sentences += UiText(R.string.these_need_a_provider, names(facts.needProvider))
        return sentences.joined(" ")
    }

    /** The Translation row's subtitle on the main screen. */
    fun mainSubtitle(selected: List<String>, spoken: String, aiConfigured: Boolean): UiText {
        if (selected.isEmpty()) return UiText(R.string.hold_the_button_then_slide)
        val offer = offered(selected, spoken, aiConfigured)
        if (offer.isEmpty()) return UiText(R.string.hold_the_button_then_slide_inward)
        return UiText(R.string.hold_the_button_then_slide_inward_offered, offer.joinToString(" · ") { it.uppercase(Locale.ROOT) })
    }
}
