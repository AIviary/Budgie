package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * More of the setup screens' rules (docs/specs/07-main-screen-and-setup.md): the entry kind of
 * a creation, the key drafts when a page is left, an unknown cleanup mode, the microphone request
 * codes, and two branches the other tests leave open.
 */
class SetupScreensTest {

    private val fromHistory = android.content.Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY
    private val download = DownloadService.ACTION_OPEN_FROM_DOWNLOAD

    @Test fun `saved state is a recreate whatever the intent says`() {
        assertEquals(EntryKind.RECREATED, entryKind(true, 0, null))
        assertEquals(EntryKind.RECREATED, entryKind(true, fromHistory, download))
    }

    @Test fun `a launcher start is fresh`() {
        assertEquals(EntryKind.FRESH, entryKind(false, 0, null))
        assertEquals(EntryKind.FRESH, entryKind(false, 0, "android.intent.action.MAIN"))
    }

    @Test fun `the tile's action creating the screen is still a fresh start`() {
        assertEquals(EntryKind.FRESH, entryKind(false, 0, SettingsTileService.ACTION_OPEN_FROM_TILE))
    }

    @Test fun `recents is from history, also for a task the notification started`() {
        assertEquals(EntryKind.FROM_HISTORY, entryKind(false, fromHistory, null))
        assertEquals(EntryKind.FROM_HISTORY, entryKind(false, fromHistory or 0x10000000, download))
    }

    @Test fun `the download notification creating the screen counts as a new intent`() {
        assertEquals(EntryKind.NEW_INTENT, entryKind(false, 0x10000000, download))
    }

    @Test fun `a first run reached from the notification resumes instead of starting over`() {
        val facts = SetupFacts(
            micGranted = true, service = AccessibilityState.OFF, useLocal = true,
            hasLocalModel = false, modelDownloading = true, transcriptionConfigured = false,
        )
        val actions = entryActions(entryKind(false, 0, download), setupDone = false, facts = facts, disclosureAsked = false)
        assertEquals(listOf(EntryAction.StartAssistant(SetupStep.ACCESSIBILITY)), actions)
    }

    @Test fun `leaving a page after a save keeps no draft of what was stored`() {
        val drafts = KeyDrafts()
        drafts.leavePage(CloudProvider.OPENAI, "sk-old", null, stored = false)
        drafts.leavePage(CloudProvider.OPENAI, "sk-new", null, stored = true)
        assertEquals("", drafts.key(CloudProvider.OPENAI))
    }

    @Test fun `a stored custom page drops its address draft too`() {
        val drafts = KeyDrafts()
        drafts.leavePage(CloudProvider.CUSTOM, "key", "https://a.example", stored = true)
        assertEquals("", drafts.key(CloudProvider.CUSTOM))
        assertNull(drafts.address())
    }

    @Test fun `leaving without a save keeps what was typed`() {
        val drafts = KeyDrafts()
        drafts.leavePage(CloudProvider.CUSTOM, "key", "https://a.example", stored = false)
        assertEquals("key", drafts.key(CloudProvider.CUSTOM))
        assertEquals("https://a.example", drafts.address())
    }

    @Test fun `a save for one provider leaves another provider's draft alone`() {
        val drafts = KeyDrafts()
        drafts.leavePage(CloudProvider.OPENROUTER, "or-key", null, stored = false)
        drafts.leavePage(CloudProvider.OPENAI, "sk", null, stored = true)
        assertEquals("or-key", drafts.key(CloudProvider.OPENROUTER))
    }

    @Test fun `next then back then a paste gives the pasted key alone`() {
        // The assistant's sequence: the cloud page is saved, left with Next, opened again with Back.
        val drafts = KeyDrafts()
        drafts.leavePage(CloudProvider.OPENAI, "A", null, stored = true)
        val fieldStartsWith = drafts.key(CloudProvider.OPENAI)
        assertEquals("B", fieldStartsWith + "B")
    }

    @Test fun `known cleanup modes stay, unknown ones read as hold`() {
        for ((mode, _) in Prefs.CLEANUP_CHOICES) assertEquals(mode, knownCleanupMode(mode))
        assertEquals(Prefs.CLEANUP_HOLD, knownCleanupMode("sometimes"))
        assertEquals(Prefs.CLEANUP_HOLD, knownCleanupMode(""))
    }

    @Test fun `microphone request codes`() {
        assertEquals(MicRequest.FROM_TAP, micRequest(SettingsScreen.REQUEST_MIC_ROW, 1))
        assertEquals(MicRequest.ON_LAUNCH, micRequest(SettingsScreen.REQUEST_MIC_ON_LAUNCH, 1))
        assertEquals(MicRequest.OTHER, micRequest(SettingsScreen.REQUEST_NOTIFICATIONS, 1))
        assertEquals(MicRequest.OTHER, micRequest(SettingsScreen.REQUEST_LOCAL_NETWORK, 0))
    }

    @Test fun `an empty answer to a microphone request is an interruption`() {
        assertEquals(MicRequest.INTERRUPTED, micRequest(SettingsScreen.REQUEST_MIC_ROW, 0))
        assertEquals(MicRequest.INTERRUPTED, micRequest(SettingsScreen.REQUEST_MIC_ON_LAUNCH, 0))
    }

    @Test fun `a card with nothing missing but the service off still asks for the service`() {
        // missingSetup always names an OFF service; the card keeps itself whole all the same.
        val card = statusCard(emptyList(), ServiceShown.OFF)
        assertEquals("Setup needed", card.title)
        assertEquals(StatusTone.ATTENTION, card.tone)
        assertEquals(setupStatusLine(listOf("accessibility service"), AccessibilityState.OFF), card.line)
    }

    @Test fun `cleanup next without a save result`() {
        // Not reached by the assistant (it saves in every mode but Never); pinned all the same.
        assertEquals(CleanupNext.STAY, cleanupNext(Prefs.CLEANUP_ALWAYS, null))
        assertEquals(CleanupNext.PROCEED_WITH_NOTE, cleanupNext(Prefs.CLEANUP_HOLD, null))
    }
}
