package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The overlay's pure rules: signal colors, the hold ring's color, TalkBack's description and actions (D2). */
internal class OverlayStateTest {

    private val modes = listOf(Prefs.CLEANUP_HOLD, Prefs.CLEANUP_ALWAYS, Prefs.CLEANUP_NEVER)

    private val recording = Dictation.Recording(sessionId = 7)
    private val transcribing = Dictation.Transcribing(sessionId = 7)
    private val polishing = Dictation.Transcribing(sessionId = 7, payload = RetryPayload.Text("hi"), isPolishing = true)
    private val inserting = Dictation.Inserting(sessionId = 7)
    private val retryAudio = Dictation.Retry(RetryPayload.Audio(ByteArray(4)))
    private val retryText = Dictation.Retry(RetryPayload.Text("hello"))

    @Test fun `the signal colors are fixed`() {
        assertEquals(0xFFE5484D.toInt(), SignalColors.RECORDING)
        assertEquals(0xFF8B5CF6.toInt(), SignalColors.CLEANUP)
        assertEquals(0xFFF59E0B.toInt(), SignalColors.RETRY)
        assertEquals(0xFFFFFFFF.toInt(), SignalColors.ON_SIGNAL)
    }

    @Test fun `a recording is purple with cleanup and red without`() {
        assertEquals(SignalColors.CLEANUP, recordingColor(cleanupThisDictation = true))
        assertEquals(SignalColors.RECORDING, recordingColor(cleanupThisDictation = false))
    }

    // --- The hold ring ---

    @Test fun `holding in Idle shows purple, or red when cleanup is Never`() {
        assertEquals(SignalColors.CLEANUP, holdRingColor(Dictation.Idle, Prefs.CLEANUP_HOLD))
        assertEquals(SignalColors.CLEANUP, holdRingColor(Dictation.Idle, Prefs.CLEANUP_ALWAYS))
        assertEquals(SignalColors.RECORDING, holdRingColor(Dictation.Idle, Prefs.CLEANUP_NEVER))
    }

    @Test fun `only Never gives a red ring in Idle`() {
        // A stored mode this version doesn't know is not Never.
        assertEquals(SignalColors.CLEANUP, holdRingColor(Dictation.Idle, "sometimes"))
        assertEquals(SignalColors.CLEANUP, holdRingColor(Dictation.Idle, ""))
    }

    @Test fun `holding to discard or to stop waiting shows orange in every mode`() {
        for (mode in modes) {
            for (state in listOf(retryAudio, retryText, transcribing, polishing, inserting)) {
                assertEquals("$mode $state", SignalColors.RETRY, holdRingColor(state, mode))
            }
        }
    }

    @Test fun `a recording gets no ring`() {
        for (mode in modes) assertNull(holdRingColor(recording, mode))
    }

    // --- TalkBack: the button's description and actions ---

    @Test fun `Idle offers dictation, and a hold with cleanup unless the mode is Never`() {
        assertEquals(
            ButtonDescription("Budgie dictation", "start dictation", "dictate with AI cleanup"),
            buttonDescription(Dictation.Idle, Prefs.CLEANUP_HOLD),
        )
        assertEquals(
            ButtonDescription("Budgie dictation", "start dictation", "dictate with AI cleanup"),
            buttonDescription(Dictation.Idle, Prefs.CLEANUP_ALWAYS),
        )
        assertEquals(
            ButtonDescription("Budgie dictation", "start dictation", null),
            buttonDescription(Dictation.Idle, Prefs.CLEANUP_NEVER),
        )
    }

    @Test fun `the other states read the same in every mode`() {
        val expected = listOf(
            recording to ButtonDescription("Budgie, recording", "stop and transcribe", null),
            transcribing to ButtonDescription("Budgie, transcribing", null, "stop waiting"),
            polishing to ButtonDescription("Budgie, transcribing", null, "stop waiting"),
            inserting to ButtonDescription("Budgie, inserting the text", null, "stop waiting"),
            retryText to ButtonDescription("Budgie, cleanup or translation failed", "retry", "discard the text"),
            retryAudio to ButtonDescription("Budgie, transcription failed", "retry", "discard the recording"),
        )
        for (mode in modes) {
            for ((state, description) in expected) {
                assertEquals("$mode $state", description, buttonDescription(state, mode))
            }
        }
    }

    // --- D2: translating and skipping cleanup from TalkBack ---

    @Test fun `without offered languages only Always has an action, to skip cleanup`() {
        assertEquals(emptyList<ArcChoice>(), translateActions(emptyList(), Prefs.CLEANUP_HOLD))
        assertEquals(emptyList<ArcChoice>(), translateActions(emptyList(), Prefs.CLEANUP_NEVER))
        assertEquals(listOf(ArcChoice.SkipCleanup), translateActions(emptyList(), Prefs.CLEANUP_ALWAYS))
    }

    @Test fun `each offered language is an action, in the offered order, then the skip action in Always`() {
        val offered = listOf("fr", "es", "en")
        val languages = listOf(ArcChoice.Language("fr"), ArcChoice.Language("es"), ArcChoice.Language("en"))
        assertEquals(languages, translateActions(offered, Prefs.CLEANUP_HOLD))
        assertEquals(languages, translateActions(offered, Prefs.CLEANUP_NEVER))
        assertEquals(languages + ArcChoice.SkipCleanup, translateActions(offered, Prefs.CLEANUP_ALWAYS))
    }

    @Test fun `the actions are named after the language and what they skip`() {
        assertEquals("Dictate and translate into Spanish", actionLabel(ArcChoice.Language("es")))
        assertEquals("Dictate and translate into English", actionLabel(ArcChoice.Language("en")))
        assertEquals("Dictate without AI cleanup", actionLabel(ArcChoice.SkipCleanup))
        assertEquals(
            listOf("Dictate and translate into German", "Dictate and translate into Polish", "Dictate without AI cleanup"),
            translateActions(listOf("de", "pl"), Prefs.CLEANUP_ALWAYS).map(::actionLabel),
        )
    }
}
