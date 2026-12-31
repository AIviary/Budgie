package io.github.oorgalorg.budgie

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.view.isVisible
import com.google.android.material.R as MR
import io.github.oorgalorg.budgie.Prefs.cleanupMode
import io.github.oorgalorg.budgie.Prefs.cleanupModeStored

/**
 * What the main screen, the setup assistant and the screens with a status row share (docs/specs/07-main-screen-and-setup.md):
 * the service watch, the microphone asker, the model rows' listening, and one reading of the
 * setup state that both turn into the same next steps.
 */
abstract class StatusScreen protected constructor() : SettingsScreen() {

    internal val service = ServiceWatch(this)
    internal val mic = MicPermissionAsker(this) { code -> requestMicrophone(code) }

    /** The screen's model rows, if it shows any; built with the screen, before [onCreate] runs. */
    internal open val modelRows: ModelRowBinder? = null

    /**
     * The binder updates only its rows. A finished download changes the rest of the screen, and any
     * end ends "Wait for the model download", also on a screen without model rows.
     */
    private val downloadEnded: (Model, DownloadState) -> Unit = { _, state ->
        if (state == DownloadState.Done || state is DownloadState.Error || state == DownloadState.Cancelled) refresh()
    }

    override fun onCreate(state: Bundle?) {
        // Before the page is built: its microphone rows show the remembered answers.
        mic.restore(state)
        super.onCreate(state)
    }

    /** Attaches everything, then the base class refreshes. */
    override fun onResume() {
        modelRows?.resume()
        ModelDownloader.addListener(downloadEnded)
        service.attach()
        super.onResume()
    }

