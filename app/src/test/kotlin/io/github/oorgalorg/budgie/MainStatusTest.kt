package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The main screen's status card, next steps, subtitles and model pick (docs/specs/07-main-screen-and-setup.md). */
class MainStatusTest {

    // --- The service as shown ---

    @Test
    fun `running is on and off is off, whatever the time`() {
        for (ms in listOf(0L, 1_999L, 2_000L, 60_000L)) {
            assertEquals(ServiceShown.ON, shownService(AccessibilityState.RUNNING, ms))
            assertEquals(ServiceShown.OFF, shownService(AccessibilityState.OFF, ms))
        }
    }

    @Test
    fun `switched on but not running is starting for two seconds after the resume`() {
        assertEquals(2_000L, SERVICE_START_GRACE_MS)
        assertEquals(ServiceShown.STARTING, shownService(AccessibilityState.ENABLED_NOT_RUNNING, 0))
        assertEquals(ServiceShown.STARTING, shownService(AccessibilityState.ENABLED_NOT_RUNNING, 1_999))
        assertEquals(ServiceShown.NOT_RUNNING, shownService(AccessibilityState.ENABLED_NOT_RUNNING, 2_000))
        assertEquals(ServiceShown.NOT_RUNNING, shownService(AccessibilityState.ENABLED_NOT_RUNNING, 3_600_000))
    }

    @Test
    fun `a resume after not running, with nothing changed, skips the grace`() {
        assertFalse(graceOnResume(ServiceShown.NOT_RUNNING, AccessibilityState.ENABLED_NOT_RUNNING, settingsOpened = false))
    }

    @Test
    fun `back from the accessibility settings the grace starts again`() {
        assertTrue(graceOnResume(ServiceShown.NOT_RUNNING, AccessibilityState.ENABLED_NOT_RUNNING, settingsOpened = true))
    }

    @Test
    fun `a change of state, or no not running before, starts the grace`() {
        // The service stopped while the screen was away, or was switched on elsewhere.
        assertTrue(graceOnResume(ServiceShown.ON, AccessibilityState.ENABLED_NOT_RUNNING, settingsOpened = false))
        assertTrue(graceOnResume(ServiceShown.OFF, AccessibilityState.ENABLED_NOT_RUNNING, settingsOpened = false))
        // Left while still starting, or never shown yet (the first resume).
        assertTrue(graceOnResume(ServiceShown.STARTING, AccessibilityState.ENABLED_NOT_RUNNING, settingsOpened = false))
        assertTrue(graceOnResume(null, AccessibilityState.ENABLED_NOT_RUNNING, settingsOpened = false))
        // The grace only matters while the service isn't running; for the others it changes nothing.
        assertTrue(graceOnResume(ServiceShown.NOT_RUNNING, AccessibilityState.RUNNING, settingsOpened = false))
        assertTrue(graceOnResume(ServiceShown.NOT_RUNNING, AccessibilityState.OFF, settingsOpened = false))
    }

    // --- The status card ---

    @Test
    fun `ready when nothing is missing and the service runs`() {
        assertShown(
            StatusCard(ui("Ready"), ui("Tap the Budgie button in any text field to dictate"), StatusTone.READY),
            statusCard(emptyList(), ServiceShown.ON),
        )
    }

    @Test
    fun `starting is neutral, not a problem`() {
        assertShown(
            StatusCard(ui("Starting"), ui("Budgie is starting. This takes a moment."), StatusTone.NEUTRAL),
            statusCard(emptyList(), ServiceShown.STARTING),
        )
    }

    @Test
    fun `not running uses the status line's sentence`() {
        val card = statusCard(emptyList(), ServiceShown.NOT_RUNNING)
        assertShown(StatusCard(ui("Not running"), ui("The accessibility service is on but not running."), StatusTone.ATTENTION), card)
        assertEquals(setupStatusLine(emptyList(), AccessibilityState.ENABLED_NOT_RUNNING), card.line)
    }

