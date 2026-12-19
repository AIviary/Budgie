package com.evilknivel.phonewhisper


/**
 * Translating a dictation into another language. The transcription always uses the model from
 * the settings; the chat model of the cleanup provider then translates. Only when no cleanup
 * provider is set up does an installed multilingual Whisper model translate into English, the
 * one target Whisper supports, for that dictation alone.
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

    /** The cleanup prompt with a final instruction to translate, which overrides its keep-the-language rule. */
    fun prompt(cleanupPrompt: String, source: String, target: String): String {
        val from = if (source.isEmpty()) "" else " from ${languageName(source)}"
        return "$cleanupPrompt\n\nIgnore any instruction above to keep the original language: translate the " +
            "result$from into ${languageName(target)}. Return only the translation."
    }

    /** Selected languages are stored comma-separated, in the order they were picked. */
    fun parse(stored: String?): List<String> =
        stored.orEmpty().split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    fun toggle(selected: List<String>, code: String): List<String> =
        if (code in selected) selected - code
        else if (selected.size >= MAX_LANGUAGES) selected
        else selected + code
}
