package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the status card lists before dictation works (docs/specs/02-cloud-requests.md). */
internal class SetupStatusTest {
    private val keyless = CloudTarget(CloudProvider.OPENAI, "", "whisper-1")
    private val keyed = CloudTarget(CloudProvider.OPENAI, "sk-6", "whisper-1")
    private val noProvider = CloudTarget(null, "", "")

    private val mic = UiText(R.string.microphone_permission)
    private val accessibility = UiText(R.string.accessibility_service)
    private val localModel = UiText(R.string.a_local_model_download_one)
    private val keyboard = UiText(R.string.keyboard_voice_typing_in_list)
    private val openaiKey = UiText(R.string.named_api_key, CloudProvider.OPENAI.label)
    private val cleanupOpenaiKey = UiText(R.string.for_ai_cleanup, openaiKey)
    private val cloudProvider = UiText(R.string.cloud_provider)
    private val cleanupProvider = UiText(R.string.for_ai_cleanup, cloudProvider)
    private val customAddress = UiText(R.string.custom_server_address)
    private val httpsAddress = UiText(R.string.https_address_for_the_custom)

    /** [missingSetup] with everything in place unless a parameter says otherwise. */
    private fun missing(
        audio: Boolean = true, service: AccessibilityState = AccessibilityState.RUNNING, local: Boolean = false,
        model: Boolean = false, transcription: CloudTarget = keyed, cleanup: Boolean = false, cleanupTarget: CloudTarget = keyed,
        keyboard: Boolean = false, paths: InputPaths = InputPaths.FLOATING,
    ) = missingSetup(audio, service, local, model, transcription, cleanup, cleanupTarget, keyboard, paths)

    @Test fun `nothing is missing when every step is done`() {
        assertEquals(emptyList<UiText>(), missing())
        assertEquals(emptyList<UiText>(), missing(local = true, model = true, transcription = noProvider, cleanup = true))
    }

    @Test fun `each missing step is named, in order`() {
        val localMode = missing(audio = false, service = AccessibilityState.OFF, local = true, model = false, transcription = keyless)
        assertEquals(listOf(mic, accessibility, localModel), localMode)
        val cloudMode = missing(audio = false, service = AccessibilityState.OFF, transcription = keyless, cleanup = true, cleanupTarget = keyless)
        assertEquals(listOf(mic, accessibility, openaiKey, cleanupOpenaiKey), cloudMode)
    }

    @Test fun `a service that is on but not running is not missing`() {
        assertEquals(emptyList<UiText>(), missing(service = AccessibilityState.ENABLED_NOT_RUNNING))
    }

    @Test fun `local mode doesn't need a cloud transcription target`() {
        assertEquals(emptyList<UiText>(), missing(local = true, model = true, transcription = keyless))
        assertEquals(listOf(localModel), missing(local = true, transcription = keyless))
    }

    @Test fun `each task needs the key of its own provider`() {
        val openRouter = CloudTarget(CloudProvider.OPENROUTER, "sk-or-6", "openai/gpt-4o-mini")
        assertEquals(listOf(openaiKey), missing(transcription = keyless, cleanup = true, cleanupTarget = openRouter))
        assertEquals(listOf(cleanupOpenaiKey), missing(local = true, model = true, cleanup = true, cleanupTarget = keyless))
    }

    @Test fun `a custom transcription server needs an https address`() {
        fun custom(address: String) = FakePrefs("transcription_provider" to "custom", CUSTOM_BASE_URL_PREF to address).transcriptionTarget()
        assertEquals(listOf(customAddress), missing(transcription = custom("")))
        assertEquals(listOf(customAddress), missing(transcription = custom("not an address")))
        assertEquals(emptyList<UiText>(), missing(transcription = custom("http://pc:8000")))
        assertEquals(listOf(httpsAddress), missing(transcription = custom("http://example.com:8000")))
        assertEquals(emptyList<UiText>(), missing(transcription = custom("https://pc:8000")))
    }

    @Test fun `no provider is named as such for either task`() {
        assertEquals(listOf(cloudProvider), missing(transcription = noProvider))
        assertEquals(listOf(cleanupProvider), missing(cleanup = true, cleanupTarget = noProvider))
        val restored = FakePrefs("transcription_provider" to "anthropic", "post_processing_provider" to "newer-provider", "api_key" to "sk")
        val both = missing(transcription = restored.transcriptionTarget(), cleanup = true, cleanupTarget = restored.postProcessingTarget())
        assertEquals(listOf(cloudProvider, cleanupProvider), both)
    }

    @Test fun `in hold mode a missing cleanup key or provider doesn't block setup`() {
        val noKey = FakePrefs().postProcessingTarget()
        val speech = FakePrefs("api_key" to "sk-6").transcriptionTarget()
        assertEquals(emptyList<UiText>(), missing(transcription = speech, cleanup = false, cleanupTarget = noKey))
        assertEquals(emptyList<UiText>(), missing(transcription = speech, cleanup = false, cleanupTarget = noProvider))
        assertEquals(listOf(cleanupOpenaiKey), missing(transcription = speech, cleanup = true, cleanupTarget = noKey))
    }

    @Test fun `the status line is null only when ready`() {
        assertNull(setupStatusLine(emptyList(), AccessibilityState.RUNNING))
        assertEquals(
            listOf(UiText(R.string.missing_list, listOf(mic, accessibility).joined(", "))).joined(" "),
            setupStatusLine(listOf(mic, accessibility), AccessibilityState.OFF),
        )
    }

    @Test fun `a service that is on but not running gets its own sentence`() {
        assertEquals(
            listOf(UiText(R.string.the_accessibility_service_is_on)).joined(" "),
            setupStatusLine(emptyList(), AccessibilityState.ENABLED_NOT_RUNNING),
        )
        assertEquals(
            listOf(
                UiText(R.string.missing_list, listOf(mic).joined(", ")),
                UiText(R.string.the_accessibility_service_is_on),
            ).joined(" "),
            setupStatusLine(listOf(mic), AccessibilityState.ENABLED_NOT_RUNNING),
        )
    }

    @Test fun `floating button only still lists the accessibility service`() {
        assertEquals(
            listOf(accessibility),
            missing(service = AccessibilityState.OFF, keyboard = true, paths = InputPaths.FLOATING),
        )
        assertEquals(emptyList<UiText>(), missing(service = AccessibilityState.RUNNING, paths = InputPaths.FLOATING))
    }

    @Test fun `keyboard voice typing on does not list the accessibility service when the floating button is not required`() {
        assertEquals(
            emptyList<UiText>(),
            missing(service = AccessibilityState.OFF, keyboard = true, paths = InputPaths.KEYBOARD),
        )
        assertEquals(
            listOf(keyboard),
            missing(service = AccessibilityState.OFF, keyboard = false, paths = InputPaths.KEYBOARD),
        )
    }

    @Test fun `both paths list each path that is off`() {
        assertEquals(
            listOf(accessibility, keyboard),
            missing(service = AccessibilityState.OFF, keyboard = false, paths = InputPaths.BOTH),
        )
        assertEquals(
            listOf(accessibility),
            missing(service = AccessibilityState.OFF, keyboard = true, paths = InputPaths.BOTH),
        )
        assertEquals(
            listOf(keyboard),
            missing(service = AccessibilityState.RUNNING, keyboard = false, paths = InputPaths.BOTH),
        )
        assertEquals(emptyList<UiText>(), missing(service = AccessibilityState.RUNNING, keyboard = true, paths = InputPaths.BOTH))
    }
}