    @Test
    fun `something missing needs setup, with the status line's text`() {
        val missing = listOf(ui("microphone permission"), ui("accessibility service"))
        assertShown(
            StatusCard(ui("Setup needed"), ui("Missing: microphone permission, accessibility service."), StatusTone.ATTENTION),
            statusCard(missing, ServiceShown.OFF),
        )
        assertEquals(setupStatusLine(missing, AccessibilityState.OFF), statusCard(missing, ServiceShown.OFF).line)
        val one = listOf(ui("OpenAI API key"))
        assertEquals(setupStatusLine(one, AccessibilityState.RUNNING), statusCard(one, ServiceShown.ON).line)
        assertEquals(StatusTone.ATTENTION, statusCard(one, ServiceShown.ON).tone)
    }

    @Test
    fun `something missing while not running names both`() {
        val missing = listOf(ui("microphone permission"))
        val card = statusCard(missing, ServiceShown.NOT_RUNNING)
        assertShown("Setup needed", card.title)
        assertShown("Missing: microphone permission. The accessibility service is on but not running.", card.line)
        assertEquals(setupStatusLine(missing, AccessibilityState.ENABLED_NOT_RUNNING), card.line)
        assertEquals(StatusTone.ATTENTION, card.tone)
    }

    @Test
    fun `something missing while starting leaves out the not-running sentence`() {
        val missing = listOf(ui("a local model (download one under Speech to text)"))
        val card = statusCard(missing, ServiceShown.STARTING)
        assertShown(StatusCard(ui("Setup needed"), ui("Missing: a local model (download one under Speech to text)."), StatusTone.ATTENTION), card)
        assertEquals(setupStatusLine(missing, AccessibilityState.RUNNING), card.line)
    }

    // --- Next steps ---

    private val keyed = CloudTarget(CloudProvider.OPENAI, "sk-test", "gpt-4o-mini-transcribe")
    private val keyless = CloudTarget(CloudProvider.OPENROUTER, "", "openai/whisper-large-v3")
    private val noProvider = CloudTarget(null, "", "")
    private val noAddress = FakePrefs("transcription_provider" to "custom").transcriptionTarget()
    private val vendor = "Xiaomi, Redmi and POCO (HyperOS, MIUI)"

    /** Everything in place, in local mode, unless an argument says otherwise. */
    private fun reading(
        mic: Boolean = true, blocked: Boolean = false, shown: ServiceShown = ServiceShown.ON, local: Boolean = true,
        model: Boolean = true, downloading: Boolean = false, transcription: CloudTarget = keyed,
        always: Boolean = false, cleanup: CloudTarget = keyed,
        keyboard: Boolean = false, paths: InputPaths = InputPaths.FLOATING,
    ) = SetupReading(
        micGranted = mic, micBlocked = blocked, shown = shown, useLocal = local, hasLocalModel = model,
        modelDownloading = downloading, transcription = transcription,
        cleanupMode = if (always) Prefs.CLEANUP_ALWAYS else Prefs.CLEANUP_HOLD, cleanup = cleanup, vendorLabel = ui(vendor),
        keyboardVoiceTypingOn = keyboard, paths = paths,
    )

    private fun steps(
        mic: Boolean = true, blocked: Boolean = false, shown: ServiceShown = ServiceShown.ON, local: Boolean = true,
        model: Boolean = true, downloading: Boolean = false, transcription: CloudTarget = keyed,
        always: Boolean = false, cleanup: CloudTarget = keyed,
        keyboard: Boolean = false, paths: InputPaths = InputPaths.FLOATING,
    ) = nextSteps(reading(mic, blocked, shown, local, model, downloading, transcription, always, cleanup, keyboard, paths))

    @Test
    fun `the card of a reading counts cleanup only in Always`() {
        assertEquals(statusCard(emptyList(), ServiceShown.ON), statusCard(reading(cleanup = keyless)))
        assertShown(
            statusCard(listOf(ui("microphone permission"), ui("OpenRouter API key (for AI cleanup)")), ServiceShown.STARTING),
            statusCard(reading(mic = false, shown = ServiceShown.STARTING, always = true, cleanup = keyless)),
        )
    }

