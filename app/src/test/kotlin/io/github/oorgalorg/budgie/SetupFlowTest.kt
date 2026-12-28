package io.github.oorgalorg.budgie

import io.github.oorgalorg.budgie.ServiceShown.NOT_RUNNING
import io.github.oorgalorg.budgie.ServiceShown.OFF
import io.github.oorgalorg.budgie.ServiceShown.ON
import io.github.oorgalorg.budgie.ServiceShown.STARTING
import io.github.oorgalorg.budgie.SetupStep.ACCESSIBILITY
import io.github.oorgalorg.budgie.SetupStep.BACKGROUND
import io.github.oorgalorg.budgie.SetupStep.CLEANUP
import io.github.oorgalorg.budgie.SetupStep.CLOUD
import io.github.oorgalorg.budgie.SetupStep.DONE
import io.github.oorgalorg.budgie.SetupStep.KEYBOARD
import io.github.oorgalorg.budgie.SetupStep.LOCAL_MODEL
import io.github.oorgalorg.budgie.SetupStep.MICROPHONE
import io.github.oorgalorg.budgie.SetupStep.MODE
import io.github.oorgalorg.budgie.SetupStep.PATHS
import io.github.oorgalorg.budgie.SetupStep.WELCOME
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The setup assistant's pure rules (docs/specs/07-main-screen-and-setup.md, D1 (b)). */
class SetupFlowTest {

    private val localSequence = listOf(WELCOME, MICROPHONE, MODE, LOCAL_MODEL, PATHS, ACCESSIBILITY, DONE)
    private val cloudSequence = listOf(WELCOME, MICROPHONE, MODE, CLOUD, PATHS, ACCESSIBILITY, DONE)
    private val localKeyboard = listOf(WELCOME, MICROPHONE, MODE, LOCAL_MODEL, PATHS, KEYBOARD, DONE)
    private val localBoth = listOf(WELCOME, MICROPHONE, MODE, LOCAL_MODEL, PATHS, ACCESSIBILITY, KEYBOARD, DONE)

    /** Everything in place, in local mode, unless an argument says otherwise. */
    private fun facts(
        mic: Boolean = true, shown: ServiceShown = ON, local: Boolean = true,
        model: Boolean = true, downloading: Boolean = false, cloudReady: Boolean = true,
        keyboard: Boolean = false, paths: InputPaths = InputPaths.FLOATING, pathsPicked: Boolean = true,
    ) = SetupReading(
        micGranted = mic, micBlocked = false, shown = shown, useLocal = local, hasLocalModel = model,
        modelDownloading = downloading,
        transcription = CloudTarget(CloudProvider.OPENAI, if (cloudReady) "sk-test" else "", "gpt-4o-mini-transcribe"),
        cleanupMode = Prefs.CLEANUP_HOLD, cleanup = CloudTarget(null, "", ""), vendorLabel = "",
        keyboardVoiceTypingOn = keyboard, paths = paths, pathsPicked = pathsPicked,
    )

    // --- Steps and navigation ---

    @Test
    fun `an unknown or absent path pick is the floating button`() {
        assertEquals(InputPaths.FLOATING, parseInputPaths(null))
        assertEquals(InputPaths.FLOATING, parseInputPaths(""))
        assertEquals(InputPaths.FLOATING, parseInputPaths("floating"))
        assertEquals(InputPaths.KEYBOARD, parseInputPaths("keyboard"))
        assertEquals(InputPaths.BOTH, parseInputPaths("both"))
        assertEquals(InputPaths.FLOATING, parseInputPaths("other"))
    }

    @Test
    fun `a missing, empty or unknown step name starts at the welcome page`() {
        for (name in listOf(null, "", "REMOVED_STEP", "welcome", " DONE")) {
            assertEquals("name <$name>", WELCOME, parseSetupStep(name))
        }
    }

    @Test
    fun `every step name gives its step back`() {
        for (step in SetupStep.entries) assertEquals(step, parseSetupStep(step.name))
    }

    @Test
    fun `the numbered sequence per mode, without the optional pages`() {
        assertEquals(localSequence, setupSteps(useLocal = true))
        assertEquals(cloudSequence, setupSteps(useLocal = false))
        assertEquals(localKeyboard, setupSteps(useLocal = true, paths = InputPaths.KEYBOARD))
        assertEquals(localBoth, setupSteps(useLocal = true, paths = InputPaths.BOTH))
        for (local in listOf(true, false)) {
            assertFalse(CLEANUP in setupSteps(local))
            assertFalse(BACKGROUND in setupSteps(local))
        }
    }

