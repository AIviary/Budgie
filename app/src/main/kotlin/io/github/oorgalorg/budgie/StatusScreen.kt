package io.github.oorgalorg.budgie

import android.os.Bundle
import android.widget.LinearLayout
import io.github.oorgalorg.budgie.Prefs.cleanupMode

/**
 * What the main screen and the setup assistant share (docs/specs/07-main-screen-and-setup.md):
 * the service watch, the microphone asker, the model rows' listening, and one reading of the
 * setup state that both turn into the same next steps.
 */
abstract class StatusScreen protected constructor() : SettingsScreen() {

    internal val service = ServiceWatch(this)
    internal val mic = MicPermissionAsker(this) { code -> requestMicrophone(code) }

    /** The screen's model rows; built with the screen, before [onCreate] runs. */
    internal abstract val modelRows: ModelRowBinder

    /**
     * PR 4's binder refreshes the screen only when a download is done. A failed or cancelled one
     * ends "Wait for the model download" too, on both screens.
     */
    private val downloadEnded: (Model, DownloadState) -> Unit = { _, state ->
        if (state is DownloadState.Error || state == DownloadState.Cancelled) refresh()
    }

    override fun onCreate(state: Bundle?) {
        // Before the page is built: its microphone rows show the remembered answers.
        mic.restore(state)
        super.onCreate(state)
    }

    /** Attaches everything, then the base class refreshes. */
    override fun onResume() {
        modelRows.resume()
        ModelDownloader.addListener(downloadEnded)
        service.attach()
        super.onResume()
    }

    override fun onPause() {
        modelRows.pause()
        ModelDownloader.removeListener(downloadEnded)
        service.detach()
        super.onPause()
    }

    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        mic.save(state)
    }

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (mic.onResult(requestCode, grantResults)) refresh()
    }

    /** One read of everything the card, the next steps and the entry rules look at. */
    internal fun readSetup(installed: List<String>): SetupReading {
        val state = service.state()
        val prefs = prefs()
        return SetupReading(
            micGranted = mic.granted,
            service = state,
            shown = service.shown(state),
            useLocal = prefs[Prefs.USE_LOCAL],
            cleanupMode = prefs.cleanupMode(),
            transcription = prefs.transcriptionTarget(),
            cleanup = prefs.postProcessingTarget(),
            installed = installed,
            downloading = ModelDownloader.activeDownloads().isNotEmpty(),
        )
    }

    /** Rows that open or do something read to TalkBack as buttons. */
    internal fun pressable(row: LinearLayout): LinearLayout = row.also { reportAsButton(it) }

    /** The main screen's next steps; the assistant's last page lists their titles. */
    internal fun nextStepsFor(now: SetupReading): List<NextStep> = nextSteps(
        micGranted = now.micGranted, micBlocked = mic.memory.blocked, shown = now.shown, useLocal = now.useLocal,
        hasLocalModel = now.installed.isNotEmpty(), modelDownloading = now.downloading,
        transcription = now.transcription, cleanupAlways = now.cleanupAlways, cleanup = now.cleanup,
        vendorLabel = KeepRunningScreens.current().label,
    )
}

/** What [StatusScreen.readSetup] read. */
internal class SetupReading(
    val micGranted: Boolean,
    val service: AccessibilityState,
    val shown: ServiceShown,
    val useLocal: Boolean,
    val cleanupMode: String,
    val transcription: CloudTarget,
    val cleanup: CloudTarget,
    val installed: List<String>,
    val downloading: Boolean,
) {
    val cleanupAlways: Boolean get() = cleanupMode == Prefs.CLEANUP_ALWAYS

    /** What the entry rules and the resume step look at. */
    fun facts(): SetupFacts = SetupFacts(
        micGranted = micGranted, service = service, useLocal = useLocal, hasLocalModel = installed.isNotEmpty(),
        modelDownloading = downloading, transcriptionConfigured = transcription.isConfigured,
    )

    fun card(): StatusCard = statusCard(
        missingSetup(micGranted, service, useLocal, installed.isNotEmpty(), transcription, cleanupAlways, cleanup), shown,
    )
}