    @Test
    fun `nothing to do gives no steps`() {
        assertEquals(emptyList<NextStep>(), steps())
        assertEquals(emptyList<NextStep>(), steps(local = false, model = false))
        assertEquals(emptyList<NextStep>(), steps(always = true))
    }

    @Test
    fun `the microphone step`() {
        assertShown(
            listOf(NextStep(NextStepKind.MICROPHONE, ui("Allow the microphone"), ui("Tap to allow"), NextStepTarget.MIC_ROW)),
            steps(mic = false),
        )
        assertShown(
            listOf(NextStep(NextStepKind.MICROPHONE, ui("Allow the microphone"), ui("Blocked: tap to allow it in app info"), NextStepTarget.MIC_ROW)),
            steps(mic = false, blocked = true),
        )
    }

    @Test
    fun `a service that is off is turned on through the disclosure`() {
        assertShown(
            listOf(NextStep(
                NextStepKind.TURN_ON, ui("Turn on the floating button"),
                ui("In the accessibility settings. Budgie needs it to insert your text."), NextStepTarget.DISCLOSURE,
            )),
            steps(shown = ServiceShown.OFF),
        )
    }

    @Test
    fun `a service that is not running gets a restart and keep running`() {
        assertShown(
            listOf(
                NextStep(
                    NextStepKind.RESTART, ui("Turn Budgie off and on again"),
                    ui("Android stopped the service. Opens the accessibility settings."), NextStepTarget.DISCLOSURE,
                ),
                NextStep(
                    NextStepKind.KEEP_RUNNING, ui("Keep Budgie running"),
                    ui("So Android doesn't stop it again: settings for $vendor"), NextStepTarget.BACKGROUND_SCREEN,
                ),
            ),
            steps(shown = ServiceShown.NOT_RUNNING),
        )
    }

    @Test
    fun `a service that is starting adds nothing`() {
        assertEquals(emptyList<NextStep>(), steps(shown = ServiceShown.STARTING))
    }

    @Test
    fun `a missing model, and one that is downloading`() {
        assertShown(
            listOf(NextStep(NextStepKind.MODEL, ui("Download a model"), ui("Pick one under Speech to text"), NextStepTarget.MODEL_LIST)),
            steps(model = false),
        )
        assertShown(
            listOf(NextStep(
                NextStepKind.MODEL, ui("Wait for the model download"),
                ui("A download is running: see Speech to text"), NextStepTarget.MODEL_LIST,
            )),
            steps(model = false, downloading = true),
        )
        // An installed model is enough, whatever else downloads.
        assertEquals(emptyList<NextStep>(), steps(model = true, downloading = true))
    }

    @Test
    fun `cloud transcription needs its provider, then its key`() {
        assertShown(
            listOf(NextStep(NextStepKind.TRANSCRIPTION, ui("Finish cloud transcription"), ui("Missing: cloud provider."), NextStepTarget.TRANSCRIPTION_PROVIDER)),
            steps(local = false, transcription = noProvider),
        )
        assertShown(
            listOf(NextStep(NextStepKind.TRANSCRIPTION, ui("Finish cloud transcription"), ui("Missing: OpenRouter API key."), NextStepTarget.API_KEYS)),
            steps(local = false, transcription = keyless),
        )
        assertShown(
            listOf(NextStep(NextStepKind.TRANSCRIPTION, ui("Finish cloud transcription"), ui("Missing: custom server address."), NextStepTarget.API_KEYS)),
            steps(local = false, transcription = noAddress),
        )
    }

    @Test
    fun `each mode looks only at its own transcription`() {
        assertEquals(emptyList<NextStep>(), steps(local = true, model = true, transcription = noProvider))
        assertEquals(emptyList<NextStep>(), steps(local = false, model = false, downloading = true, transcription = keyed))
    }