    @Test
    fun `only cleanup and keep running are optional`() {
        val optional = SetupStep.entries.filter { isOptionalStep(it) }
        assertEquals(listOf(CLEANUP, BACKGROUND), optional)
    }

    @Test
    fun `the model step and the cloud step follow the mode`() {
        assertEquals(CLOUD, resolveSetupStep(LOCAL_MODEL, useLocal = false))
        assertEquals(LOCAL_MODEL, resolveSetupStep(CLOUD, useLocal = true))
        assertEquals(LOCAL_MODEL, resolveSetupStep(LOCAL_MODEL, useLocal = true))
        assertEquals(CLOUD, resolveSetupStep(CLOUD, useLocal = false))
        val others = SetupStep.entries - LOCAL_MODEL - CLOUD - ACCESSIBILITY - KEYBOARD
        for (step in others) {
            assertEquals(step, resolveSetupStep(step, useLocal = true))
            assertEquals(step, resolveSetupStep(step, useLocal = false))
        }
        assertEquals(ACCESSIBILITY, resolveSetupStep(ACCESSIBILITY, useLocal = true))
        assertEquals(ACCESSIBILITY, resolveSetupStep(KEYBOARD, useLocal = true))
    }

    @Test
    fun `next and back walk the whole sequence in both modes`() {
        for ((local, sequence) in listOf(true to localSequence, false to cloudSequence)) {
            sequence.forEachIndexed { index, step ->
                assertEquals("next of $step", sequence.getOrNull(index + 1), nextSetupStep(step, local))
                assertEquals("back of $step", sequence.getOrNull(index - 1), previousSetupStep(step, local))
            }
        }
    }

    @Test
    fun `the ends of the sequence lead nowhere`() {
        for (local in listOf(true, false)) {
            assertNull(previousSetupStep(WELCOME, local))
            assertNull(nextSetupStep(DONE, local))
        }
    }

    @Test
    fun `a step of the other mode navigates as the matching step`() {
        assertEquals(PATHS, nextSetupStep(LOCAL_MODEL, useLocal = false))
        assertEquals(MODE, previousSetupStep(LOCAL_MODEL, useLocal = false))
        assertEquals(4, setupStepNumber(LOCAL_MODEL, useLocal = false))
        assertEquals(PATHS, nextSetupStep(CLOUD, useLocal = true))
        assertEquals(MODE, previousSetupStep(CLOUD, useLocal = true))
        assertEquals(4, setupStepNumber(CLOUD, useLocal = true))
        // From the step before or after, the mode decides which of the two comes.
        assertEquals(CLOUD, nextSetupStep(MODE, useLocal = false))
        assertEquals(PATHS, previousSetupStep(ACCESSIBILITY, useLocal = true))
    }

    @Test
    fun `the optional pages lead back to the last page both ways`() {
        for (local in listOf(true, false)) {
            for (optional in listOf(CLEANUP, BACKGROUND)) {
                assertEquals(DONE, nextSetupStep(optional, local))
                assertEquals(DONE, previousSetupStep(optional, local))
            }
        }
    }

    @Test
    fun `steps are numbered 1 to 7, optional pages not at all`() {
        for ((local, sequence) in listOf(true to localSequence, false to cloudSequence)) {
            assertEquals((1..7).toList(), sequence.map { setupStepNumber(it, local) })
            assertNull(setupStepNumber(CLEANUP, local))
            assertNull(setupStepNumber(BACKGROUND, local))
        }
        assertEquals((1..8).toList(), localBoth.map { setupStepNumber(it, useLocal = true, paths = InputPaths.BOTH) })
        assertEquals(KEYBOARD, resolveSetupStep(ACCESSIBILITY, useLocal = true, paths = InputPaths.KEYBOARD))
        assertEquals(ACCESSIBILITY, resolveSetupStep(KEYBOARD, useLocal = true, paths = InputPaths.FLOATING))
    }

    @Test
    fun `only the pages with key fields keep screenshots out`() {
        assertEquals(listOf(CLOUD, CLEANUP), SetupStep.entries.filter { securesWindow(it) })
    }

    // --- Configured, and where a restarted first run resumes ---

    @Test
    fun `configured needs the service switched on and the mode's transcription`() {
        assertTrue(isConfigured(facts()))
        assertTrue(isConfigured(facts(local = false, model = false)))
        assertFalse(isConfigured(facts(shown = OFF)))
        assertFalse(isConfigured(facts(model = false)))
        assertFalse(isConfigured(facts(local = false, cloudReady = false)))
        assertTrue(isConfigured(facts(shown = OFF, keyboard = true, paths = InputPaths.KEYBOARD)))
        assertFalse(isConfigured(facts(shown = OFF, keyboard = false, paths = InputPaths.KEYBOARD)))
        assertFalse(isConfigured(facts(shown = ON, keyboard = false, paths = InputPaths.BOTH)))
        assertTrue(isConfigured(facts(shown = ON, keyboard = true, paths = InputPaths.BOTH)))
        assertFalse(isConfigured(facts(shown = OFF, keyboard = true, paths = InputPaths.FLOATING)))
    }

