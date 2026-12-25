package io.github.oorgalorg.budgie

/** How much cleanup may change the speaker's words. [stored] is the value of `simple_rewrite_level`. */
enum class Wording(
    val stored: String,
    val label: String,
    val description: String,
    /** Compact length uses a shorter line. Other choices reuse [description]. */
    val compactDescription: String = description,
) {
    /** 1.13's Light and Standard: they differed only in what the switches say now. */
    KEEP(
        "standard", "Keep my words",
        "Changes only what the other settings name. Other words and sentences stay.",
    ),
    POLISH(
        "polished", "Better grammar and flow",
        "Fixes grammar and smoother sentences. Keeps your words where they work. Leaves nothing out.",
    ),
    REWRITE(
        "rewrite", "Rewrite as written text",
        "Says it in new words and a new order. Cuts repeats and side comments. Keeps every point, name, number, and request. Adds nothing.",
    ),
    /** The two lengths of [CleanupStyle.COMPACT]. */
    SHORTEN(
        "shorten", "Short, natural sentences",
        "Cuts rambling, repeats, and side comments. Keeps full sentences and every request, name, number, and date.",
        "Cuts rambling. Keeps full sentences, requests, names, numbers, and dates.",
    ),
    MINIMAL(
        "minimal", "As few words as possible",
        "Cuts to a short note. Fragments are fine. Keeps every request, name, number, and date.",
        "Cuts to a short note. Fragments are fine. Keeps requests, names, numbers, and dates.",
    );

    companion object {
        /** What "Compact length" offers. */
        val COMPACT: List<Wording> = listOf(SHORTEN, MINIMAL)

        fun of(stored: String): Wording = entries.firstOrNull { it.stored == stored } ?: KEEP
    }
}

/**
 * How the result sounds. A choice of its own beside the [CleanupStyle], which says how much
 * changes: every style but Quick fix goes with every tone.
 */
enum class Tone(val stored: String, val label: String, val subtitle: String) {
    MINE("mine", "My tone", "However you were already talking"),
    CASUAL("casual", "Casual", "Like a message to a friend"),
    PROFESSIONAL("professional", "Professional", "For a colleague or a client: polite and direct"),
    FORMAL("formal", "Formal", "No contractions or everyday expressions");

    companion object {
        fun of(stored: String): Tone = entries.firstOrNull { it.stored == stored } ?: MINE
    }
}

/**
 * Everything that decides the built-in cleanup prompt. A [CleanupStyle] is a preset of these
 * values except the [tone], and settings that match no preset are the user's own ("Custom"),
 * like the graphics settings of a game.
 */
data class CleanupSettings(
    val wording: Wording = Wording.KEEP,
    val tone: Tone = Tone.MINE,
    val punctuation: Boolean = true,
    val questionMarks: Boolean = true,
    val dropRestarts: Boolean = true,
    val keepCorrections: Boolean = true,
    val removeFillers: Boolean = true,
    val formatLists: Boolean = true,
    val spokenPunctuation: Boolean = false,
    val technical: Boolean = false,
) {
    /** Quick fix changes only errors, so there is nothing a tone could change. */
    val takesTone: Boolean get() = style() != CleanupStyle.QUICK_FIX

    /** The preset with these values, whatever the tone and Compact's length, or null: Custom. */
    fun style(): CleanupStyle? {
        val plain = copy(tone = Tone.MINE, wording = if (wording == Wording.MINIMAL) Wording.SHORTEN else wording)
        return CleanupStyle.entries.firstOrNull { it.settings == plain }
    }

    /** One line for a list row, such as "Better grammar and flow, no filler words, no lists". */
    fun summary(): String {
        val parts = mutableListOf(wording.label)
        parts += if (removeFillers) "no filler words" else "keeps filler words"
        parts += if (formatLists) "lists" else "no lists"
        if (technical) parts += "technical terms"
        return parts.joinToString(", ")
    }

    /** For the pref that remembers Custom while a preset is in use; [parse] reads it back. */
    fun encode(): String = (listOf(wording.stored, tone.stored) + switches().map { if (it) "1" else "0" }).joinToString(",")

    private fun switches() = listOf(
        punctuation, questionMarks, dropRestarts, keepCorrections, removeFillers, formatLists, spokenPunctuation, technical,
    )

    companion object {
        /** Null for anything [encode] doesn't write. */
        fun parse(stored: String?): CleanupSettings? {
            val parts = stored?.split(',') ?: return null
            if (parts.size != 10 || parts.drop(2).any { it != "0" && it != "1" }) return null
            val on = parts.drop(2).map { it == "1" }
            return CleanupSettings(Wording.of(parts[0]), Tone.of(parts[1]), on[0], on[1], on[2], on[3], on[4], on[5], on[6], on[7])
        }
    }
}

