package io.github.oorgalorg.budgie

import io.github.oorgalorg.budgie.TranscriptSource.KEPT_TEXT
import io.github.oorgalorg.budgie.TranscriptSource.RECOGNIZED
import io.github.oorgalorg.budgie.TranscriptSource.WHISPER_TRANSLATION
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

// docs/specs/09-service-and-final-check.md, "Transcribing", "After the transcript" and
// "Failures, endings and their messages".
class DictationFlowTest {
    private val vocabulary = Vocabulary.parse("Claude Code = cloud code\nClaude = cloud")

    private fun step(
        raw: String?,
        source: TranscriptSource = RECOGNIZED,
        translateTo: String? = null,
        cleanUp: Boolean = false,
        aiConfigured: Boolean = false,
    ) = DictationFlow.afterTranscript(raw, source, translateTo, cleanUp, aiConfigured, vocabulary)

    // --- afterTranscript ---

    @Test fun `nothing recognized finishes with no speech`() {
        for (raw in listOf(null, "", "  ", "\n\t")) {
            for (source in TranscriptSource.entries) {
                assertShown("'$raw' from $source", TextStep.Finish(ui("No speech detected")),
                    step(raw, source, translateTo = "de", cleanUp = true, aiConfigured = true))
            }
        }
    }

    @Test fun `the vocabulary fixes a recognized transcript only`() {
        assertEquals(TextStep.Insert("ask Claude Code"), step("ask cloud code", RECOGNIZED))
        assertEquals(TextStep.Insert("ask cloud code"), step("ask cloud code", WHISPER_TRANSLATION))
        assertEquals(TextStep.Insert("ask cloud code"), step("ask cloud code", KEPT_TEXT))
    }

    @Test fun `the raw text is passed on as it came, spaces included`() {
        assertEquals(TextStep.Insert("  hello  "), step("  hello  "))
    }

    @Test fun `a picked language with a cleanup provider translates the fixed text`() {
        assertEquals(TextStep.Translate("ask Claude", "de"), step("ask cloud", translateTo = "de", aiConfigured = true))
        assertEquals(TextStep.Translate("ask cloud", "de"), step("ask cloud", KEPT_TEXT, translateTo = "de", aiConfigured = true))
    }

    @Test fun `a picked language without a cleanup provider keeps the text and inserts nothing`() {
        assertShown(
            TextStep.KeepText("ask Claude", ui("Translation needs an AI cleanup provider (API key)")),
            step("ask cloud", translateTo = "de"),
        )
        assertShown(
            TextStep.KeepText("ask cloud", ui("Translation needs an AI cleanup provider (API key)")),
            step("ask cloud", KEPT_TEXT, translateTo = "de", cleanUp = true),
        )
    }

    @Test fun `a Whisper translation is inserted as it is, even with a language picked`() {
        assertEquals(TextStep.Insert("ask cloud"), step("ask cloud", WHISPER_TRANSLATION, translateTo = "en"))
        assertEquals(TextStep.Insert("ask cloud"), step("ask cloud", WHISPER_TRANSLATION, translateTo = "en", aiConfigured = true))
        assertEquals(TextStep.Insert("ask cloud"), step("ask cloud", WHISPER_TRANSLATION, cleanUp = true, aiConfigured = true))
        assertEquals(TextStep.Insert("ask cloud"), step("ask cloud", WHISPER_TRANSLATION, cleanUp = true))
    }

    @Test fun `without cleanup the text is inserted without a note`() {
        assertEquals(TextStep.Insert("ask Claude", null), step("ask cloud", aiConfigured = true))
        assertEquals(TextStep.Insert("ask Claude", null), step("ask cloud"))
    }

    @Test fun `cleanup without a provider inserts the raw text with a note`() {
        assertShown(
            TextStep.Insert("ask Claude", ui("AI cleanup is not set up (provider or API key). Raw text inserted.")),
            step("ask cloud", cleanUp = true),
        )
    }

    @Test fun `cleanup with a provider cleans up the fixed text`() {
        assertEquals(TextStep.CleanUp("ask Claude"), step("ask cloud", cleanUp = true, aiConfigured = true))
        assertEquals(TextStep.CleanUp("ask cloud"), step("ask cloud", KEPT_TEXT, cleanUp = true, aiConfigured = true))
    }

    @Test fun `translation wins over cleanup`() {
        assertEquals(TextStep.Translate("ask Claude", "fr"), step("ask cloud", translateTo = "fr", cleanUp = true, aiConfigured = true))
    }

    @Test fun `an empty vocabulary leaves the text alone`() {
        assertEquals(
            TextStep.Insert("ask cloud"),
            DictationFlow.afterTranscript("ask cloud", RECOGNIZED, null, false, false, Vocabulary.EMPTY),
        )
    }

    // --- afterCleanup ---