    @Test
    fun `switched on but not yet running counts as configured`() {
        for (switchedOn in listOf(STARTING, NOT_RUNNING)) {
            assertTrue(isConfigured(facts(shown = switchedOn)))
            assertTrue(isConfigured(facts(shown = switchedOn, local = false, model = false)))
        }
    }

    @Test
    fun `each mode looks only at its own transcription`() {
        assertTrue(isConfigured(facts(local = true, cloudReady = false)))
        assertTrue(isConfigured(facts(local = false, model = false, cloudReady = true)))
        assertFalse(isConfigured(facts(local = true, model = false, cloudReady = true)))
        assertFalse(isConfigured(facts(local = false, model = true, cloudReady = false)))
    }

    @Test
    fun `the microphone and a running download don't make an install configured`() {
        assertTrue(isConfigured(facts(mic = false)))
        assertFalse(isConfigured(facts(model = false, downloading = true)))
    }

    @Test
    fun `a restarted first run resumes at each unfinished step`() {
        assertEquals(MICROPHONE, resumeSetupStep(facts(mic = false)))
        assertEquals(LOCAL_MODEL, resumeSetupStep(facts(model = false)))
        assertEquals(CLOUD, resumeSetupStep(facts(local = false, cloudReady = false)))
        assertEquals(ACCESSIBILITY, resumeSetupStep(facts(shown = OFF)))
        assertEquals(DONE, resumeSetupStep(facts()))
        assertEquals(DONE, resumeSetupStep(facts(local = false, model = false)))
        assertEquals(PATHS, resumeSetupStep(facts(pathsPicked = false)))
        assertEquals(KEYBOARD, resumeSetupStep(facts(shown = OFF, paths = InputPaths.KEYBOARD)))
        assertEquals(DONE, resumeSetupStep(facts(shown = OFF, keyboard = true, paths = InputPaths.KEYBOARD)))
        assertEquals(ACCESSIBILITY, resumeSetupStep(facts(shown = OFF, keyboard = true, paths = InputPaths.BOTH)))
        assertEquals(KEYBOARD, resumeSetupStep(facts(shown = ON, keyboard = false, paths = InputPaths.BOTH)))
        assertEquals(DONE, resumeSetupStep(facts(shown = ON, keyboard = true, paths = InputPaths.BOTH)))
    }

    @Test
    fun `resume takes the first unfinished step in order`() {
        val nothingDone = facts(mic = false, shown = OFF, model = false, cloudReady = false)
        assertEquals(MICROPHONE, resumeSetupStep(nothingDone))
        assertEquals(MICROPHONE, resumeSetupStep(nothingDone.copy(useLocal = false)))
        assertEquals(LOCAL_MODEL, resumeSetupStep(nothingDone.copy(micGranted = true)))
        assertEquals(CLOUD, resumeSetupStep(nothingDone.copy(micGranted = true, useLocal = false)))
        assertEquals(PATHS, resumeSetupStep(nothingDone.copy(micGranted = true, hasLocalModel = true, pathsPicked = false)))
        assertEquals(ACCESSIBILITY, resumeSetupStep(nothingDone.copy(micGranted = true, hasLocalModel = true)))
    }

    @Test
    fun `a running download doesn't stop at the model step`() {
        assertEquals(ACCESSIBILITY, resumeSetupStep(facts(model = false, downloading = true, shown = OFF)))
        assertEquals(DONE, resumeSetupStep(facts(model = false, downloading = true)))
        // In cloud mode a download doesn't stand in for the provider.
        assertEquals(CLOUD, resumeSetupStep(facts(local = false, downloading = true, cloudReady = false)))
    }

    @Test
    fun `a service that is on but not running stops at the accessibility step`() {
        assertEquals(ACCESSIBILITY, resumeSetupStep(facts(shown = STARTING)))
        assertEquals(ACCESSIBILITY, resumeSetupStep(facts(shown = NOT_RUNNING)))
    }

    // --- Entry rules ---

    private val ready = facts()
    private val notConfigured = facts(mic = false, shown = OFF, model = false)
    private val readyNoMic = facts(mic = false)