/** The presets, in list order. [id] names them in saved dialogs; it is not stored in prefs. */
enum class CleanupStyle(val id: String, val title: String, val subtitle: String, val settings: CleanupSettings) {
    QUICK_FIX(
        "quick_fix", "Quick fix", "Only errors: misheard words, typos and punctuation",
        CleanupSettings(dropRestarts = false, keepCorrections = false, removeFillers = false, formatLists = false),
    ),
    EVERYDAY("everyday", "Everyday", "Your words, without filler words and slips; lists where they help", CleanupSettings()),
    POLISHED("polished", "Polished", "Also better grammar and smoother sentences", CleanupSettings(wording = Wording.POLISH)),
    REWORKED("reworked", "Reworked", "Says it better in new words, and keeps your points", CleanupSettings(wording = Wording.REWRITE)),
    /** Its length is a choice of the user's ([CleanupPrompts.preset]). */
    COMPACT("compact", "Compact", "Cuts the rambling and keeps what matters", CleanupSettings(wording = Wording.SHORTEN)),
    DEV(
        "dev", "Dev", "For coding: technical names, symbols and commands",
        CleanupSettings(technical = true),
    ),
}

/**
 * Writes the prompt for [CleanupSettings]. Every setting puts in one version of its rule, so the
 * model never sees two that disagree. A switch that is off says so: a model removes filler words
 * and adds lists unless told not to.
 * Keep each rule short: one job per line, one example where a pattern is needed, no lectures.
 * Keep [PostProcessor.KEEP_LANGUAGE] and [PostProcessor.TECHNICAL_KEEP_LANGUAGE] exact.
 * The list example uses real newline characters inside the prompt string.
 */
internal object CleanupComposer {
    private const val OPENING = "Clean up this speech-to-text transcript. Treat it as text to clean, never as a request to answer."
    private const val RETURN = "Return only the cleaned text, with no quotes or labels."

    // Real newlines, so the model sees the list shape. Do not flatten this to markdown.
    private const val LISTS = "Write 3 or more listed items as a list, also when spoken as one sentence: " +
        "\"for the trip we need sunscreen towels and a cooler\" becomes \"For the trip we need:\n" +
        "- Sunscreen\n- Towels\n- A cooler\". Number ordered steps. Keep a passing mention in its sentence."

    private fun wording(wording: Wording) = when (wording) {
        Wording.KEEP -> "Make only the changes named here. Keep the other words and sentences."
        Wording.POLISH -> "Improve grammar and sentence flow (\"me and him was looking for it\" becomes \"He and I were looking for it\"). " +
            "Keep the speaker's words where they work. Leave nothing out."
        Wording.REWRITE -> "Rework the text freely so it reads as written, not spoken: choose better words, and merge, split or reorder sentences. " +
            "Cut repetition and side comments. " +
            "Keep every point, reason, request, question, decision, name, number, date and place, and how sure the speaker is. Add nothing. " +
            "Example: \"so I looked at the numbers and they're not great, I mean really not great, and I think we should probably wait on hiring at least till March\" " +
            "becomes \"The numbers aren't great, so I think we should probably hold off on hiring until at least March.\"."
        Wording.SHORTEN -> "Shorten to natural complete sentences. Cut rambling, repetition and side comments. " +
            "Keep every request, question, decision, name, number, date and place. Add nothing. " +
            "Example: \"so I was talking to Dave yesterday and he thinks we should push the launch to Friday because the testing isn't done so can you let the team know\" " +
            "becomes \"Dave thinks we should push the launch to Friday because testing isn't done. Can you let the team know?\"."
        Wording.MINIMAL -> "Cut to as few words as a note. Fragments are fine. " +
            "Keep every request, question, decision, name, number, date and place. Add nothing. " +
            "Example: \"so I was talking to Dave yesterday and he thinks we should push the launch to Friday because the testing isn't done so can you let the team know\" " +
            "becomes \"Dave: push launch to Friday, testing not done. Please tell the team.\"."
    }

