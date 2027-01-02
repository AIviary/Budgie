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

    private val mic = UiText(R.string.microphone_permission)
    private val accessibility = UiText(R.string.accessibility_service)
    private val localModel = UiText(R.string.a_local_model_download_one)
    private val keyboard = UiText(R.string.keyboard_voice_typing_in_list)
    private val openaiKey = UiText(R.string.named_api_key, CloudProvider.OPENAI.label)
    private val openRouterKey = UiText(R.string.named_api_key, CloudProvider.OPENROUTER.label)
    private val cleanupOpenRouterKey = UiText(R.string.for_ai_cleanup, openRouterKey)
    private val cloudProvider = UiText(R.string.cloud_provider)
    private val customAddress = UiText(R.string.custom_server_address)

    @Test
    fun `ready when nothing is missing and the service runs`() {
        assertEquals(
            StatusCard(UiText(R.string.ready), UiText(R.string.tap_the_budgie_button_in), StatusTone.READY),
            statusCard(emptyList(), ServiceShown.ON),
        )
    }

    @Test
    fun `starting is neutral, not a problem`() {
        assertEquals(
            StatusCard(UiText(R.string.starting_title), UiText(R.string.budgie_is_starting_this_takes), StatusTone.NEUTRAL),
            statusCard(emptyList(), ServiceShown.STARTING),
        )
    }

    private fun missingLine(missing: List<UiText>) =
        listOf(UiText(R.string.missing_list, missing.joined(", "))).joined(" ")

    @Test
    fun `not running uses the status line's sentence`() {
        val card = statusCard(emptyList(), ServiceShown.NOT_RUNNING)
        assertEquals(
            StatusCard(
                UiText(R.string.not_running),
                listOf(UiText(R.string.the_accessibility_service_is_on)).joined(" "),
                StatusTone.ATTENTION,
            ),
            card,
        )
        assertEquals(setupStatusLine(emptyList(), AccessibilityState.ENABLED_NOT_RUNNING), card.line)
    }

    @Test
    fun `something missing needs setup, with the status line's text`() {
        val missing = listOf(mic, accessibility)
        assertEquals(
            StatusCard(UiText(R.string.setup_needed), missingLine(missing), StatusTone.ATTENTION),
            statusCard(missing, ServiceShown.OFF),
        )
        assertEquals(setupStatusLine(missing, AccessibilityState.OFF), statusCard(missing, ServiceShown.OFF).line)
        val one = listOf(openaiKey)
        assertEquals(setupStatusLine(one, AccessibilityState.RUNNING), statusCard(one, ServiceShown.ON).line)
        assertEquals(StatusTone.ATTENTION, statusCard(one, ServiceShown.ON).tone)
    }

    @Test
    fun `something missing while not running names both`() {
        val missing = listOf(mic)
        val card = statusCard(missing, ServiceShown.NOT_RUNNING)
        assertEquals(UiText(R.string.setup_needed), card.title)
        assertEquals(
            listOf(
                UiText(R.string.missing_list, missing.joined(", ")),
                UiText(R.string.the_accessibility_service_is_on),
            ).joined(" "),
            card.line,
        )
        assertEquals(setupStatusLine(missing, AccessibilityState.ENABLED_NOT_RUNNING), card.line)
        assertEquals(StatusTone.ATTENTION, card.tone)
    }

    @Test
    fun `something missing while starting leaves out the not-running sentence`() {
        val missing = listOf(localModel)
        val card = statusCard(missing, ServiceShown.STARTING)
        assertEquals(
            StatusCard(UiText(R.string.setup_needed), missingLine(missing), StatusTone.ATTENTION),
            card,
        )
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
        assertEquals(
            statusCard(listOf(mic, cleanupOpenRouterKey), ServiceShown.STARTING),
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
        assertEquals(
            listOf(NextStep(NextStepKind.MICROPHONE, UiText(R.string.allow_the_microphone), UiText(R.string.tap_to_allow), NextStepTarget.MIC_ROW)),
            steps(mic = false),
        )
        assertEquals(
            listOf(NextStep(NextStepKind.MICROPHONE, UiText(R.string.allow_the_microphone), UiText(R.string.blocked_tap_to_allow_it), NextStepTarget.MIC_ROW)),
            steps(mic = false, blocked = true),
        )
    }

    @Test
    fun `a service that is off is turned on through the disclosure`() {
        assertEquals(
            listOf(NextStep(
                NextStepKind.TURN_ON, UiText(R.string.turn_on_the_floating_button),
                UiText(R.string.in_the_accessibility_settings_budgie), NextStepTarget.DISCLOSURE,
            )),
            steps(shown = ServiceShown.OFF),
        )
    }

    @Test
    fun `a service that is not running gets a restart and keep running`() {
        assertEquals(
            listOf(
                NextStep(
                    NextStepKind.RESTART, UiText(R.string.turn_budgie_off_and_on),
                    UiText(R.string.android_stopped_the_service_opens), NextStepTarget.DISCLOSURE,
                ),
                NextStep(
                    NextStepKind.KEEP_RUNNING, UiText(R.string.keep_budgie_running),
                    UiText(R.string.so_android_doesnt_stop_it, ui(vendor)), NextStepTarget.BACKGROUND_SCREEN,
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
        assertEquals(
            listOf(NextStep(NextStepKind.MODEL, UiText(R.string.download_a_model), UiText(R.string.pick_one_under_speech_to), NextStepTarget.MODEL_LIST)),
            steps(model = false),
        )
        assertEquals(
            listOf(NextStep(
                NextStepKind.MODEL, UiText(R.string.wait_for_the_model_download),
                UiText(R.string.a_download_is_running_see), NextStepTarget.MODEL_LIST,
            )),
            steps(model = false, downloading = true),
        )
        // An installed model is enough, whatever else downloads.
        assertEquals(emptyList<NextStep>(), steps(model = true, downloading = true))
    }

    @Test
    fun `cloud transcription needs its provider, then its key`() {
        assertEquals(
            listOf(NextStep(NextStepKind.TRANSCRIPTION, UiText(R.string.finish_cloud_transcription), UiText(R.string.missing_list, listOf(cloudProvider).joined(", ")), NextStepTarget.TRANSCRIPTION_PROVIDER)),
            steps(local = false, transcription = noProvider),
        )
        assertEquals(
            listOf(NextStep(NextStepKind.TRANSCRIPTION, UiText(R.string.finish_cloud_transcription), UiText(R.string.missing_list, listOf(openRouterKey).joined(", ")), NextStepTarget.API_KEYS)),
            steps(local = false, transcription = keyless),
        )
        assertEquals(
            listOf(NextStep(NextStepKind.TRANSCRIPTION, UiText(R.string.finish_cloud_transcription), UiText(R.string.missing_list, listOf(customAddress).joined(", ")), NextStepTarget.API_KEYS)),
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
        assertEquals(
            listOf(NextStep(
                NextStepKind.CLEANUP, UiText(R.string.finish_ai_cleanup),
                UiText(R.string.missing_cleanup_is_set_to, openRouterKey), NextStepTarget.API_KEYS,
            )),
            steps(always = true, cleanup = keyless),
        )
        assertEquals(
            listOf(NextStep(
                NextStepKind.CLEANUP, UiText(R.string.finish_ai_cleanup),
                UiText(R.string.missing_cleanup_is_set_to, cloudProvider), NextStepTarget.CLEANUP_PROVIDER,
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
            mic to NextStepKind.MICROPHONE, accessibility to NextStepKind.TURN_ON,
            keyboard to NextStepKind.TURN_ON_KEYBOARD,
            localModel to NextStepKind.MODEL,
        )
        val targets = listOf(keyed, keyless, noProvider, noAddress)
        for (micGranted in listOf(true, false)) for ((shown, state) in services) for (local in listOf(true, false))
            for (model in listOf(true, false)) for (transcription in targets) for (always in listOf(true, false))
                for (cleanup in targets) for (paths in InputPaths.entries) for (keyboardOn in listOf(true, false)) {
                    val missing = missingSetup(
                        micGranted, state, local, model, transcription, always, cleanup, keyboardOn, paths,
                    )
                    val expected = missing.map { item ->
                        kindOf[item] ?: if (item is UiText.Res && item.id == R.string.for_ai_cleanup) NextStepKind.CLEANUP else NextStepKind.TRANSCRIPTION
                    }
                    val kinds = steps(
                        micGranted, false, shown, local, model, false, transcription, always, cleanup, keyboardOn, paths,
                    ).map { it.kind }
                    val label = "mic $micGranted, $shown, local $local, model $model, $transcription, always $always, $cleanup, $paths, keyboard $keyboardOn"
                    assertEquals(label, expected, kinds - NextStepKind.RESTART - NextStepKind.KEEP_RUNNING)
                }
    }

    @Test
    fun `floating button only still needs the accessibility service`() {
        assertEquals(
            listOf(NextStep(
                NextStepKind.TURN_ON, UiText(R.string.turn_on_the_floating_button),
                UiText(R.string.in_the_accessibility_settings_budgie), NextStepTarget.DISCLOSURE,
            )),
            steps(shown = ServiceShown.OFF, keyboard = true, paths = InputPaths.FLOATING),
        )
        assertEquals(
            StatusCard(UiText(R.string.setup_needed), missingLine(listOf(accessibility)), StatusTone.ATTENTION),
            statusCard(reading(shown = ServiceShown.OFF, keyboard = true, paths = InputPaths.FLOATING)),
        )
        assertEquals(
            StatusCard(UiText(R.string.ready), UiText(R.string.tap_the_budgie_button_in), StatusTone.READY),
            statusCard(reading(paths = InputPaths.FLOATING)),
        )
    }

    @Test
    fun `keyboard voice typing only can reach Ready without the accessibility service`() {
        assertEquals(emptyList<NextStep>(), steps(shown = ServiceShown.OFF, keyboard = true, paths = InputPaths.KEYBOARD))
        assertEquals(
            StatusCard(UiText(R.string.ready), UiText(R.string.tap_the_keyboard_microphone_key), StatusTone.READY),
            statusCard(reading(shown = ServiceShown.OFF, keyboard = true, paths = InputPaths.KEYBOARD)),
        )
        assertEquals(
            listOf(NextStep(
                NextStepKind.TURN_ON_KEYBOARD, UiText(R.string.turn_on_keyboard_voice_typing),
                UiText(R.string.in_android_keyboard_settings_budgie), NextStepTarget.KEYBOARD_SETTINGS,
            )),
            steps(shown = ServiceShown.OFF, keyboard = false, paths = InputPaths.KEYBOARD),
        )
        assertEquals(
            StatusCard(UiText(R.string.setup_needed), missingLine(listOf(keyboard)), StatusTone.ATTENTION),
            statusCard(reading(shown = ServiceShown.OFF, keyboard = false, paths = InputPaths.KEYBOARD)),
        )
        // A crashed accessibility service does not block keyboard-only setup.
        assertEquals(
            StatusCard(UiText(R.string.ready), UiText(R.string.tap_the_keyboard_microphone_key), StatusTone.READY),
            statusCard(reading(shown = ServiceShown.NOT_RUNNING, keyboard = true, paths = InputPaths.KEYBOARD)),
        )
    }

    @Test
    fun `both paths need the floating button and keyboard voice typing`() {
        assertEquals(
            listOf(
                NextStep(
                    NextStepKind.TURN_ON, UiText(R.string.turn_on_the_floating_button),
                    UiText(R.string.in_the_accessibility_settings_budgie), NextStepTarget.DISCLOSURE,
                ),
                NextStep(
                    NextStepKind.TURN_ON_KEYBOARD, UiText(R.string.turn_on_keyboard_voice_typing),
                    UiText(R.string.in_android_keyboard_settings_budgie), NextStepTarget.KEYBOARD_SETTINGS,
                ),
            ),
            steps(shown = ServiceShown.OFF, keyboard = false, paths = InputPaths.BOTH),
        )
        assertEquals(
            StatusCard(
                UiText(R.string.setup_needed),
                missingLine(listOf(accessibility, keyboard)),
                StatusTone.ATTENTION,
            ),
            statusCard(reading(shown = ServiceShown.OFF, keyboard = false, paths = InputPaths.BOTH)),
        )
        assertEquals(
            listOf(NextStep(
                NextStepKind.TURN_ON, UiText(R.string.turn_on_the_floating_button),
                UiText(R.string.in_the_accessibility_settings_budgie), NextStepTarget.DISCLOSURE,
            )),
            steps(shown = ServiceShown.OFF, keyboard = true, paths = InputPaths.BOTH),
        )
        assertEquals(
            StatusCard(UiText(R.string.ready), UiText(R.string.use_the_floating_button_or), StatusTone.READY),
            statusCard(reading(shown = ServiceShown.ON, keyboard = true, paths = InputPaths.BOTH)),
        )
    }

    // --- Row subtitles ---

    @Test
    fun `the microphone row`() {
        assertEquals(UiText(R.string.allowed), micRowSubtitle(granted = true, blocked = false))
        assertEquals(UiText(R.string.allowed), micRowSubtitle(granted = true, blocked = true))
        assertEquals(UiText(R.string.tap_to_allow), micRowSubtitle(granted = false, blocked = false))
        assertEquals(UiText(R.string.blocked_tap_to_allow_it), micRowSubtitle(granted = false, blocked = true))
    }

    @Test
    fun `the accessibility row`() {
        assertEquals(UiText(R.string.on), serviceRowSubtitle(ServiceShown.ON))
        assertEquals(UiText(R.string.starting_ellipsis), serviceRowSubtitle(ServiceShown.STARTING))
        assertEquals(UiText(R.string.on_but_not_running_turn), serviceRowSubtitle(ServiceShown.NOT_RUNNING))
        assertEquals(UiText(R.string.tap_to_turn_on_in), serviceRowSubtitle(ServiceShown.OFF))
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
        val everyday = ui("Everyday")
        assertEquals(UiText(R.string.off), cleanupSummary(Prefs.CLEANUP_NEVER, everyday))
        assertEquals(UiText(R.string.always_with, everyday), cleanupSummary(Prefs.CLEANUP_ALWAYS, everyday))
        assertEquals(UiText(R.string.when_you_hold_the_button, everyday), cleanupSummary("sometimes", everyday))
        assertEquals(UiText(R.string.the_microphone_isnt_allowed_yet), recordingSummary(false, 10))
        assertEquals(UiText(R.string.no_time_limit), recordingSummary(true, 0))
        assertEquals(UiText.Plural(R.plurals.stops_after_minutes, 10), recordingSummary(true, 10))
        assertEquals(UiText(R.string.every_app_works_the_same), appsSummary(emptySet()))
        assertEquals(UiText.Plural(R.plurals.apps_with_settings, 2), appsSummary(setOf("a", "b")))
        assertEquals(UiText(R.string.none_added), servicesSummary(FakePrefs()))
        // The custom server's key is optional, its address isn't.
        assertEquals(UiText(R.string.none_added), servicesSummary(FakePrefs(CloudProvider.CUSTOM.keyPref to "k")))
        assertEquals(
            listOf(UiText.Raw(CloudProvider.OPENAI.label), UiText.Raw(CloudProvider.CUSTOM.label)).joined(", "),
            servicesSummary(FakePrefs(CloudProvider.OPENAI.keyPref to "k", CUSTOM_BASE_URL_PREF to "https://host")),
        )
    }
}