    private fun entry(kind: EntryKind, done: Boolean, now: SetupReading, notice: Boolean = false) =
        entryActions(kind, setupDone = done, now = now, disclosureAsked = notice)

    @Test
    fun `a recreated screen does nothing in any state`() {
        for (done in listOf(true, false)) {
            for (state in listOf(ready, notConfigured, readyNoMic)) {
                for (notice in listOf(true, false)) {
                    assertEquals(emptyList<EntryAction>(), entry(EntryKind.RECREATED, done, state, notice))
                }
            }
        }
    }

    @Test
    fun `an install that is already configured is marked done, then treated as done`() {
        assertEquals(listOf(EntryAction.MarkSetupDone, EntryAction.AskMicrophone), entry(EntryKind.FRESH, false, readyNoMic))
        assertEquals(listOf(EntryAction.MarkSetupDone, EntryAction.AskMicrophone), entry(EntryKind.FROM_HISTORY, false, readyNoMic))
        assertEquals(listOf(EntryAction.MarkSetupDone), entry(EntryKind.FRESH, false, ready))
        assertEquals(listOf(EntryAction.MarkSetupDone), entry(EntryKind.NEW_INTENT, false, readyNoMic))
        assertEquals(listOf(EntryAction.MarkSetupDone, EntryAction.OpenDisclosure), entry(EntryKind.FRESH, false, readyNoMic, notice = true))
        val switchedOn = facts(mic = false, shown = NOT_RUNNING)
        assertEquals(listOf(EntryAction.MarkSetupDone, EntryAction.AskMicrophone), entry(EntryKind.FRESH, false, switchedOn))
    }

    @Test
    fun `a first run starts the assistant at the welcome page`() {
        assertEquals(listOf(EntryAction.StartAssistant(WELCOME)), entry(EntryKind.FRESH, false, notConfigured))
        assertEquals(listOf(EntryAction.StartAssistant(WELCOME)), entry(EntryKind.FROM_HISTORY, false, notConfigured))
    }

    @Test
    fun `a new intent during the first run resumes at the unfinished step`() {
        assertEquals(listOf(EntryAction.StartAssistant(MICROPHONE)), entry(EntryKind.NEW_INTENT, false, notConfigured))
        val micDone = notConfigured.copy(micGranted = true)
        assertEquals(listOf(EntryAction.StartAssistant(LOCAL_MODEL)), entry(EntryKind.NEW_INTENT, false, micDone))
        val cloud = facts(local = false, model = false, cloudReady = false)
        assertEquals(listOf(EntryAction.StartAssistant(CLOUD)), entry(EntryKind.NEW_INTENT, false, cloud))
    }

    @Test
    fun `the update notice during the first run opens the accessibility step`() {
        val atAccessibility = listOf(EntryAction.StartAssistant(ACCESSIBILITY))
        assertEquals(atAccessibility, entry(EntryKind.FRESH, false, notConfigured, notice = true))
        // The notice starts the screen with NEW_TASK | CLEAR_TOP, so it can come as a new intent.
        assertEquals(atAccessibility, entry(EntryKind.NEW_INTENT, false, notConfigured, notice = true))
        val keyboardOnly = facts(mic = false, shown = OFF, model = false, paths = InputPaths.KEYBOARD)
        assertEquals(listOf(EntryAction.StartAssistant(MICROPHONE)), entry(EntryKind.FRESH, false, keyboardOnly, notice = true))
    }

    @Test
    fun `the notice's extra is ignored on a relaunch from recents`() {
        assertEquals(listOf(EntryAction.StartAssistant(WELCOME)), entry(EntryKind.FROM_HISTORY, false, notConfigured, notice = true))
        assertEquals(listOf(EntryAction.AskMicrophone), entry(EntryKind.FROM_HISTORY, true, readyNoMic, notice = true))
        assertEquals(emptyList<EntryAction>(), entry(EntryKind.FROM_HISTORY, true, ready, notice = true))
    }

    @Test
    fun `the microphone is never asked for while the assistant starts`() {
        for (kind in listOf(EntryKind.FRESH, EntryKind.FROM_HISTORY, EntryKind.NEW_INTENT)) {
            for (notice in listOf(true, false)) {
                val actions = entry(kind, false, notConfigured, notice)
                assertEquals("$kind, notice $notice", 1, actions.size)
                assertTrue("$kind, notice $notice", actions.single() is EntryAction.StartAssistant)
            }
        }
    }

