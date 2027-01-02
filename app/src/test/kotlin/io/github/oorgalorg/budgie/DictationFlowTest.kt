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
                assertEquals("'$raw' from $source", TextStep.Finish(DictationFlow.NO_SPEECH),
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
        assertEquals(
            TextStep.KeepText("ask Claude", DictationFlow.TRANSLATION_NEEDS_PROVIDER),
            step("ask cloud", translateTo = "de"),
        )
        assertEquals(
            TextStep.KeepText("ask cloud", DictationFlow.TRANSLATION_NEEDS_PROVIDER),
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
        assertEquals(
            TextStep.Insert("ask Claude", DictationFlow.CLEANUP_NOT_SET_UP),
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
        assertEquals(
            TextStep.Insert("ask Claude", UiText(R.string.ai_cleanup_failed_raw_text, reason)),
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
            assertEquals(
                "$reply",
                TextStep.Insert("ask cloud", UiText(R.string.ai_cleanup_failed_raw_text, reason)),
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
            assertEquals(
                "$reply",
                TextStep.KeepText("ask Claude", UiText(R.string.translation_failed, reason)),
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
        // Independent of DictationFlow.route: each row is trim, whisper, local, normalize.
        val expected = mapOf(
            listOf(false, false, false, false) to Route.CLOUD_AS_RECORDED,
            listOf(false, false, false, true) to Route.CLOUD_NORMALIZED,
            listOf(false, false, true, false) to Route.LOCAL,
            listOf(false, false, true, true) to Route.LOCAL,
            listOf(false, true, false, false) to Route.WHISPER_TRANSLATION,
            listOf(false, true, false, true) to Route.WHISPER_TRANSLATION,
            listOf(false, true, true, false) to Route.WHISPER_TRANSLATION,
            listOf(false, true, true, true) to Route.WHISPER_TRANSLATION,
            listOf(true, false, false, false) to Route.CLOUD_PREPARED,
            listOf(true, false, false, true) to Route.CLOUD_PREPARED,
            listOf(true, false, true, false) to Route.LOCAL,
            listOf(true, false, true, true) to Route.LOCAL,
            listOf(true, true, false, false) to Route.WHISPER_TRANSLATION,
            listOf(true, true, false, true) to Route.WHISPER_TRANSLATION,
            listOf(true, true, true, false) to Route.WHISPER_TRANSLATION,
            listOf(true, true, true, true) to Route.WHISPER_TRANSLATION,
        )
        assertEquals(16, expected.size)
        for ((flags, route) in expected) {
            val trim = flags[0]
            val whisper = flags[1]
            val local = flags[2]
            val normalize = flags[3]
            assertEquals(
                "trim=$trim whisper=$whisper local=$local normalize=$normalize",
                route, DictationFlow.route(trim, whisper, local, normalize),
            )
        }
    }

    // --- Endings ---

    @Test fun `kept text offers its retry`() {
        val failed = UiText(R.string.translation_failed, ErrorMessages.cloud("rate limit reached", 429))
        val outcome = DictationFlow.keptText("hello", failed)
        val payload = (outcome.next as Dictation.Retry).payload as RetryPayload.Text
        assertEquals("hello", payload.text)
        assertEquals(listOf(failed, DictationFlow.RETRY_HINT).joined("\n"), outcome.message)
        assertEquals(6000L, outcome.durationMs)
    }

    @Test fun `finishing goes idle with or without a message`() {
        assertEquals(Outcome(Dictation.Idle, DictationFlow.NO_SPEECH, 2000L), DictationFlow.finished(DictationFlow.NO_SPEECH))
        assertEquals(Outcome(Dictation.Idle, null, 2000L), DictationFlow.finished(null))
    }

    @Test fun `no speech ends idle without a retry`() {
        val outcome = DictationFlow.noSpeech()
        assertEquals(Dictation.Idle, outcome.next)
        assertEquals(DictationFlow.NO_SPEECH, outcome.message)
        assertEquals(2000L, outcome.durationMs)
        assertFalse(outcome.next is Dictation.Retry)
        assertFalse(outcome.message == DictationFlow.RETRY_HINT)
    }

    @Test fun `a failure or a stop keeps the payload it had`() {
        val text = RetryPayload.Text("hello")
        val stopped = ui("Stopped waiting")
        val withText = DictationFlow.stoppedWaiting(text, stopped)
        assertSame(text, (withText.next as Dictation.Retry).payload)
        assertEquals(listOf(stopped, DictationFlow.RETRY_HINT).joined("\n"), withText.message)
        assertEquals(5000L, withText.durationMs)

        val audio = RetryPayload.Audio(byteArrayOf(9))
        val noReply = ui("No reply from the server")
        val withAudio = DictationFlow.stoppedWaiting(audio, noReply)
        assertSame(audio, (withAudio.next as Dictation.Retry).payload)
        assertEquals(listOf(noReply, DictationFlow.RETRY_HINT).joined("\n"), withAudio.message)
        assertEquals(5000L, withAudio.durationMs)
    }

    @Test fun `a failure or a stop without a payload goes idle`() {
        val stopped = ui("Stopped waiting")
        assertEquals(Outcome(Dictation.Idle, stopped, 4000L), DictationFlow.stoppedWaiting(null, stopped))
    }

    @Test fun `the retry hint and the watchdog margin`() {
        assertEquals(UiText(R.string.tap_to_retry_to_discard), DictationFlow.RETRY_HINT)
        assertTrue(DictationFlow.WATCHDOG_MARGIN_MS > 0)
    }

    @Test fun `the watchdog waits the deadline plus the margin`() {
        assertNull(DictationFlow.watchdogDelayMs(null))
        val margin = DictationFlow.WATCHDOG_MARGIN_MS
        assertEquals(30_000L + margin, DictationFlow.watchdogDelayMs(30_000L))
        assertEquals(margin, DictationFlow.watchdogDelayMs(0L))
        val long = 10L * 60_000L
        assertEquals(long + margin, DictationFlow.watchdogDelayMs(long))
        assertTrue(DictationFlow.watchdogDelayMs(1L)!! > 1L)
    }
}