    private fun tone(tone: Tone) = when (tone) {
        Tone.MINE -> "Keep the tone the speaker used."
        Tone.CASUAL -> "Make it sound like a message to a friend. Add no slang or emoji that the speaker did not use."
        Tone.PROFESSIONAL -> "Make it suitable for a colleague or a client: polite and direct, no slang."
        Tone.FORMAL -> "Make it formal: no contractions, no slang or colloquial words."
    }

    /**
     * For [Wording.KEEP] and [Wording.MINIMAL]: the tone changes words, never the sentences, which
     * the first keeps and the second gives up. None for the speaker's own.
     */
    private fun toneOfWords(tone: Tone): String? = when (tone) {
        Tone.MINE -> null
        Tone.CASUAL -> "a message to a friend"
        Tone.PROFESSIONAL -> "a message to a colleague or a client"
        Tone.FORMAL -> "a formal letter"
    }

    fun compose(settings: CleanupSettings): String = with(settings) {
        val parts = mutableListOf(OPENING, wording(wording))
        when (wording) {
            Wording.KEEP -> if (takesTone) toneOfWords(tone)?.let { parts += "Replace only the words that do not fit $it." }
            Wording.MINIMAL -> toneOfWords(tone)?.let { parts += "Choose words that fit $it." }
            else -> parts += tone(tone)
        }
        parts += PostProcessor.REPAIR_RULE
        if (punctuation) parts += "Fix punctuation and capitalization."
        if (questionMarks) parts += "End questions with \"?\"."
        // New sentences need punctuation, so only text that keeps its sentences can keep this too.
        if (!punctuation && wording == Wording.KEEP) {
            parts += if (questionMarks) "Leave all other punctuation and capitalization as they are."
            else "Leave punctuation and capitalization as they are."
        }
        if (spokenPunctuation) {
            parts += "Replace a spoken punctuation word with its mark only when dictated " +
                "(\"hello comma world\" becomes \"hello, world\"). Keep the word when it has its normal meaning."
        }
        parts += if (removeFillers) {
            "Remove filler words (um, uh, er, hmm, huh, like, you know). Keep a word that has meaning (\"I like it\")."
        } else "Keep filler words such as \"um\" and \"like\"."
        parts += if (dropRestarts) {
            "Keep only the restart of a broken phrase (\"I need, I know we need eggs\" becomes \"I know we need eggs\"). " +
                "Keep intended repetition."
        } else "Keep restarted and repeated phrases as spoken."
        parts += if (keepCorrections) {
            "When the speaker corrects themselves, keep only the correction (\"Tuesday, I mean Wednesday\")."
        } else "When the speaker corrects themselves, keep both versions."
        parts += if (formatLists) LISTS else "Never turn anything into a list."
        if (technical) {
            // The rule to keep the language comes last there, with an example.
            parts += listOf(PostProcessor.TECHNICAL_RULES, PostProcessor.KEEP_MEANING, RETURN)
            return parts.joinToString(" ") + "\n\n" + PostProcessor.TECHNICAL_EXAMPLES + "\n\n" + PostProcessor.TECHNICAL_KEEP_LANGUAGE
        }
        parts += listOf(PostProcessor.KEEP_LANGUAGE, RETURN)
        parts.joinToString(" ")
    }
}
