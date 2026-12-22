package io.github.oorgalorg.budgie

/**
 * Translating a dictation picked on the arc: which languages are stored and offered, which method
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

    /** What a pick on the arc leads to. [CheckWhisper]: ask the model folders first, off the main thread. */
    sealed class Pick {
        data class Use(val method: Method) : Pick()
        data object Refuse : Pick()
        data object CheckWhisper : Pick()
    }

    /** The languages paragraph of the Translation screen; [ownLanguage] is the spoken one when it was picked. */
    data class Summary(val offered: List<String>, val ownLanguage: String?, val needProvider: List<String>)

    fun method(target: String, aiConfigured: Boolean, whisperInstalled: Boolean): Method? = TODO("PR 5")

    fun pick(target: String, aiConfigured: Boolean, whisperInstalled: Boolean?): Pick = TODO("PR 5")

    fun languageName(code: String): String = TODO("PR 5")

    fun parse(stored: String?): List<String> = TODO("PR 5")

    fun toggle(selected: List<String>, code: String): List<String> = TODO("PR 5")

    fun offered(selected: List<String>, spoken: String, aiConfigured: Boolean): List<String> = TODO("PR 5")

    fun summary(selected: List<String>, spoken: String, aiConfigured: Boolean): Summary = TODO("PR 5")

    fun prompt(cleanupPrompt: String, source: String, target: String): String = TODO("PR 5")

    /** The message for a pick of [code] and how long it shows; [method] null means refused. */
    fun pickMessage(code: String, method: Method?): Pair<String, Long> = TODO("PR 5")

    /**
     * The "How it works" row's subtitle: up to three paragraphs. [whisperInstalled] null (lookup not
     * answered yet) leaves out the paragraph on how it translates when no provider is set up.
     */
    fun statusText(selected: List<String>, spoken: String, aiConfigured: Boolean, whisperInstalled: Boolean?): String =
        TODO("PR 5")

    /** The Translation row's subtitle on the main screen. */
    fun mainSubtitle(selected: List<String>, spoken: String, aiConfigured: Boolean): String = TODO("PR 5")
}