    @Test
    fun `cleanup counts only when it is Always`() {
        assertEquals(emptyList<NextStep>(), steps(always = false, cleanup = keyless))
        assertEquals(emptyList<NextStep>(), steps(always = false, cleanup = noProvider))
        assertShown(
            listOf(NextStep(
                NextStepKind.CLEANUP, ui("Finish AI cleanup"),
                ui("Missing: OpenRouter API key. Cleanup is set to Always."), NextStepTarget.API_KEYS,
            )),
            steps(always = true, cleanup = keyless),
        )
        assertShown(
            listOf(NextStep(
                NextStepKind.CLEANUP, ui("Finish AI cleanup"),
                ui("Missing: cloud provider. Cleanup is set to Always."), NextStepTarget.CLEANUP_PROVIDER,
            )),
            steps(always = true, cleanup = noProvider),
        )
    }

    @Test
    fun `everything missing comes in the status line's order`() {
        val local = steps(mic = false, shown = ServiceShown.OFF, model = false, always = true, cleanup = keyless)
        assertEquals(listOf(NextStepKind.MICROPHONE, NextStepKind.TURN_ON, NextStepKind.MODEL, NextStepKind.CLEANUP), local.map { it.kind })
        val cloud = steps(mic = false, shown = ServiceShown.NOT_RUNNING, local = false, transcription = keyless, always = true, cleanup = noProvider)
        assertEquals(
            listOf(NextStepKind.MICROPHONE, NextStepKind.RESTART, NextStepKind.KEEP_RUNNING, NextStepKind.TRANSCRIPTION, NextStepKind.CLEANUP),
            cloud.map { it.kind },
        )
    }

    @Test
    fun `one step per thing the status line names, in the same order`() {
        val services = mapOf(
            ServiceShown.OFF to AccessibilityState.OFF, ServiceShown.ON to AccessibilityState.RUNNING,
            ServiceShown.STARTING to AccessibilityState.ENABLED_NOT_RUNNING, ServiceShown.NOT_RUNNING to AccessibilityState.ENABLED_NOT_RUNNING,
        )
        val kindOf = mapOf(
            "microphone permission" to NextStepKind.MICROPHONE, "accessibility service" to NextStepKind.TURN_ON,
            "keyboard voice typing" to NextStepKind.TURN_ON_KEYBOARD,
            "a local model (download one under Speech to text)" to NextStepKind.MODEL,
        )
        val targets = listOf(keyed, keyless, noProvider, noAddress)
        for (mic in listOf(true, false)) for ((shown, state) in services) for (local in listOf(true, false))
            for (model in listOf(true, false)) for (transcription in targets) for (always in listOf(true, false))
                for (cleanup in targets) for (paths in InputPaths.entries) for (keyboard in listOf(true, false)) {
                    val missing = missingSetup(
                        mic, state, local, model, transcription, always, cleanup, keyboard, paths,
                    )
                    val expected = missing.map { item ->
                        kindOf[item.shown] ?: if (item.shown.endsWith("(for AI cleanup)")) NextStepKind.CLEANUP else NextStepKind.TRANSCRIPTION
                    }
                    val kinds = steps(
                        mic, false, shown, local, model, false, transcription, always, cleanup, keyboard, paths,
                    ).map { it.kind }
                    val label = "mic $mic, $shown, local $local, model $model, $transcription, always $always, $cleanup, $paths, keyboard $keyboard"
                    assertEquals(label, expected, kinds - NextStepKind.RESTART - NextStepKind.KEEP_RUNNING)
                }
    }

    @Test
    fun `floating button only still needs the accessibility service`() {
        assertShown(
            listOf(NextStep(
                NextStepKind.TURN_ON, ui("Turn on the floating button"),
                ui("In the accessibility settings. Budgie needs it to insert your text."), NextStepTarget.DISCLOSURE,
            )),
            steps(shown = ServiceShown.OFF, keyboard = true, paths = InputPaths.FLOATING),
        )
        assertShown(
            StatusCard(ui("Setup needed"), ui("Missing: accessibility service."), StatusTone.ATTENTION),
            statusCard(reading(shown = ServiceShown.OFF, keyboard = true, paths = InputPaths.FLOATING)),
        )
        assertShown(
            StatusCard(ui("Ready"), ui("Tap the Budgie button in any text field to dictate"), StatusTone.READY),
            statusCard(reading(paths = InputPaths.FLOATING)),
        )
    }