    @Test
    fun `after setup the notice opens the disclosure without a microphone request`() {
        assertEquals(listOf(EntryAction.OpenDisclosure), entry(EntryKind.FRESH, true, readyNoMic, notice = true))
        assertEquals(listOf(EntryAction.OpenDisclosure), entry(EntryKind.NEW_INTENT, true, readyNoMic, notice = true))
        assertEquals(listOf(EntryAction.OpenDisclosure), entry(EntryKind.FRESH, true, ready, notice = true))
    }

    @Test
    fun `after setup an opening without the microphone asks for it`() {
        assertEquals(listOf(EntryAction.AskMicrophone), entry(EntryKind.FRESH, true, readyNoMic))
        assertEquals(listOf(EntryAction.AskMicrophone), entry(EntryKind.FROM_HISTORY, true, readyNoMic))
        assertEquals(emptyList<EntryAction>(), entry(EntryKind.FRESH, true, ready))
        // Setup done counts even when something broke later: no assistant, only the request.
        assertEquals(listOf(EntryAction.AskMicrophone), entry(EntryKind.FRESH, true, notConfigured))
    }

    @Test
    fun `after setup a new intent does nothing else`() {
        assertEquals(emptyList<EntryAction>(), entry(EntryKind.NEW_INTENT, true, readyNoMic))
        assertEquals(emptyList<EntryAction>(), entry(EntryKind.NEW_INTENT, true, notConfigured))
    }

    // --- Key drafts ---

    @Test
    fun `a typed key stays with its own provider`() {
        val drafts = KeyDrafts()
        drafts.capture(CloudProvider.OPENAI, "sk-open", null)
        assertEquals("", drafts.key(CloudProvider.OPENROUTER))
        drafts.capture(CloudProvider.OPENROUTER, "sk-or", null)
        assertEquals("sk-open", drafts.key(CloudProvider.OPENAI))
        assertEquals("sk-or", drafts.key(CloudProvider.OPENROUTER))
    }

    @Test
    fun `no draft reads as empty`() {
        val drafts = KeyDrafts()
        for (provider in CloudProvider.entries) assertEquals("", drafts.key(provider))
        assertEquals("", drafts.key(null))
        assertNull(drafts.address())
    }

    @Test
    fun `a field that isn't on the page leaves its draft`() {
        val drafts = KeyDrafts()
        drafts.capture(CloudProvider.GEMINI, "g-key", null)
        // Cleanup switched to Never: the page has no key field, then back to Hold.
        drafts.capture(CloudProvider.GEMINI, null, null)
        assertEquals("g-key", drafts.key(CloudProvider.GEMINI))
        drafts.capture(CloudProvider.CUSTOM, "c-key", "https://pc.example/v1")
        drafts.capture(CloudProvider.CUSTOM, null, null)
        assertEquals("c-key", drafts.key(CloudProvider.CUSTOM))
        assertEquals("https://pc.example/v1", drafts.address())
    }

    @Test
    fun `an erased field replaces the earlier draft`() {
        val drafts = KeyDrafts()
        drafts.capture(CloudProvider.CUSTOM, "c-key", "https://pc.example/v1")
        drafts.capture(CloudProvider.CUSTOM, "", "")
        assertEquals("", drafts.key(CloudProvider.CUSTOM))
        assertEquals("", drafts.address())
    }

    @Test
    fun `a captured address comes back`() {
        val drafts = KeyDrafts()
        drafts.capture(CloudProvider.CUSTOM, "", "https://api.groq.com/openai/v1")
        assertEquals("https://api.groq.com/openai/v1", drafts.address())
    }

    @Test
    fun `clearing empties only that provider's draft`() {
        val drafts = KeyDrafts()
        drafts.capture(CloudProvider.OPENAI, "sk-open", null)
        drafts.capture(CloudProvider.ANTHROPIC, "sk-ant", null)
        drafts.capture(CloudProvider.CUSTOM, "c-key", "https://pc.example/v1")
        drafts.clear(CloudProvider.OPENAI)
        assertEquals("", drafts.key(CloudProvider.OPENAI))
        assertEquals("sk-ant", drafts.key(CloudProvider.ANTHROPIC))
        assertEquals("c-key", drafts.key(CloudProvider.CUSTOM))
        assertEquals("https://pc.example/v1", drafts.address())
        // The custom server's address was saved with its key.
        drafts.clear(CloudProvider.CUSTOM)
        assertEquals("", drafts.key(CloudProvider.CUSTOM))
        assertNull(drafts.address())
        assertEquals("sk-ant", drafts.key(CloudProvider.ANTHROPIC))
    }

