package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    @Test fun `the signal colors stay distinct`() {
        val signals = listOf(SignalColors.RECORDING, SignalColors.CLEANUP, SignalColors.RETRY, SignalColors.ON_SIGNAL)
        assertEquals(signals.size, signals.toSet().size)
    }

    @Test fun `a recording is the cleanup color with cleanup and the recording color without`() {
        assertEquals(SignalColors.CLEANUP, recordingColor(cleanupThisDictation = true))
        assertEquals(SignalColors.RECORDING, recordingColor(cleanupThisDictation = false))
    }

    // --- The hold ring ---

    @Test fun `holding in Idle shows the cleanup color, or the recording color when cleanup is Never`() {
        assertEquals(SignalColors.CLEANUP, holdRingColor(Dictation.Idle, Prefs.CLEANUP_HOLD))
        assertEquals(SignalColors.CLEANUP, holdRingColor(Dictation.Idle, Prefs.CLEANUP_ALWAYS))
        assertEquals(SignalColors.RECORDING, holdRingColor(Dictation.Idle, Prefs.CLEANUP_NEVER))
    }

    @Test fun `only Never gives the recording color in Idle`() {
        // A stored mode this version doesn't know is not Never.
        assertEquals(SignalColors.CLEANUP, holdRingColor(Dictation.Idle, "sometimes"))
        assertEquals(SignalColors.CLEANUP, holdRingColor(Dictation.Idle, ""))
    }

    @Test fun `holding to discard or to stop waiting shows the retry color in every mode`() {
        for (mode in modes) {
            for (state in listOf(retryAudio, retryText, transcribing, polishing, inserting)) {
                assertEquals("$mode $state", SignalColors.RETRY, holdRingColor(state, mode))
            }
        }
    }

    @Test fun `a recording gets no ring`() {
        for (mode in modes) assertNull(holdRingColor(recording, mode))
    }

    @Test fun `a recording Hot bar pick applies only when it changes something`() {
        assertFalse(recordingHotBarApplies(null))
        assertFalse(recordingHotBarApplies(PerchPick(null)))
        assertTrue(recordingHotBarApplies(PerchPick(PerchStyle.AsSpoken)))
        assertTrue(recordingHotBarApplies(PerchPick(null, PerchLanguage.Into("es"))))
    }

    // --- TalkBack: the button's description and actions ---

    @Test fun `Idle offers dictation, and a hold with cleanup unless the mode is Never`() {
        assertEquals(
            ButtonDescription(UiText(R.string.budgie_dictation), UiText(R.string.start_dictation), UiText(R.string.dictate_with_ai_cleanup)),
            buttonDescription(Dictation.Idle, Prefs.CLEANUP_HOLD),
        )
        assertEquals(
            ButtonDescription(UiText(R.string.budgie_dictation), UiText(R.string.start_dictation), UiText(R.string.dictate_with_ai_cleanup)),
            buttonDescription(Dictation.Idle, Prefs.CLEANUP_ALWAYS),
        )
        assertEquals(
            ButtonDescription(UiText(R.string.budgie_dictation), UiText(R.string.start_dictation), null),
            buttonDescription(Dictation.Idle, Prefs.CLEANUP_NEVER),
        )
    }

    @Test fun `the other states read the same in every mode`() {
        val expected = listOf(
            recording to ButtonDescription(UiText(R.string.budgie_recording), UiText(R.string.stop_and_transcribe), null),
            transcribing to ButtonDescription(UiText(R.string.budgie_transcribing), null, UiText(R.string.stop_waiting)),
            polishing to ButtonDescription(UiText(R.string.budgie_transcribing), null, UiText(R.string.stop_waiting)),
            inserting to ButtonDescription(UiText(R.string.budgie_inserting_the_text), null, UiText(R.string.stop_waiting)),
            retryText to ButtonDescription(UiText(R.string.budgie_cleanup_or_translation_failed), UiText(R.string.action_retry), UiText(R.string.action_discard_the_text)),
            retryAudio to ButtonDescription(UiText(R.string.budgie_transcription_failed), UiText(R.string.action_retry), UiText(R.string.action_discard_the_recording)),
        )
        for (mode in modes) {
            for ((state, description) in expected) {
                assertEquals("$mode $state", description, buttonDescription(state, mode))
            }
        }
    }

    // --- The user's own colors and opacity ---

    private val palette = OverlayColors(button = 1, onButton = 2, busy = 3, onBusy = 4, bubble = 5, onBubble = 6)

    @Test
    fun `without a picked color every state keeps its own`() {
        val prefs = FakePrefs()
        for (state in PaintedState.entries) {
            assertNull(state.customColor(prefs))
            assertEquals(Prefs.OPACITY_IDLE.default, state.opacity(prefs))
        }
        for (signal in listOf(SignalColors.RECORDING, SignalColors.CLEANUP, SignalColors.RETRY)) {
            assertEquals(signal, prefs.signalColor(signal))
        }
        assertEquals(palette.button, fillOf(ButtonTone.THEME, palette, null))
        assertEquals(palette.onButton, glyphOf(ButtonTone.THEME, palette, null))
        assertEquals(SignalColors.CLEANUP, fillOf(ButtonTone.CLEANUP, palette, null))
        assertEquals(SignalColors.ON_SIGNAL, glyphOf(ButtonTone.CLEANUP, palette, null))
    }

    @Test
    fun `a picked color changes its own state only, and the default brings the old one back`() {
        val prefs = FakePrefs()
        val teal = 0xFF0E6B6B.toInt()
        prefs.edit().also { PaintedState.RECORDING.save(it, teal, 60) }.apply()
        assertEquals(teal, prefs.signalColor(SignalColors.RECORDING))
        assertEquals(60, PaintedState.RECORDING.opacity(prefs))
        assertEquals(SignalColors.CLEANUP, prefs.signalColor(SignalColors.CLEANUP))
        assertNull(PaintedState.IDLE.customColor(prefs))
        prefs.edit().also { PaintedState.RECORDING.save(it, null, Prefs.OPACITY_RECORDING.default) }.apply()
        assertEquals(SignalColors.RECORDING, prefs.signalColor(SignalColors.RECORDING))
    }

    @Test
    fun `a stored opacity never hides the button`() {
        val prefs = FakePrefs()
        prefs.edit().put(Prefs.OPACITY_IDLE, 0).apply()
        assertEquals(PaintedState.MIN_OPACITY, PaintedState.IDLE.opacity(prefs))
        prefs.edit().put(Prefs.OPACITY_IDLE, 300).apply()
        assertEquals(Prefs.OPACITY_IDLE.default, PaintedState.IDLE.opacity(prefs))
    }

    @Test
    fun `transcribing and retry are not painted`() {
        assertNull(PaintedState.of(ButtonTone.BUSY))
        assertNull(PaintedState.of(ButtonTone.RETRY))
    }

    @Test
    fun `the glyph stays readable on any picked color`() {
        val white = 0xFFFFFFFF.toInt()
        val black = 0xFF000000.toInt()
        assertEquals(SignalColors.ON_SIGNAL, glyphOn(black))
        assertTrue(glyphOn(white) != SignalColors.ON_SIGNAL)
        assertEquals(glyphOn(white), glyphOn(0xFFFFEB3B.toInt()))
        assertEquals(SignalColors.ON_SIGNAL, glyphOn(SignalColors.RECORDING))
        assertEquals(SignalColors.ON_SIGNAL, glyphOn(SignalColors.CLEANUP))
    }

    @Test
    fun `the retry glyph stays off the on-signal color, and recording and cleanup keep it`() {
        assertEquals(glyphOn(SignalColors.RETRY), glyphOf(ButtonTone.RETRY, palette, null))
        assertTrue(glyphOf(ButtonTone.RETRY, palette, null) != SignalColors.ON_SIGNAL)
        assertEquals(SignalColors.ON_SIGNAL, glyphOf(ButtonTone.RECORDING, palette, null))
        assertEquals(SignalColors.ON_SIGNAL, glyphOf(ButtonTone.CLEANUP, palette, null))
    }

    // --- Sizes and times ---

    @Test
    fun `the defaults match the pref defaults and an unknown value reads as the default`() {
        assertEquals(Prefs.BUTTON_SIZE_DP.default, OverlaySizes.buttonDp(Prefs.BUTTON_SIZE_DP.default))
        assertEquals(1f, OverlaySizes.scale(Prefs.BUTTON_SIZE_DP.default))
        assertEquals(Prefs.EDGE_GLOW_WIDTH_DP.default, OverlaySizes.glowDp(Prefs.EDGE_GLOW_WIDTH_DP.default))
        assertEquals(Prefs.HOLD_MS.default.toLong(), OverlaySizes.holdMs(Prefs.HOLD_MS.default))
        for (stored in listOf(0, -1, 50, 1000)) {
            assertEquals(Prefs.BUTTON_SIZE_DP.default, OverlaySizes.buttonDp(stored))
            assertEquals(Prefs.EDGE_GLOW_WIDTH_DP.default, OverlaySizes.glowDp(stored))
            assertEquals(Prefs.HOLD_MS.default.toLong(), OverlaySizes.holdMs(stored))
        }
    }

    @Test
    fun `every offered size and time is kept`() {
        assertEquals(OverlaySizes.BUTTON_CHOICES, OverlaySizes.BUTTON_CHOICES.map(OverlaySizes::buttonDp))
        assertEquals(
            OverlaySizes.BUTTON_CHOICES.map { it / OverlaySizes.BUTTON_DP.toFloat() },
            OverlaySizes.BUTTON_CHOICES.map(OverlaySizes::scale),
        )
        assertEquals(OverlaySizes.GLOW_CHOICES, OverlaySizes.GLOW_CHOICES.map(OverlaySizes::glowDp))
        assertEquals(OverlaySizes.HOLD_CHOICES.map { it.toLong() }, OverlaySizes.HOLD_CHOICES.map(OverlaySizes::holdMs))
    }

    // --- The label beside the button ---

    @Test
    fun `the state in words names each busy state`() {
        assertNull(stateWords(Dictation.Idle, cleanupThisDictation = true))
        assertEquals(UiText(R.string.recording), stateWords(Dictation.Recording(1), false))
        assertEquals(UiText(R.string.recording_with_cleanup), stateWords(Dictation.Recording(1), true))
        assertEquals(UiText(R.string.working), stateWords(Dictation.Transcribing(1), false))
        assertEquals(UiText(R.string.working), stateWords(Dictation.Inserting(1), true))
        assertEquals(UiText(R.string.tap_to_retry), stateWords(Dictation.Retry(RetryPayload.Text("t")), false))
    }

    @Test
    fun `without the state in words the label shows only the picks, as before`() {
        val polished = ui("Polished")
        assertNull(buttonLabel(Dictation.Recording(1), true, null, showState = false))
        assertEquals(listOf(polished).joined(" · "), buttonLabel(Dictation.Recording(1), true, polished, showState = false))
        assertEquals(listOf(polished).joined(" · "), buttonLabel(Dictation.Inserting(1), true, polished, showState = false))
        assertNull(buttonLabel(Dictation.Retry(RetryPayload.Text("t")), true, polished, showState = false))
        assertNull(buttonLabel(Dictation.Idle, true, polished, showState = false))
    }

    @Test
    fun `with the state in words the label says the state, then the picks`() {
        val polished = ui("Polished")
        assertEquals(listOf(UiText(R.string.recording)).joined(" · "), buttonLabel(Dictation.Recording(1), false, null, showState = true))
        assertEquals(
            listOf(UiText(R.string.recording_with_cleanup), polished).joined(" · "),
            buttonLabel(Dictation.Recording(1), true, polished, showState = true),
        )
        assertEquals(listOf(UiText(R.string.tap_to_retry)).joined(" · "), buttonLabel(Dictation.Retry(RetryPayload.Text("t")), true, polished, showState = true))
        assertNull(buttonLabel(Dictation.Idle, false, null, showState = true))
    }
}