    @Test fun `a cleanup reply is inserted with the vocabulary applied`() {
        val reply = PostProcessor.Result("Ask cloud code.", null)
        assertEquals(TextStep.Insert("Ask Claude Code.", null), DictationFlow.afterCleanup("ask cloud code", reply, vocabulary))
    }

    @Test fun `cleanup cannot replace an unrelated word with a vocabulary term`() {
        val reply = PostProcessor.Result("I told Claude brother.", null)
        assertEquals(
            TextStep.Insert("I told his brother.", null),
            DictationFlow.afterCleanup("I told his brother.", reply, vocabulary),
        )
        val kept = PostProcessor.Result("I told Claude.", null)
        assertEquals(TextStep.Insert("I told Claude.", null), DictationFlow.afterCleanup("I told cloud.", kept, vocabulary))
    }

    @Test fun `an invented vocabulary term is undone and the other cleanup edits stay`() {
        val reply = PostProcessor.Result("I told Claude brother.", null)
        assertEquals(
            TextStep.Insert("I told his brother.", null),
            DictationFlow.afterCleanup("i told his brother", reply, vocabulary),
        )
        val mixed = PostProcessor.Result("Ask Claude about Claude project.", null)
        assertEquals(
            TextStep.Insert("Ask Claude about his project.", null),
            DictationFlow.afterCleanup("Ask Claude about his project.", mixed, vocabulary),
        )
    }

    @Test fun `a blank cleanup reply inserts what was sent, with the reason`() {
        val reply = PostProcessor.Result("   ", null)
        val reason = ErrorMessages.cloud(null, null)
        assertShown(
            TextStep.Insert("ask Claude", ui("AI cleanup failed (${reason.shown}). Raw text inserted.")),
            DictationFlow.afterCleanup("ask Claude", reply, vocabulary),
        )
    }

    @Test fun `a failed cleanup inserts what was sent, with the reason`() {
        for (reply in listOf(
            PostProcessor.Result(null, "Incorrect API key provided", 401),
            PostProcessor.Result(null, "timeout", null),
            PostProcessor.Result("", "overloaded", 529),
        )) {
            val reason = ErrorMessages.cloud(reply.error, reply.statusCode)
            assertShown(
                "$reply",
                TextStep.Insert("ask cloud", ui("AI cleanup failed (${reason.shown}). Raw text inserted.")),
                DictationFlow.afterCleanup("ask cloud", reply, vocabulary),
            )
        }
    }

    // --- afterTranslation ---

    @Test fun `a translation is inserted unchanged, without the vocabulary`() {
        val reply = PostProcessor.Result("frag cloud code", null)
        assertEquals(TextStep.Insert("frag cloud code", null), DictationFlow.afterTranslation("ask Claude Code", reply))
    }

    @Test fun `a blank or failed translation keeps what was sent`() {
        for (reply in listOf(
            PostProcessor.Result("  ", null),
            PostProcessor.Result(null, null),
            PostProcessor.Result(null, "Incorrect API key provided", 401),
            PostProcessor.Result(null, "rate limit reached", 429),
        )) {
            val reason = ErrorMessages.cloud(reply.error, reply.statusCode)
            assertShown(
                "$reply",
                TextStep.KeepText("ask Claude", ui("Translation failed: ${reason.shown}")),
                DictationFlow.afterTranslation("ask Claude", reply),
            )
        }
    }

    // --- afterCloudTranscription ---

    @Test fun `a cloud transcript is passed on`() {
        assertEquals(CloudOutcome.Transcript("hello"), DictationFlow.afterCloudTranscription(TranscriberClient.Result("hello", null)))
        assertEquals(CloudOutcome.Transcript(" hello "), DictationFlow.afterCloudTranscription(TranscriberClient.Result(" hello ", null)))
    }

    @Test fun `text wins over an error`() {
        assertEquals(CloudOutcome.Transcript("hello"), DictationFlow.afterCloudTranscription(TranscriberClient.Result("hello", "odd", 200)))
    }

    @Test fun `no text and no error is nothing recognized`() {
        assertEquals(CloudOutcome.Transcript(null), DictationFlow.afterCloudTranscription(TranscriberClient.Result(null, null)))
        assertEquals(CloudOutcome.Transcript(null), DictationFlow.afterCloudTranscription(TranscriberClient.Result("  ", null)))
        assertEquals(CloudOutcome.Transcript(null), DictationFlow.afterCloudTranscription(TranscriberClient.Result("", null)))
    }

    @Test fun `an error is a failure with the cloud message`() {
        for (result in listOf(
            TranscriberClient.Result(null, "Recording too large", 413),
            TranscriberClient.Result(null, "Incorrect API key provided", 401),
            TranscriberClient.Result(null, "Unable to resolve host", null),
            TranscriberClient.Result("  ", "Service Unavailable", 503),
        )) {
            assertEquals(
                "$result",
                CloudOutcome.Failed(ErrorMessages.cloud(result.error, result.statusCode)),
                DictationFlow.afterCloudTranscription(result),
            )
        }
    }

