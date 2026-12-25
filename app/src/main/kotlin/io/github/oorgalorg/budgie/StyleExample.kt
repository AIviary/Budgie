package io.github.oorgalorg.budgie

/**
 * What a style makes of one dictation, for the style editor: written here, not by a model, so it is
 * instant and needs no key. Every setting changes something in it.
 */
internal object StyleExample {
    /** Technical terms get words of their own, which nobody else has to wonder about. */
    fun said(settings: CleanupSettings): String =
        "um can you can you send me the report by tuesday i mean wednesday " +
            "for the meeting me and him need chairs tables and a projector " +
            (if (settings.technical) "the list is in notes dot t x t " else "") + "thanks comma sam"

    fun result(settings: CleanupSettings): String = with(settings) {
        // As in the prompt: rewritten sentences are always punctuated.
        val asSpoken = !punctuation && wording == Wording.KEEP
        fun written(text: String) = if (asSpoken) text.lowercase().replace(Regex("[,.:]"), "") else text

        val (start, rest) = when (wording) {
            Wording.KEEP, Wording.POLISH -> "can you" to "send me the report by"
            Wording.REWRITE -> "could you" to "please send me the report by"
            Wording.SHORTEN -> "can you" to "send the report by"
            Wording.MINIMAL -> "the report" to "by"
        }
        val day = if (keepCorrections) "Wednesday" else "Tuesday, I mean Wednesday"
        val question = listOfNotNull("um".takeIf { !removeFillers }, start.takeIf { !dropRestarts }, "$start $rest $day")
            .joinToString(", ").replaceFirstChar(Char::uppercase)
        val need = when (wording) {
            Wording.KEEP -> "For the meeting, me and him need"
            Wording.POLISH -> "For the meeting, he and I need"
            Wording.REWRITE -> "For the meeting, the two of us will need"
            Wording.SHORTEN -> "For the meeting, we need"
            Wording.MINIMAL -> "Need"
        }
        listOfNotNull(
            written(question) + if (questionMarks) "?" else written("."),
            if (formatLists) "\n" + written("$need:\n- Chairs\n- Tables\n- A projector") + "\n"
            else written("$need chairs, tables and a projector."),
            if (technical) written("The list is in ") + "notes.txt" + written(".") else null,
            if (spokenPunctuation) written("Thanks") + ", " + written("Sam.") else written("Thanks comma Sam."),
        ).joinToString(" ").replace(" \n", "\n").replace("\n ", "\n")
    }
}