    @Test
    fun `a mode change or Back keeps the key for the same provider`() {
        val drafts = KeyDrafts()
        // A cleanup mode pick: captured, then the page is rebuilt for the same provider.
        drafts.capture(CloudProvider.OPENROUTER, "sk-or", null)
        assertEquals("sk-or", drafts.key(CloudProvider.OPENROUTER))
        // Back from the cloud page, then Next: the page is built again for the same provider.
        drafts.capture(CloudProvider.OPENROUTER, "sk-or-2", null)
        assertEquals("sk-or-2", drafts.key(CloudProvider.OPENROUTER))
    }

    @Test
    fun `without a provider nothing is kept`() {
        val drafts = KeyDrafts()
        drafts.capture(null, "typed before picking", null)
        assertEquals("", drafts.key(null))
        for (provider in CloudProvider.entries) assertEquals("", drafts.key(provider))
        drafts.clear(null)
    }

    // --- The cleanup page ---

    @Test
    fun `a stored cleanup provider is what the page shows`() {
        for (local in listOf(true, false)) {
            assertEquals(CloudProvider.ANTHROPIC, proposedCleanupProvider(CloudProvider.ANTHROPIC, true, local, CloudProvider.OPENROUTER))
            assertEquals(CloudProvider.OPENAI, proposedCleanupProvider(CloudProvider.OPENAI, true, local, CloudProvider.GEMINI))
            // An unknown stored value: nothing checked.
            assertNull(proposedCleanupProvider(null, true, local, CloudProvider.GEMINI))
        }
        for (mode in listOf(Prefs.CLEANUP_HOLD, Prefs.CLEANUP_ALWAYS, Prefs.CLEANUP_NEVER)) {
            assertFalse(writesProposal(prefSet = true, mode = mode, proposal = CloudProvider.ANTHROPIC))
            assertFalse(writesProposal(prefSet = true, mode = mode, proposal = null))
        }
    }

    @Test
    fun `online with no cleanup provider stored proposes the transcription provider`() {
        for (provider in CloudTask.TRANSCRIPTION.providers) {
            assertEquals(provider, proposedCleanupProvider(null, prefSet = false, useLocal = false, transcription = provider))
        }
        assertTrue(writesProposal(prefSet = false, mode = Prefs.CLEANUP_HOLD, proposal = CloudProvider.OPENROUTER))
        assertTrue(writesProposal(prefSet = false, mode = Prefs.CLEANUP_ALWAYS, proposal = CloudProvider.GEMINI))
        assertTrue(writesProposal(prefSet = false, mode = Prefs.CLEANUP_HOLD, proposal = CloudProvider.CUSTOM))
        // The default needs no write: an unset pref already means OpenAI.
        assertFalse(writesProposal(prefSet = false, mode = Prefs.CLEANUP_HOLD, proposal = CloudProvider.OPENAI))
    }

    @Test
    fun `offline or without a transcription provider the default is proposed`() {
        assertEquals(CloudProvider.OPENAI, proposedCleanupProvider(null, prefSet = false, useLocal = true, transcription = CloudProvider.GEMINI))
        assertEquals(CloudProvider.OPENAI, proposedCleanupProvider(null, prefSet = false, useLocal = false, transcription = null))
        assertFalse(writesProposal(prefSet = false, mode = Prefs.CLEANUP_HOLD, proposal = CloudProvider.OPENAI))
    }

    @Test
    fun `cleanup set to Never writes no proposal`() {
        for (provider in CloudProvider.entries) {
            assertFalse(writesProposal(prefSet = false, mode = Prefs.CLEANUP_NEVER, proposal = provider))
        }
    }

    @Test
    fun `Done writes the provider picked on the page, else the proposal when it is due`() {
        // A pick is written whatever the pref held, the default included.
        assertEquals(CloudProvider.ANTHROPIC, cleanupProviderOnDone(Prefs.CLEANUP_HOLD, CloudProvider.ANTHROPIC, prefSet = true, proposal = CloudProvider.OPENAI))
        assertEquals(CloudProvider.OPENAI, cleanupProviderOnDone(Prefs.CLEANUP_ALWAYS, CloudProvider.OPENAI, prefSet = false, proposal = CloudProvider.GEMINI))
        // No pick: the proposal, only when writesProposal says so.
        assertEquals(CloudProvider.GEMINI, cleanupProviderOnDone(Prefs.CLEANUP_HOLD, null, prefSet = false, proposal = CloudProvider.GEMINI))
        assertNull(cleanupProviderOnDone(Prefs.CLEANUP_HOLD, null, prefSet = false, proposal = CloudProvider.OPENAI))
        assertNull(cleanupProviderOnDone(Prefs.CLEANUP_ALWAYS, null, prefSet = true, proposal = CloudProvider.GEMINI))
        assertNull(cleanupProviderOnDone(Prefs.CLEANUP_HOLD, null, prefSet = true, proposal = null))
    }

