package io.github.oorgalorg.budgie

// What happens to a transcript and to a model's reply, and the message each ending shows
// (docs/specs/09-service-and-final-check.md, "After the transcript" and "Failures, endings and
// their messages"). Pure: the service applies the results.

/** Where a transcript came from. */
internal enum class TranscriptSource { RECOGNIZED, WHISPER_TRANSLATION, KEPT_TEXT }

/** What the service does next with a transcript or a reply. */
internal sealed interface TextStep {
    data class Finish(val message: String) : TextStep
    data class Insert(val text: String, val feedback: String? = null) : TextStep
    data class KeepText(val text: String, val message: String) : TextStep
    data class Translate(val text: String, val language: String) : TextStep
    data class CleanUp(val text: String) : TextStep
}

/** A cloud transcription's reply, read. */
internal sealed interface CloudOutcome {
    data class Transcript(val text: String?) : CloudOutcome
    data class Failed(val message: String) : CloudOutcome
}

/** How a recording is transcribed. */
internal enum class Route { CLOUD_AS_RECORDED, CLOUD_NORMALIZED, CLOUD_PREPARED, WHISPER_TRANSLATION, LOCAL }

/** The state an ending enters, and the message shown with it. */
internal data class Outcome(val next: Dictation, val message: String?, val durationMs: Long)

internal object DictationFlow {
    const val RETRY_HINT = "\nTap to retry, ✕ to discard"
    const val WATCHDOG_MARGIN_MS = 15_000L

    fun afterTranscript(
        raw: String?,
        source: TranscriptSource,
        translateTo: String?,
        cleanUp: Boolean,
        aiConfigured: Boolean,
        vocabulary: Vocabulary,
    ): TextStep = TODO("PR 9")

    fun afterCleanup(sent: String, reply: PostProcessor.Result, vocabulary: Vocabulary): TextStep.Insert = TODO("PR 9")

    /** [TextStep.Insert] or [TextStep.KeepText]. */
    fun afterTranslation(sent: String, reply: PostProcessor.Result): TextStep = TODO("PR 9")

    fun afterCloudTranscription(result: TranscriberClient.Result): CloudOutcome = TODO("PR 9")

    fun route(trim: Boolean, whisperTranslates: Boolean, useLocal: Boolean, normalize: Boolean): Route = TODO("PR 9")

    fun failed(pcm: ByteArray?, message: String): Outcome = TODO("PR 9")

    fun keptText(text: String, message: String): Outcome = TODO("PR 9")

    fun finished(message: String?): Outcome = TODO("PR 9")

    fun stoppedWaiting(payload: RetryPayload?, message: String): Outcome = TODO("PR 9")

    fun watchdogDelayMs(deadlineMs: Long?): Long? = TODO("PR 9")
}