    override fun onPause() {
        modelRows?.pause()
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

    protected fun openDisclosure() {
        AccessibilityDisclosure.open(this) { showDialog(it, DialogTags.DISCLOSURE) }
    }

    override fun reopenDialog(tag: String, args: Bundle) {
        if (tag == DialogTags.DISCLOSURE) openDisclosure() else super.reopenDialog(tag, args)
    }

    // --- Status card, next steps and topic rows: the main screen and the assistant's last page ---

    /**
     * The badge and two lines, in theme colors by tone. One accessibility node ("title. line") and a
     * polite live region, so TalkBack announces a change, such as after the accessibility settings.
     */
    internal fun statusCardView(reading: () -> SetupReading): View {
        val badge = ImageView(this).apply {
            setImageResource(R.drawable.ic_budgie)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val heading = TextView(this).apply {
            setTextAppearance(MR.style.TextAppearance_Material3_TitleMedium)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val line = TextView(this).apply {
            setTextAppearance(MR.style.TextAppearance_Material3_BodyMedium)
            setPadding(0, dp(2), 0, 0)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val card = LinearLayout(this).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply { setMargins(dp(16), dp(8), dp(16), dp(8)) }
            addView(badge, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(16) })
            addView(vertical(0).apply {
                addView(heading)
                addView(line)
            }, LinearLayout.LayoutParams(0, LP_WRAP, 1f))
            isFocusable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        fun fill(status: StatusCard) {
            val (container, onContainer, badgeFill, onBadge) = when (status.tone) {
                StatusTone.READY -> listOf(
                    MR.attr.colorPrimaryContainer, MR.attr.colorOnPrimaryContainer,
                    androidx.appcompat.R.attr.colorPrimary, MR.attr.colorOnPrimary,
                )
                StatusTone.ATTENTION -> listOf(
                    MR.attr.colorErrorContainer, MR.attr.colorOnErrorContainer,
                    androidx.appcompat.R.attr.colorError, MR.attr.colorOnError,
                )
                StatusTone.NEUTRAL -> listOf(
                    MR.attr.colorSecondaryContainer, MR.attr.colorOnSecondaryContainer,
                    MR.attr.colorSecondary, MR.attr.colorOnSecondary,
                )
            }
            card.background = rounded(attrColor(container), 24)
            badge.background = rounded(attrColor(badgeFill), 24)
            badge.imageTintList = ColorStateList.valueOf(attrColor(onBadge))
            heading.setTextColor(attrColor(onContainer))
            line.setTextColor(attrColor(onContainer))
            heading.text = text(status.title)
            line.text = text(status.line)
            // An equal description announces nothing, so a refresh without a change stays quiet.
            card.contentDescription = "${heading.text}. ${line.text}"
        }
        fill(statusCard(reading()))
        onRefresh { fill(statusCard(reading())) }
        return card
    }

    /** The "Next steps" heading and one row per step; all hidden while nothing is left to do. */
    internal fun nextStepsView(reading: () -> SetupReading): View {
        val rows = vertical(0)
        val section = vertical(0).apply {
            addView(sectionHeader(getString(R.string.next_steps)))
            addView(rows)
        }
        var listed: List<NextStep>? = null
        fun show(steps: List<NextStep>) {
            section.isVisible = steps.isNotEmpty()
            if (steps == listed) return
            listed = steps
            rows.removeAllViews()
            for (step in steps) {
                rows.addView(reportAsButton(settingsRow(text(step.title), text(step.subtitle), icon = nextStepIcon(step.kind)) { follow(step.target) }))
            }
        }
        show(nextSteps(reading()))
        onRefresh { show(nextSteps(reading())) }
        return section
    }

    private fun nextStepIcon(kind: NextStepKind): Int = when (kind) {
        NextStepKind.MICROPHONE -> R.drawable.ic_sym_mic
        NextStepKind.TURN_ON, NextStepKind.RESTART -> R.drawable.ic_sym_accessibility_new
        NextStepKind.TURN_ON_KEYBOARD -> R.drawable.ic_sym_mic
        NextStepKind.KEEP_RUNNING -> R.drawable.ic_sym_battery_full
        NextStepKind.MODEL -> R.drawable.ic_sym_download
        NextStepKind.TRANSCRIPTION -> R.drawable.ic_sym_cloud
        NextStepKind.CLEANUP -> R.drawable.ic_sym_auto_awesome
    }

    private fun follow(target: NextStepTarget) {
        when (target) {
            NextStepTarget.MIC_ROW -> mic.tap()
            NextStepTarget.DISCLOSURE -> openDisclosure()
            NextStepTarget.KEYBOARD_SETTINGS -> openKeyboardVoiceTypingSettings()
            NextStepTarget.BACKGROUND_SCREEN -> startActivity(Intent(this, KeepRunningActivity::class.java))
            NextStepTarget.MODEL_LIST -> startActivity(Intent(this, SpeechSettingsActivity::class.java))
            NextStepTarget.TRANSCRIPTION_PROVIDER -> startActivity(Intent(this, SpeechSettingsActivity::class.java))
            NextStepTarget.CLEANUP_PROVIDER -> startActivity(Intent(this, CleanupPromptsActivity::class.java))
            NextStepTarget.API_KEYS -> startActivity(Intent(this, ApiKeysActivity::class.java))
        }
    }

    /** A topic: its row shows what is in use and opens its screen. */
    protected fun LinearLayout.addHomeRow(title: String, screen: Class<out SettingsScreen>, icon: Int, value: () -> String) {
        addView(reportAsButton(navRow(title, screen, icon, value)))
    }

    // --- Reading the setup state ---

    /** Selects an installed model when the selected one is gone and not on its way; writes nothing otherwise. */
    protected fun ensureModelSelected() {
        val pick = modelToSelect(
            prefs()[Prefs.MODEL_NAME], LocalTranscriber.availableModels(this),
            ModelDownloader.activeDownloads().keys, MODEL_CATALOG.map { it.archive },
        ) ?: return
        prefs().edit { put(Prefs.MODEL_NAME, pick) }
    }

    /** One read of everything the card, the next steps and the entry rules look at. */
    internal fun readSetup(): SetupReading {
        val prefs = prefs()
        return SetupReading(
            micGranted = mic.granted,
            micBlocked = mic.memory == MicMemory.BLOCKED,
            shown = service.shown(service.state()),
            useLocal = prefs[Prefs.USE_LOCAL],
            // Cached by PR 4: a read lists the folder, and scans the models only when it changed.
            hasLocalModel = LocalTranscriber.availableModels(this).isNotEmpty(),
            modelDownloading = ModelDownloader.activeDownloads().isNotEmpty(),
            transcription = prefs.transcriptionTarget(),
            cleanupMode = prefs.cleanupMode(),
            cleanup = prefs.postProcessingTarget(),
            vendorLabel = UiText(KeepRunningScreens.current().label),
            keyboardVoiceTypingOn = VoiceInputMethodService.isEnabled(this),
            paths = parseInputPaths(prefs[Prefs.INPUT_PATHS]),
            pathsPicked = prefs.contains(Prefs.INPUT_PATHS.key),
            cleanupAnswered = prefs.cleanupModeStored(),
            languageAnswered = prefs.contains(Prefs.LANGUAGE.key),
        )
    }
}
