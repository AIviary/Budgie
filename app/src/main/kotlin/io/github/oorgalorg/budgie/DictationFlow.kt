package io.github.oorgalorg.budgie

// What happens to a transcript and to a model's reply, and the message each ending shows
// (docs/specs/09-service-and-final-check.md, "After the transcript" and "Failures, endings and
// their messages"). Pure: the service applies the results.

/** Where a transcript came from. */
internal enum class TranscriptSource { RECOGNIZED, WHISPER_TRANSLATION, KEPT_TEXT }

/** What the service does next with a transcript or a reply. */
internal sealed interface TextStep {
    data class Finish(val message: UiText) : TextStep
    data class Insert(val text: String, val feedback: UiText? = null) : TextStep
    data class KeepText(val text: String, val message: UiText) : TextStep
    data class Translate(val text: String, val language: String) : TextStep
    data class CleanUp(val text: String) : TextStep
}

/** A cloud transcription's reply, read. */
internal sealed interface CloudOutcome {
    data class Transcript(val text: String?) : CloudOutcome
    data class Failed(val message: UiText) : CloudOutcome
}

/** How a recording is transcribed. */
internal enum class Route { CLOUD_AS_RECORDED, CLOUD_NORMALIZED, CLOUD_PREPARED, WHISPER_TRANSLATION, LOCAL }

/** The state an ending enters, and the message shown with it. */
internal data class Outcome(val next: Dictation, val message: UiText?, val durationMs: Long)

internal object DictationFlow {
    val RETRY_HINT: UiText = UiText(R.string.tap_to_retry_to_discard)
    const val WATCHDOG_MARGIN_MS = 15_000L

    val NO_SPEECH: UiText = UiText(R.string.no_speech_detected)
    val TRANSLATION_NEEDS_PROVIDER: UiText = UiText(R.string.translation_needs_an_ai_cleanup)
    val CLEANUP_NOT_SET_UP: UiText = UiText(R.string.ai_cleanup_is_not_set_up)

    private const val WITH_PAYLOAD_MS = 5000L
    private const val WITHOUT_PAYLOAD_MS = 4000L
    private const val KEPT_TEXT_MS = 6000L
    private const val FINISHED_MS = 2000L

    /**
     * The step for a transcript. The text is passed on as the vocabulary left it, never trimmed;
     * a picked language always translates (or keeps the text), and never inserts it untranslated.
     */
    fun afterTranscript(
        raw: String?,
        source: TranscriptSource,
        translateTo: String?,
        cleanUp: Boolean,
        aiConfigured: Boolean,
        vocabulary: Vocabulary,
    ): TextStep {
        if (raw.isNullOrBlank()) return TextStep.Finish(NO_SPEECH)
        // A translation is in another language, and a kept text was fixed before it was kept.
        val text = if (source == TranscriptSource.RECOGNIZED) vocabulary.apply(raw) else raw
        val whisperTranslated = source == TranscriptSource.WHISPER_TRANSLATION
        val language = translateTo.takeUnless { whisperTranslated }
        return when {
            language != null ->
                if (aiConfigured) TextStep.Translate(text, language) else TextStep.KeepText(text, TRANSLATION_NEEDS_PROVIDER)
            !cleanUp || whisperTranslated -> TextStep.Insert(text)
            !aiConfigured -> TextStep.Insert(text, CLEANUP_NOT_SET_UP)
            else -> TextStep.CleanUp(text)
        }
    }

    /** A failed cleanup never costs the text: [sent] goes in with the reason. */
    fun afterCleanup(sent: String, reply: PostProcessor.Result, vocabulary: Vocabulary): TextStep.Insert {
        val cleaned = reply.text
        // The model may still respell a term: the list wins. An invented term goes back; other edits stay.
        if (!cleaned.isNullOrBlank()) {
            return TextStep.Insert(vocabulary.withoutInventedTerms(sent, cleaned))
        }
        val reason = ErrorMessages.cloud(reply.error, reply.statusCode)
        return TextStep.Insert(sent, UiText(R.string.ai_cleanup_failed_raw_text, reason))
    }

    /** [TextStep.Insert] or [TextStep.KeepText]. */
    fun afterTranslation(sent: String, reply: PostProcessor.Result): TextStep {
        val translated = reply.text
        if (!translated.isNullOrBlank()) return TextStep.Insert(translated)
        return TextStep.KeepText(sent, UiText(R.string.translation_failed, ErrorMessages.cloud(reply.error, reply.statusCode)))
    }

    fun afterCloudTranscription(result: TranscriberClient.Result): CloudOutcome {
        val heard = result.text
        return when {
            !heard.isNullOrBlank() -> CloudOutcome.Transcript(heard)
            result.error == null -> CloudOutcome.Transcript(null)
            else -> CloudOutcome.Failed(ErrorMessages.cloud(result.error, result.statusCode))
        }
    }

    fun route(trim: Boolean, whisperTranslates: Boolean, useLocal: Boolean, normalize: Boolean): Route = when {
        whisperTranslates -> Route.WHISPER_TRANSLATION
        useLocal -> Route.LOCAL
        trim -> Route.CLOUD_PREPARED
        normalize -> Route.CLOUD_NORMALIZED
        else -> Route.CLOUD_AS_RECORDED
    }

    fun keptText(text: String, message: UiText): Outcome =
        Outcome(Dictation.Retry(RetryPayload.Text(text)), listOf(message, RETRY_HINT).joined("\n"), KEPT_TEXT_MS)

    fun finished(message: UiText?): Outcome = Outcome(Dictation.Idle, message, FINISHED_MS)

    /** No speech after trim, or an empty transcript: nothing to keep, so the dictation ends idle. */
    fun noSpeech(): Outcome = finished(NO_SPEECH)

    /**
     * A failure or a stop: [payload] is kept for a retry; without one (no recording, or no model
     * installed) the dictation ends.
     */
    fun stoppedWaiting(payload: RetryPayload?, message: UiText): Outcome =
        if (payload != null) Outcome(Dictation.Retry(payload), listOf(message, RETRY_HINT).joined("\n"), WITH_PAYLOAD_MS)
        else Outcome(Dictation.Idle, message, WITHOUT_PAYLOAD_MS)

    /** The watchdog is the backstop past the requests' own deadline; none without a deadline. */
    fun watchdogDelayMs(deadlineMs: Long?): Long? = deadlineMs?.let { it + WATCHDOG_MARGIN_MS }
}