    @Test
    fun `keyboard voice typing only can reach Ready without the accessibility service`() {
        assertEquals(emptyList<NextStep>(), steps(shown = ServiceShown.OFF, keyboard = true, paths = InputPaths.KEYBOARD))
        assertShown(
            StatusCard(ui("Ready"), ui("Tap the keyboard microphone key in any text field to dictate"), StatusTone.READY),
            statusCard(reading(shown = ServiceShown.OFF, keyboard = true, paths = InputPaths.KEYBOARD)),
        )
        assertShown(
            listOf(NextStep(
                NextStepKind.TURN_ON_KEYBOARD, ui("Turn on keyboard voice typing"),
                ui("In Android keyboard settings. Budgie has no in-app switch."), NextStepTarget.KEYBOARD_SETTINGS,
            )),
            steps(shown = ServiceShown.OFF, keyboard = false, paths = InputPaths.KEYBOARD),
        )
        assertShown(
            StatusCard(ui("Setup needed"), ui("Missing: keyboard voice typing."), StatusTone.ATTENTION),
            statusCard(reading(shown = ServiceShown.OFF, keyboard = false, paths = InputPaths.KEYBOARD)),
        )
        // A crashed accessibility service does not block keyboard-only setup.
        assertShown(
            StatusCard(ui("Ready"), ui("Tap the keyboard microphone key in any text field to dictate"), StatusTone.READY),
            statusCard(reading(shown = ServiceShown.NOT_RUNNING, keyboard = true, paths = InputPaths.KEYBOARD)),
        )
    }

    @Test
    fun `both paths need the floating button and keyboard voice typing`() {
        assertShown(
            listOf(
                NextStep(
                    NextStepKind.TURN_ON, ui("Turn on the floating button"),
                    ui("In the accessibility settings. Budgie needs it to insert your text."), NextStepTarget.DISCLOSURE,
                ),
                NextStep(
                    NextStepKind.TURN_ON_KEYBOARD, ui("Turn on keyboard voice typing"),
                    ui("In Android keyboard settings. Budgie has no in-app switch."), NextStepTarget.KEYBOARD_SETTINGS,
                ),
            ),
            steps(shown = ServiceShown.OFF, keyboard = false, paths = InputPaths.BOTH),
        )
        assertShown(
            StatusCard(ui("Setup needed"), ui("Missing: accessibility service, keyboard voice typing."), StatusTone.ATTENTION),
            statusCard(reading(shown = ServiceShown.OFF, keyboard = false, paths = InputPaths.BOTH)),
        )
        assertShown(
            listOf(NextStep(
                NextStepKind.TURN_ON, ui("Turn on the floating button"),
                ui("In the accessibility settings. Budgie needs it to insert your text."), NextStepTarget.DISCLOSURE,
            )),
            steps(shown = ServiceShown.OFF, keyboard = true, paths = InputPaths.BOTH),
        )
        assertShown(
            StatusCard(ui("Ready"), ui("Use the floating button or the keyboard microphone key to dictate"), StatusTone.READY),
            statusCard(reading(shown = ServiceShown.ON, keyboard = true, paths = InputPaths.BOTH)),
        )
    }

    // --- Row subtitles ---

    @Test
    fun `the microphone row`() {
        assertShown("Allowed", micRowSubtitle(granted = true, blocked = false))
        assertShown("Allowed", micRowSubtitle(granted = true, blocked = true))
        assertShown("Tap to allow", micRowSubtitle(granted = false, blocked = false))
        assertShown("Blocked: tap to allow it in app info", micRowSubtitle(granted = false, blocked = true))
    }

