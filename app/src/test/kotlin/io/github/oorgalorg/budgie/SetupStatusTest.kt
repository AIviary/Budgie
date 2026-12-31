package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the status card lists before dictation works (docs/specs/02-cloud-requests.md). */
internal class SetupStatusTest {
    private val keyless = CloudTarget(CloudProvider.OPENAI, "", "whisper-1")
    private val keyed = CloudTarget(CloudProvider.OPENAI, "sk-6", "whisper-1")
    private val noProvider = CloudTarget(null, "", "")

    /** [missingSetup] with everything in place unless a parameter says otherwise. */
    private fun missing(
        audio: Boolean = true, service: AccessibilityState = AccessibilityState.RUNNING, local: Boolean = false,
        model: Boolean = false, transcription: CloudTarget = keyed, cleanup: Boolean = false, cleanupTarget: CloudTarget = keyed,
        keyboard: Boolean = false, paths: InputPaths = InputPaths.FLOATING,
    ) = missingSetup(audio, service, local, model, transcription, cleanup, cleanupTarget, keyboard, paths)

    @Test fun `nothing is missing when every step is done`() {
        assertEquals(emptyList<String>(), missing())
        assertEquals(emptyList<String>(), missing(local = true, model = true, transcription = noProvider, cleanup = true))
    }

    @Test fun `each missing step is named, in order`() {
        val localMode = missing(audio = false, service = AccessibilityState.OFF, local = true, model = false, transcription = keyless)
        assertShown(listOf("microphone permission", "accessibility service", "a local model (download one under Speech to text)"), localMode)
        val cloudMode = missing(audio = false, service = AccessibilityState.OFF, transcription = keyless, cleanup = true, cleanupTarget = keyless)
        assertShown(listOf("microphone permission", "accessibility service", "OpenAI API key", "OpenAI API key (for AI cleanup)"), cloudMode)
    }

    @Test fun `a service that is on but not running is not missing`() {
        assertEquals(emptyList<String>(), missing(service = AccessibilityState.ENABLED_NOT_RUNNING))
    }

    @Test fun `local mode doesn't need a cloud transcription target`() {
        assertEquals(emptyList<String>(), missing(local = true, model = true, transcription = keyless))
        assertShown(listOf("a local model (download one under Speech to text)"), missing(local = true, transcription = keyless))
    }

    @Test fun `each task needs the key of its own provider`() {
        val openRouter = CloudTarget(CloudProvider.OPENROUTER, "sk-or-6", "openai/gpt-4o-mini")
        assertShown(listOf("OpenAI API key"), missing(transcription = keyless, cleanup = true, cleanupTarget = openRouter))
        assertShown(listOf("OpenAI API key (for AI cleanup)"), missing(local = true, model = true, cleanup = true, cleanupTarget = keyless))
    }

    @Test fun `a custom transcription server needs an https address`() {
        fun custom(address: String) = FakePrefs("transcription_provider" to "custom", CUSTOM_BASE_URL_PREF to address).transcriptionTarget()
        assertShown(listOf("custom server address"), missing(transcription = custom("")))
        assertShown(listOf("custom server address"), missing(transcription = custom("not an address")))
        assertEquals(emptyList<String>(), missing(transcription = custom("http://pc:8000")))
        assertShown(listOf("https address for the custom server"), missing(transcription = custom("http://example.com:8000")))
        assertEquals(emptyList<String>(), missing(transcription = custom("https://pc:8000")))
    }

    @Test fun `no provider is named as such for either task`() {
        assertShown(listOf("cloud provider"), missing(transcription = noProvider))
        assertShown(listOf("cloud provider (for AI cleanup)"), missing(cleanup = true, cleanupTarget = noProvider))
        val restored = FakePrefs("transcription_provider" to "anthropic", "post_processing_provider" to "newer-provider", "api_key" to "sk")
        val both = missing(transcription = restored.transcriptionTarget(), cleanup = true, cleanupTarget = restored.postProcessingTarget())
        assertShown(listOf("cloud provider", "cloud provider (for AI cleanup)"), both)
    }

    @Test fun `in hold mode a missing cleanup key or provider doesn't block setup`() {
        val noKey = FakePrefs().postProcessingTarget()
        val speech = FakePrefs("api_key" to "sk-6").transcriptionTarget()
        assertEquals(emptyList<String>(), missing(transcription = speech, cleanup = false, cleanupTarget = noKey))
        assertEquals(emptyList<String>(), missing(transcription = speech, cleanup = false, cleanupTarget = noProvider))
        assertShown(listOf("OpenAI API key (for AI cleanup)"), missing(transcription = speech, cleanup = true, cleanupTarget = noKey))
    }

    @Test fun `the status line is null only when ready`() {
        assertNull(setupStatusLine(emptyList(), AccessibilityState.RUNNING))
        assertShown("Missing: microphone permission, accessibility service.",
            setupStatusLine(listOf(ui("microphone permission"), ui("accessibility service")), AccessibilityState.OFF))
    }

    @Test fun `a service that is on but not running gets its own sentence`() {
        assertShown("The accessibility service is on but not running.",
            setupStatusLine(emptyList(), AccessibilityState.ENABLED_NOT_RUNNING))
        assertShown("Missing: microphone permission. The accessibility service is on but not running.",
            setupStatusLine(listOf(ui("microphone permission")), AccessibilityState.ENABLED_NOT_RUNNING))
    }

    @Test fun `the accessibility states`() {
        assertEquals(listOf("OFF", "ENABLED_NOT_RUNNING", "RUNNING"), AccessibilityState.entries.map { it.name })
    }

    @Test fun `floating button only still lists the accessibility service`() {
        assertShown(
            listOf("accessibility service"),
            missing(service = AccessibilityState.OFF, keyboard = true, paths = InputPaths.FLOATING),
        )
        assertEquals(emptyList<String>(), missing(service = AccessibilityState.RUNNING, paths = InputPaths.FLOATING))
    }

    @Test fun `keyboard voice typing on does not list the accessibility service when the floating button is not required`() {
        assertEquals(
            emptyList<String>(),
            missing(service = AccessibilityState.OFF, keyboard = true, paths = InputPaths.KEYBOARD),
        )
        assertShown(
            listOf("keyboard voice typing"),
            missing(service = AccessibilityState.OFF, keyboard = false, paths = InputPaths.KEYBOARD),
        )
    }

    @Test fun `both paths list each path that is off`() {
        assertShown(
            listOf("accessibility service", "keyboard voice typing"),
            missing(service = AccessibilityState.OFF, keyboard = false, paths = InputPaths.BOTH),
        )
        assertShown(
            listOf("accessibility service"),
            missing(service = AccessibilityState.OFF, keyboard = true, paths = InputPaths.BOTH),
        )
        assertShown(
            listOf("keyboard voice typing"),
            missing(service = AccessibilityState.RUNNING, keyboard = false, paths = InputPaths.BOTH),
        )
        assertEquals(emptyList<String>(), missing(service = AccessibilityState.RUNNING, keyboard = true, paths = InputPaths.BOTH))
    }
}
