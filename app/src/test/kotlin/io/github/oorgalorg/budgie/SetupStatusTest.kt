package io.github.oorgalorg.budgie

import org.junit.Assert.*
import org.junit.Test

class SetupStatusTest {
    private val openAi = CloudTarget(CloudProvider.OPENAI, "", "gpt-4o-mini-transcribe")
    private val openRouterWithKey = CloudTarget(CloudProvider.OPENROUTER, "sk-or", "openai/gpt-4o-mini")

    @Test fun `ready when local model and service are there`() {
        assertEquals(emptyList<String>(), missingSetup(true, AccessibilityState.RUNNING, true, true, openAi, false, openAi))
    }

    @Test fun `names each missing step`() {
        assertEquals(
            listOf("microphone permission", "accessibility service", "a local model (download one below)"),
            missingSetup(false, AccessibilityState.OFF, true, false, openAi, false, openAi)
        )
    }

    @Test fun `a service that is on but not running is not listed as missing`() {
        assertEquals(
            emptyList<String>(),
            missingSetup(true, AccessibilityState.ENABLED_NOT_RUNNING, true, true, openAi, false, openAi)
        )
    }

    @Test fun `the status line is null only when ready`() {
        assertNull(setupStatusLine(emptyList(), AccessibilityState.RUNNING))
        assertEquals("Missing: microphone permission, accessibility service",
            setupStatusLine(listOf("microphone permission", "accessibility service"), AccessibilityState.OFF))
    }

    @Test fun `a service that is on but not running gets its own sentence`() {
        assertEquals("The accessibility service is on but not running",
            setupStatusLine(emptyList(), AccessibilityState.ENABLED_NOT_RUNNING))
        assertEquals("Missing: microphone permission. The accessibility service is on but not running.",
            setupStatusLine(listOf("microphone permission"), AccessibilityState.ENABLED_NOT_RUNNING))
    }

    @Test fun `cloud and cleanup need the key of their provider`() {
        assertEquals(
            listOf("OpenAI API key"),
            missingSetup(true, AccessibilityState.RUNNING, false, false, openAi, true, openRouterWithKey)
        )
        assertEquals(
            listOf("OpenAI API key for cleanup"),
            missingSetup(true, AccessibilityState.RUNNING, true, true, openAi, true, openAi)
        )
    }

    @Test fun `hold mode without a key does not block setup, always mode does`() {
        val noKey = FakePrefs().postProcessingTarget()
        val target = FakePrefs("api_key" to "k").transcriptionTarget()
        assertEquals(emptyList<String>(), missingSetup(true, AccessibilityState.RUNNING, false, false, target, false, noKey))
        assertEquals(listOf("OpenAI API key for cleanup"), missingSetup(true, AccessibilityState.RUNNING, false, false, target, true, noKey))
    }
}