    @Test
    fun `Done with Never writes no provider, not even a picked one`() {
        assertNull(cleanupProviderOnDone(Prefs.CLEANUP_NEVER, CloudProvider.ANTHROPIC, prefSet = true, proposal = CloudProvider.ANTHROPIC))
        assertNull(cleanupProviderOnDone(Prefs.CLEANUP_NEVER, null, prefSet = false, proposal = CloudProvider.GEMINI))
    }

    @Test
    fun `Never goes on without saving`() {
        for (saved in listOf(null, CloudSave.SAVED, CloudSave.INCOMPLETE, CloudSave.REFUSED)) {
            assertEquals("$saved", CleanupNext.PROCEED, cleanupNext(Prefs.CLEANUP_NEVER, saved))
        }
    }

    @Test
    fun `Always goes on only once the provider is ready`() {
        assertEquals(CleanupNext.PROCEED, cleanupNext(Prefs.CLEANUP_ALWAYS, CloudSave.SAVED))
        assertEquals(CleanupNext.STAY, cleanupNext(Prefs.CLEANUP_ALWAYS, CloudSave.INCOMPLETE))
        assertEquals(CleanupNext.STAY, cleanupNext(Prefs.CLEANUP_ALWAYS, CloudSave.REFUSED))
    }

    @Test
    fun `Hold goes on without a key, with a note, but not past a refused address`() {
        for (mode in listOf(Prefs.CLEANUP_HOLD, "turbo", "")) {
            assertEquals(mode, CleanupNext.PROCEED, cleanupNext(mode, CloudSave.SAVED))
            assertEquals(mode, CleanupNext.PROCEED_WITH_NOTE, cleanupNext(mode, CloudSave.INCOMPLETE))
            assertEquals(mode, CleanupNext.STAY, cleanupNext(mode, CloudSave.REFUSED))
        }
    }

    // --- The last page ---

    private val howTo = "Open any app and tap into a text field. The Budgie button appears next to the keyboard. Tap it, speak, and tap again to stop."
    private val orange = "Orange button: something went wrong. Tap it to retry, or tap the ✕ next to it to discard."
    private val notSetUp = " AI cleanup isn't set up yet, so dictations are inserted as recognized until you set it up below."
    private val again = "You can run this assistant again from the settings."

    @Test
    fun `the last page's title says whether anything is left`() {
        assertEquals("All set", doneTitle(emptyList()))
        assertEquals("Almost done", doneTitle(listOf("Turn on the floating button")))
        assertEquals("Almost done", doneTitle(listOf("Allow the microphone", "Turn on the floating button")))
    }

    @Test
    fun `the last page follows the cleanup mode`() {
        for (mode in listOf(Prefs.CLEANUP_HOLD, Prefs.CLEANUP_ALWAYS, Prefs.CLEANUP_NEVER)) {
            val expected = listOf(howTo, Prefs.cleanupHint(mode), orange, again).joinToString("\n\n")
            assertEquals(mode, expected, donePageText(mode, cleanupReady = true, toDo = emptyList()))
        }
    }

    @Test
    fun `the last page says when cleanup isn't set up`() {
        for (mode in listOf(Prefs.CLEANUP_HOLD, Prefs.CLEANUP_ALWAYS)) {
            val expected = listOf(howTo, Prefs.cleanupHint(mode) + notSetUp, orange, again).joinToString("\n\n")
            assertEquals(mode, expected, donePageText(mode, cleanupReady = false, toDo = emptyList()))
        }
        // Never needs no provider.
        val never = listOf(howTo, Prefs.cleanupHint(Prefs.CLEANUP_NEVER), orange, again).joinToString("\n\n")
        assertEquals(never, donePageText(Prefs.CLEANUP_NEVER, cleanupReady = false, toDo = emptyList()))
    }

    @Test
    fun `the last page lists what is still to do`() {
        val hold = Prefs.cleanupHint(Prefs.CLEANUP_HOLD)
        assertEquals(
            listOf(howTo, hold, orange, "Still to do:\n• Turn on the floating button").joinToString("\n\n"),
            donePageText(Prefs.CLEANUP_HOLD, cleanupReady = true, toDo = listOf("Turn on the floating button")),
        )
        assertEquals(
            listOf(howTo, hold, orange, "Still to do:\n• Allow the microphone\n• Wait for the model download").joinToString("\n\n"),
            donePageText(Prefs.CLEANUP_HOLD, cleanupReady = true, toDo = listOf("Allow the microphone", "Wait for the model download")),
        )
    }