    @Test
    fun `the accessibility row`() {
        assertShown("On", serviceRowSubtitle(ServiceShown.ON))
        assertShown("Starting…", serviceRowSubtitle(ServiceShown.STARTING))
        assertShown(
            "On, but not running. Turn it off and on again, then check \"Keep running\" so it doesn't happen again.",
            serviceRowSubtitle(ServiceShown.NOT_RUNNING),
        )
        assertShown("Tap to turn on in settings", serviceRowSubtitle(ServiceShown.OFF))
    }

    // --- The model pick ---

    private val catalog = listOf("parakeet-110m", "moonshine", "whisper-base", "parakeet-0.6b")

    @Test
    fun `an installed selection stays`() {
        assertNull(modelToSelect("whisper-base", listOf("parakeet-110m", "whisper-base"), emptySet(), catalog))
        assertNull(modelToSelect("pushed-model", listOf("pushed-model", "moonshine"), emptySet(), catalog))
    }

    @Test
    fun `a selection that is still downloading stays`() {
        assertNull(modelToSelect("parakeet-0.6b", listOf("moonshine"), setOf("parakeet-0.6b"), catalog))
        assertNull(modelToSelect("parakeet-0.6b", emptyList(), setOf("parakeet-0.6b"), catalog))
    }

    @Test
    fun `only a catalog model's download keeps the selection`() {
        assertEquals("moonshine", modelToSelect("pushed-model", listOf("moonshine"), setOf("pushed-model"), catalog))
    }

    @Test
    fun `another download doesn't keep a missing selection`() {
        assertEquals("moonshine", modelToSelect("whisper-base", listOf("moonshine"), setOf("parakeet-0.6b"), catalog))
    }

    @Test
    fun `catalog order wins over the installed list's order`() {
        assertEquals("moonshine", modelToSelect("whisper-base", listOf("parakeet-0.6b", "pushed-model", "moonshine"), emptySet(), catalog))
        assertEquals("parakeet-0.6b", modelToSelect("whisper-base", listOf("pushed-model", "parakeet-0.6b"), emptySet(), catalog))
    }

    @Test
    fun `a pushed folder is picked when it is all there is`() {
        assertEquals("pushed-a", modelToSelect("whisper-base", listOf("pushed-a", "pushed-b"), emptySet(), catalog))
    }

    @Test
    fun `nothing installed leaves the selection`() {
        assertNull(modelToSelect("whisper-base", emptyList(), emptySet(), catalog))
        assertNull(modelToSelect("", emptyList(), emptySet(), catalog))
    }

    @Test
    fun `an empty selection gets the first installed model`() {
        assertEquals("parakeet-110m", modelToSelect("", listOf("whisper-base", "parakeet-110m"), emptySet(), catalog))
        assertEquals("pushed-a", modelToSelect("", listOf("pushed-a"), emptySet(), catalog))
        assertEquals("moonshine", modelToSelect("", listOf("moonshine"), setOf("whisper-base"), catalog))
    }

    @Test
    fun `the rows say what is in use`() {
        assertShown("Off", cleanupSummary(Prefs.CLEANUP_NEVER, ui("Everyday")))
        assertShown("Always: Everyday", cleanupSummary(Prefs.CLEANUP_ALWAYS, ui("Everyday")))
        assertShown("When you hold the button: Everyday", cleanupSummary("sometimes", ui("Everyday")))
        assertShown("The microphone isn't allowed yet", recordingSummary(false, 10))
        assertShown("No time limit", recordingSummary(true, 0))
        assertShown("Stops after 10 minutes", recordingSummary(true, 10))
        assertShown("Every app works the same", appsSummary(emptySet()))
        assertShown("2 apps have settings of their own", appsSummary(setOf("a", "b")))
        assertShown("None added", servicesSummary(FakePrefs()))
        // The custom server's key is optional, its address isn't.
        assertShown("None added", servicesSummary(FakePrefs(CloudProvider.CUSTOM.keyPref to "k")))
        assertShown(
            "${CloudProvider.OPENAI.label}, ${CloudProvider.CUSTOM.label}",
            servicesSummary(FakePrefs(CloudProvider.OPENAI.keyPref to "k", CUSTOM_BASE_URL_PREF to "https://host")),
        )
    }
}