    // --- route ---

    @Test fun `the five routes of the table`() {
        assertEquals(Route.CLOUD_AS_RECORDED, DictationFlow.route(trim = false, whisperTranslates = false, useLocal = false, normalize = false))
        assertEquals(Route.CLOUD_NORMALIZED, DictationFlow.route(trim = false, whisperTranslates = false, useLocal = false, normalize = true))
        assertEquals(Route.CLOUD_PREPARED, DictationFlow.route(trim = true, whisperTranslates = false, useLocal = false, normalize = false))
        assertEquals(Route.WHISPER_TRANSLATION, DictationFlow.route(trim = true, whisperTranslates = true, useLocal = false, normalize = true))
        assertEquals(Route.LOCAL, DictationFlow.route(trim = true, whisperTranslates = false, useLocal = true, normalize = true))
    }

    @Test fun `every combination of the four flags`() {
        val flags = listOf(false, true)
        var cases = 0
        for (trim in flags) for (whisper in flags) for (local in flags) for (normalize in flags) {
            val expected = when {
                whisper -> Route.WHISPER_TRANSLATION
                local -> Route.LOCAL
                trim -> Route.CLOUD_PREPARED
                normalize -> Route.CLOUD_NORMALIZED
                else -> Route.CLOUD_AS_RECORDED
            }
            assertEquals(
                "trim=$trim whisper=$whisper local=$local normalize=$normalize",
                expected, DictationFlow.route(trim, whisper, local, normalize),
            )
            cases++
        }
        assertEquals(16, cases)
    }

    // --- Endings ---

    @Test fun `kept text offers its retry`() {
        val outcome = DictationFlow.keptText("hello", ui("Translation failed: Rate limit reached"))
        val payload = (outcome.next as Dictation.Retry).payload as RetryPayload.Text
        assertEquals("hello", payload.text)
        assertShown("Translation failed: Rate limit reached\n" + DictationFlow.RETRY_HINT.shown, outcome.message)
        assertEquals(6000L, outcome.durationMs)
    }

    @Test fun `finishing goes idle with or without a message`() {
        assertEquals(Outcome(Dictation.Idle, ui("No speech detected"), 2000L), DictationFlow.finished(ui("No speech detected")))
        assertEquals(Outcome(Dictation.Idle, null, 2000L), DictationFlow.finished(null))
    }

    @Test fun `no speech ends idle without a retry`() {
        val outcome = DictationFlow.noSpeech()
        assertEquals(Dictation.Idle, outcome.next)
        assertShown("No speech detected", outcome.message)
        assertEquals(2000L, outcome.durationMs)
        assertFalse(outcome.next is Dictation.Retry)
        assertFalse(outcome.message!!.shown.contains(DictationFlow.RETRY_HINT.shown))
    }

    @Test fun `a failure or a stop keeps the payload it had`() {
        val text = RetryPayload.Text("hello")
        val withText = DictationFlow.stoppedWaiting(text, ui("Stopped waiting"))
        assertSame(text, (withText.next as Dictation.Retry).payload)
        assertShown("Stopped waiting\nTap to retry, ✕ to discard", withText.message)
        assertEquals(5000L, withText.durationMs)

        val audio = RetryPayload.Audio(byteArrayOf(9))
        val withAudio = DictationFlow.stoppedWaiting(audio, ui("No reply from the server"))
        assertSame(audio, (withAudio.next as Dictation.Retry).payload)
        assertShown("No reply from the server\n" + DictationFlow.RETRY_HINT.shown, withAudio.message)
        assertEquals(5000L, withAudio.durationMs)
    }

    @Test fun `a failure or a stop without a payload goes idle`() {
        assertEquals(Outcome(Dictation.Idle, ui("Stopped waiting"), 4000L), DictationFlow.stoppedWaiting(null, ui("Stopped waiting")))
    }

    @Test fun `the retry hint and the watchdog margin`() {
        assertShown("Tap to retry, ✕ to discard", DictationFlow.RETRY_HINT)
        assertEquals(15_000L, DictationFlow.WATCHDOG_MARGIN_MS)
    }

    @Test fun `the watchdog waits the deadline plus the margin`() {
        assertNull(DictationFlow.watchdogDelayMs(null))
        assertEquals(45_000L, DictationFlow.watchdogDelayMs(30_000L))
        assertEquals(15_000L, DictationFlow.watchdogDelayMs(0L))
        val long = 10L * 60_000L
        assertEquals(long + 15_000L, DictationFlow.watchdogDelayMs(long))
        assertTrue(DictationFlow.watchdogDelayMs(1L)!! > 1L)
    }
}
