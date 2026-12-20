package io.github.oorgalorg.budgie


/**
 * Translating a dictation into another language. The transcription always uses the model from
 * the settings; the chat model of the cleanup provider then translates. The Translation screen
 * picks that same provider and model, including Gemini. Only when no cleanup provider is set up
 * does an installed multilingual Whisper model translate into English, the one target Whisper
 * supports, for that dictation alone.
 */
object Translation {
    /** How many languages fit on the arc under the thumb. */
    const val MAX_LANGUAGES = 6

    enum class Method { AI, WHISPER }

    fun method(target: String, aiConfigured: Boolean, whisperInstalled: Boolean): Method? = when {
        aiConfigured -> Method.AI
        target == "en" && whisperInstalled -> Method.WHISPER
        else -> null
    }

    fun languageName(code: String): String = Prefs.LANGUAGES.firstOrNull { it.first == code }?.second ?: code

    /** The selected targets in arc order, without the language you speak. */
    fun arcLanguages(selected: List<String>, spoken: String): List<String> = selected.filter { it != spoken }

    /**
     * The cleanup prompt as a translation prompt. It opens with the translation and leaves out a
     * preset's rule to keep the language: with that rule and only an override at the end, Claude
     * Haiku (low effort, no thinking) returned the text cleaned up but untranslated. A
     * prompt of your own may have such a rule too, so the final instruction still overrides it.
     */
    fun prompt(cleanupPrompt: String, source: String, target: String): String {
        val from = if (source.isEmpty()) "" else " from ${languageName(source)}"
        val name = languageName(target)
        return "Translate the transcript$from into $name. First clean it up as described below, then " +
            "translate it.\n\n${PostProcessor.withoutKeepLanguageRule(cleanupPrompt)}\n\n" +
            "Ignore any instruction above to keep the original language: translate the result$from into $name. " +
            "Return only the translation."
    }

    /**
     * Selected languages are stored comma-separated, in the order they were picked. At most
     * [MAX_LANGUAGES], as [toggle] allows: a longer stored list would not fit on the arc.
     */
    fun parse(stored: String?): List<String> =
        stored.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(MAX_LANGUAGES)

    fun toggle(selected: List<String>, code: String): List<String> =
        if (code in selected) selected - code
        else if (selected.size >= MAX_LANGUAGES) selected
        else selected + code
}