    @Test
    fun `the cleanup row's summary`() {
        assertEquals("Never", cleanupSummary(Prefs.CLEANUP_NEVER, "OpenAI", configured = true))
        assertEquals("Never", cleanupSummary(Prefs.CLEANUP_NEVER, null, configured = false))
        assertEquals("Only when I hold the button · Claude (Anthropic)", cleanupSummary(Prefs.CLEANUP_HOLD, "Claude (Anthropic)", configured = true))
        assertEquals("Only when I hold the button · not set up yet", cleanupSummary(Prefs.CLEANUP_HOLD, "OpenAI", configured = false))
        assertEquals("Always · OpenRouter", cleanupSummary(Prefs.CLEANUP_ALWAYS, "OpenRouter", configured = true))
        assertEquals("Always · not set up yet", cleanupSummary(Prefs.CLEANUP_ALWAYS, "OpenRouter", configured = false))
        // A mode this version doesn't know reads as Hold's.
        assertEquals("Only when I hold the button · not set up yet", cleanupSummary("turbo", "OpenAI", configured = false))
    }

    @Test
    fun `the keep running row's summary`() {
        assertEquals("Recommended for Samsung (One UI)", keepRunningSummary("Samsung (One UI)", makerHasOwnSettings = true))
        assertEquals("Battery settings for this phone", keepRunningSummary("this phone", makerHasOwnSettings = false))
    }

    // --- The accessibility step ---

    @Test
    fun `restricted settings exist only from Android 13`() {
        for (sdk in 30..32) {
            for (shown in ServiceShown.entries) assertFalse("$sdk $shown", showsRestrictedSettings(sdk, shown, play = false))
        }
        for (sdk in listOf(33, 34, 37)) {
            assertTrue(showsRestrictedSettings(sdk, ServiceShown.OFF, play = false))
            assertTrue(showsRestrictedSettings(sdk, ServiceShown.NOT_RUNNING, play = false))
            assertFalse(showsRestrictedSettings(sdk, ServiceShown.ON, play = false))
            assertFalse(showsRestrictedSettings(sdk, ServiceShown.STARTING, play = false))
        }
    }

    @Test
    fun `a Play build never shows restricted settings`() {
        for (sdk in 30..37) {
            for (shown in ServiceShown.entries) assertFalse("$sdk $shown", showsRestrictedSettings(sdk, shown, play = true))
        }
    }

    @Test
    fun `the turn-on row is numbered only after the restricted-settings row`() {
        assertEquals("2. Turn on Budgie", turnOnTitle(restrictedShown = true))
        assertEquals("Turn on Budgie", turnOnTitle(restrictedShown = false))
    }

    @Test
    fun `the assistant's service subtitle follows the service`() {
        assertEquals("On", assistantServiceSubtitle(ServiceShown.ON))
        assertEquals("Starting…", assistantServiceSubtitle(ServiceShown.STARTING))
        assertEquals(
            "On, but not running. Turn it off and on again in the accessibility settings.",
            assistantServiceSubtitle(ServiceShown.NOT_RUNNING),
        )
        assertEquals(
            "Opens the accessibility settings: find \"Budgie\" under installed apps and turn it on",
            assistantServiceSubtitle(ServiceShown.OFF),
        )
    }

    // --- Kept from today ---

    @Test
    fun `the recommended models are in the catalog and differ by language`() {
        val offered = MODEL_CATALOG.filter { !it.legacy }.map { it.name }
        assertEquals("Parakeet 110M", recommendedModelName("en"))
        assertEquals("Parakeet 0.6B", recommendedModelName("de"))
        for (language in listOf("en", "de", "fr", "")) assertTrue(language, recommendedModelName(language) in offered)
        assertNotEquals(recommendedModelName("en"), recommendedModelName("de"))
    }

    @Test
    fun `the download size range spans the offered models`() {
        val sizes = MODEL_CATALOG.filter { !it.legacy }.map { it.sizeMb }
        assertEquals("${sizes.min()}–${sizes.max()}", downloadSizeRangeMb())
    }

    @Test
    fun `a cloud save writes only for a typed key, a removed key or a changed address`() {
        assertFalse(cloudSaveWrites("", false, null, ""))
        assertFalse(cloudSaveWrites("", false, "https://host/v1", "https://host/v1"))
        assertTrue(cloudSaveWrites("key", false, null, ""))
        assertTrue(cloudSaveWrites("", true, "https://host/v1", "https://host/v1"))
        assertTrue(cloudSaveWrites("", false, "", "https://host/v1"))
    }
}
