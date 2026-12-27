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

    @Test fun `a tap during recording stops and transcribes, and a hold opens the Hot bar`() {
        assertTrue(tapStopsRecording(recording))
        assertFalse(tapStopsRecording(Dictation.Idle))
        assertTrue(holdOpensHotBar(Dictation.Idle))
        assertTrue(holdOpensHotBar(recording))
        assertFalse(holdOpensHotBar(transcribing))
        assertFalse(recordingHotBarApplies(null))
        assertFalse(recordingHotBarApplies(PerchPick(null)))
        assertTrue(recordingHotBarApplies(PerchPick(PerchStyle.AsSpoken)))
        assertTrue(recordingHotBarApplies(PerchPick(null, PerchLanguage.Into("es"))))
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

    // --- The user's own colors and opacity ---

    private val palette = OverlayColors(button = 1, onButton = 2, busy = 3, onBusy = 4, bubble = 5, onBubble = 6)

    @Test
    fun `without a picked color every state keeps its own`() {
        val prefs = FakePrefs()
        for (state in PaintedState.entries) {
            assertNull(state.customColor(prefs))
            assertEquals(100, state.opacity(prefs))
        }
        for (signal in listOf(SignalColors.RECORDING, SignalColors.CLEANUP, SignalColors.RETRY)) {
            assertEquals(signal, prefs.signalColor(signal))
        }
        assertEquals(1, fillOf(ButtonTone.THEME, palette, null))
        assertEquals(2, glyphOf(ButtonTone.THEME, palette, null))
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
        prefs.edit().also { PaintedState.RECORDING.save(it, null, 100) }.apply()
        assertEquals(SignalColors.RECORDING, prefs.signalColor(SignalColors.RECORDING))
    }

    @Test
    fun `a stored opacity never hides the button`() {
        val prefs = FakePrefs()
        prefs.edit().put(Prefs.OPACITY_IDLE, 0).apply()
        assertEquals(PaintedState.MIN_OPACITY, PaintedState.IDLE.opacity(prefs))
        prefs.edit().put(Prefs.OPACITY_IDLE, 300).apply()
        assertEquals(100, PaintedState.IDLE.opacity(prefs))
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
        assertEquals(white, glyphOn(black))
        assertEquals(black, glyphOn(white))
        assertEquals(black, glyphOn(0xFFFFEB3B.toInt()))
        assertEquals(white, glyphOn(SignalColors.RECORDING))
        assertEquals(white, glyphOn(SignalColors.CLEANUP))
    }

    @Test
    fun `the retry icon is black on orange, and red and purple keep white`() {
        assertEquals(0xFF000000.toInt(), glyphOf(ButtonTone.RETRY, palette, null))
        assertEquals(SignalColors.ON_SIGNAL, glyphOf(ButtonTone.RECORDING, palette, null))
        assertEquals(SignalColors.ON_SIGNAL, glyphOf(ButtonTone.CLEANUP, palette, null))
    }

    // --- Sizes and times ---

    @Test
    fun `the defaults are today's sizes and an unknown value reads as the default`() {
        assertEquals(44, OverlaySizes.buttonDp(Prefs.BUTTON_SIZE_DP.default))
        assertEquals(1f, OverlaySizes.scale(Prefs.BUTTON_SIZE_DP.default))
        assertEquals(14, OverlaySizes.glowDp(Prefs.EDGE_GLOW_WIDTH_DP.default))
        assertEquals(800L, OverlaySizes.holdMs(Prefs.HOLD_MS.default))
        for (stored in listOf(0, -1, 50, 1000)) {
            assertEquals(44, OverlaySizes.buttonDp(stored))
            assertEquals(14, OverlaySizes.glowDp(stored))
            assertEquals(800L, OverlaySizes.holdMs(stored))
        }
    }

    @Test
    fun `every offered size and time is kept`() {
        assertEquals(listOf(1f, 56 / 44f, 72 / 44f), listOf(44, 56, 72).map(OverlaySizes::scale))
        assertEquals(listOf(14, 32), listOf(14, 32).map(OverlaySizes::glowDp))
        assertEquals(listOf(600L, 800L, 1200L), listOf(600, 800, 1200).map(OverlaySizes::holdMs))
    }

    // --- The label beside the button ---

    @Test
    fun `the state in words names each busy state`() {
        assertNull(stateWords(Dictation.Idle, cleanupThisDictation = true))
        assertEquals("Recording", stateWords(Dictation.Recording(1), false))
        assertEquals("Recording with cleanup", stateWords(Dictation.Recording(1), true))
        assertEquals("Working", stateWords(Dictation.Transcribing(1), false))
        assertEquals("Working", stateWords(Dictation.Inserting(1), true))
        assertEquals("Tap to retry", stateWords(Dictation.Retry(RetryPayload.Text("t")), false))
    }

    @Test
    fun `without the state in words the label shows only the picks, as before`() {
        assertNull(buttonLabel(Dictation.Recording(1), true, null, showState = false))
        assertEquals("Polished", buttonLabel(Dictation.Recording(1), true, "Polished", showState = false))
        assertEquals("Polished", buttonLabel(Dictation.Inserting(1), true, "Polished", showState = false))
        assertNull(buttonLabel(Dictation.Retry(RetryPayload.Text("t")), true, "Polished", showState = false))
        assertNull(buttonLabel(Dictation.Idle, true, "Polished", showState = false))
    }

    @Test
    fun `with the state in words the label says the state, then the picks`() {
        assertEquals("Recording", buttonLabel(Dictation.Recording(1), false, null, showState = true))
        assertEquals("Recording with cleanup · Polished", buttonLabel(Dictation.Recording(1), true, "Polished", showState = true))
        assertEquals("Tap to retry", buttonLabel(Dictation.Retry(RetryPayload.Text("t")), true, "Polished", showState = true))
        assertNull(buttonLabel(Dictation.Idle, false, null, showState = true))
    }
}
