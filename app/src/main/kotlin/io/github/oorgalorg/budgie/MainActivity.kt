package io.github.oorgalorg.budgie

import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.view.isVisible
import com.google.android.material.R as MR
import io.github.oorgalorg.budgie.Prefs.overlayKeyboardOnly
import io.github.oorgalorg.budgie.Prefs.translationLanguages

/**
 * The main settings screen: the two input-path lines, the status card, the next steps, and one row per topic that shows what
 * is in use and opens its screen; it also runs the entry rules that start the setup assistant (docs/specs/07-main-screen-and-setup.md).
 */
class MainActivity : StatusScreen() {

    override val showsBackArrow: Boolean get() = false

    /** What the last refresh read; every row shows it. */
    private lateinit var reading: SetupReading

    /** Read once per screen. */
    private val installed: UpdateCheck.Installed by lazy { UpdateCheck.installed(this) }

    init {
        Store.attachInAppUpdates(this)
    }

    override fun buildScreen(savedInstanceState: Bundle?) {
        // Read before the page is built, so the card opens with its real text, not a placeholder.
        reading = readSetup()
        setScreen("Budgie") {
            addView(inputPathStatusView())
            addView(statusCardView())
            addView(nextStepsView())
            sections(this)
        }
        // On every creation, a rotation too: a prune cut short would leave paused rows unshown.
        modelRows.pruneThenRefresh()
        val kind = entryKind(savedInstanceState != null, intent.flags, intent.action)
        // A recreated screen looks at nothing, not even the reading.
        if (kind != EntryKind.RECREATED) followEntry(kind, reading)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        // Paused since the last refresh: what it read may be stale.
        followEntry(EntryKind.NEW_INTENT, readSetup())
    }

    /** Runs [entryActions] for this entry: the assistant, the update notice's disclosure, or the microphone. */
    private fun followEntry(kind: EntryKind, now: SetupReading) {
        val noticeTapped = intent.getBooleanExtra(UpdateNotice.EXTRA_OPEN_DISCLOSURE, false)
        val actions = entryActions(kind, prefs()[Prefs.SETUP_DONE], now, noticeTapped)
        // Handled once.
        intent.removeExtra(UpdateNotice.EXTRA_OPEN_DISCLOSURE)
        for (action in actions) {
            when (action) {
                EntryAction.MarkSetupDone -> prefs().edit { put(Prefs.SETUP_DONE, true) }
                is EntryAction.StartAssistant -> startActivity(
                    Intent(this, SetupWizardActivity::class.java).putExtra(SetupWizardActivity.EXTRA_STEP, action.step.name),
                )
                EntryAction.OpenDisclosure -> openDisclosure()
                EntryAction.AskMicrophone -> mic.askOnLaunch()
            }
        }
    }

    // --- Lifecycle ---

    override fun onResume() {
        ensureModelSelected()
        // The base class attaches the rows and the service, then refreshes.
        super.onResume()
        if (!Store.PLAY) checkForUpdates()
    }

    /** Reads the state once, then every row shows it. */
    override fun refresh() {
        reading = readSetup()
        super.refresh()
    }

    // --- Input paths, status card and next steps ---

    /** Whether each input path is on, at the top of the page. One accessibility node and a polite live region. */
    private fun inputPathStatusView(): View {
        fun line() = TextView(this).apply {
            setTextAppearance(MR.style.TextAppearance_Material3_BodyLarge)
            setTextColor(attrColor(MR.attr.colorOnSurface))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val floating = line()
        val voice = line().apply { setPadding(0, dp(4), 0, 0) }
        val area = vertical(dp(16)).apply {
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply { setMargins(dp(16), dp(8), dp(16), dp(8)) }
            background = rounded(attrColor(MR.attr.colorSurfaceBright), 24)
            addView(floating)
            addView(voice)
            isFocusable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        fun fill() {
            val status = inputPathStatus(reading.shown != ServiceShown.OFF, reading.keyboardVoiceTypingOn)
            floating.text = status.floatingButton
            voice.text = status.keyboardVoiceTyping
            area.contentDescription = "${status.floatingButton}. ${status.keyboardVoiceTyping}"
        }
        fill()
        onRefresh { fill() }
        return area
    }

    /**
     * The badge and two lines, in theme colors by tone. One accessibility node ("title. line") and a
     * polite live region, so TalkBack announces a change, such as after the accessibility settings.
     */
    private fun statusCardView(): View {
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
            heading.text = status.title
            line.text = status.line
            // An equal description announces nothing, so a refresh without a change stays quiet.
            card.contentDescription = "${status.title}. ${status.line}"
        }
        fill(statusCard(reading))
        onRefresh { fill(statusCard(reading)) }
        return card
    }

    /** The "Next steps" heading and one row per step; all hidden while nothing is left to do. */
    private fun nextStepsView(): View {
        val rows = vertical(0)
        val section = vertical(0).apply {
            addView(sectionHeader("Next steps"))
            addView(rows)
        }
        var listed: List<NextStep>? = null
        fun show(steps: List<NextStep>) {
            section.isVisible = steps.isNotEmpty()
            if (steps == listed) return
            listed = steps
            rows.removeAllViews()
            for (step in steps) {
                rows.addView(reportAsButton(settingsRow(step.title, step.subtitle, icon = nextStepIcon(step.kind)) { follow(step.target) }))
            }
        }
        show(nextSteps(reading))
        onRefresh { show(nextSteps(reading)) }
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

    // --- Sections ---

    /** Every row shows what is in use, so most questions need no second screen. */
    private fun sections(page: LinearLayout) {
        page.addView(sectionHeader("Your text"))
        page.addHomeRow("Speech to text", SpeechSettingsActivity::class.java, R.drawable.ic_sym_mic) {
            speechSummary(reading, prefs()[Prefs.MODEL_NAME])
        }
        page.addHomeRow("Cleanup", CleanupPromptsActivity::class.java, R.drawable.ic_sym_auto_awesome) {
            cleanupSummary(reading.cleanupMode, CleanupPrompts.selectedStyleAndTone(prefs()))
        }
        page.addHomeRow("Vocabulary", VocabularyActivity::class.java, R.drawable.ic_sym_spellcheck) {
            when (val count = Vocabulary.parse(prefs()[Prefs.VOCABULARY]).entries.size) {
                0 -> "Names and words to always spell your way"
                1 -> "1 word"
                else -> "$count words"
            }
        }
        page.addHomeRow("Translation", TranslationSettingsActivity::class.java, R.drawable.ic_sym_translate) {
            Translation.mainSubtitle(prefs().translationLanguages(), prefs()[Prefs.LANGUAGE], reading.cleanup.isConfigured)
        }

        page.addView(sectionHeader("Dictating"))
        page.addHomeRow("Button and hot bar", ButtonSettingsActivity::class.java, R.drawable.ic_sym_touch_app) {
            if (reading.shown != ServiceShown.ON) serviceRowSubtitle(reading.shown)
            else if (prefs().overlayKeyboardOnly()) "On, only while typing in a text field" else "On, always visible"
        }
        page.addHomeRow("Keyboard voice typing", KeyboardSettingsActivity::class.java, R.drawable.ic_sym_edit_note) {
            if (reading.keyboardVoiceTypingOn) "On" else "Off"
        }
        page.addHomeRow("Recording", RecordingSettingsActivity::class.java, R.drawable.ic_sym_timer) {
            recordingSummary(reading.micGranted, prefs()[Prefs.MAX_RECORDING_MINUTES])
        }
        page.addHomeRow("App by app", AppsActivity::class.java, R.drawable.ic_sym_tune) {
            appsSummary(AppFilter.from(prefs()).apps + HotBar.apps(prefs()).keys)
        }

        page.addView(sectionHeader("Budgie"))
        page.addHomeRow("AI services", ApiKeysActivity::class.java, R.drawable.ic_sym_key) { servicesSummary(prefs()) }
        page.addHomeRow("Battery and speed", BatterySettingsActivity::class.java, R.drawable.ic_sym_battery_full) {
            SpeedPreset.of(prefs(), Runtime.getRuntime().availableProcessors(), CpuLayout.clusters())?.title ?: SpeedPreset.OWN_MIX
        }
        page.addHomeRow("Backup and sync", PromptVocabularyActivity::class.java, R.drawable.ic_sym_link) {
            if (prefs()[Prefs.PROMPT_FILE_SYNC]) "Syncing with a folder" else "Your words, styles and prompts"
        }
        page.addHomeRow("Help and about", HelpActivity::class.java, R.drawable.ic_sym_info) {
            UpdateCheck.currentOffer(prefs(), installed)?.let { UpdateCheck.rowSubtitle(it) } ?: "Setup, updates, version ${installed.versionName}"
        }
    }

    private fun LinearLayout.addHomeRow(title: String, screen: Class<out SettingsScreen>, icon: Int, value: () -> String) {
        addView(reportAsButton(navRow(title, screen, icon, value)))
    }

    /** Fetches GitHub Releases at most once a day. A failure leaves the row as it is. */
    private fun checkForUpdates() {
        val prefs = prefs()
        if (UpdateCheck.running || !UpdateCheck.needsCheck(UpdateCheck.lastCheckMs(prefs), System.currentTimeMillis())) return
        UpdateCheck.running = true
        val appPrefs = Prefs.of(applicationContext)
        UpdateCheck.fetch { releases ->
            val now = System.currentTimeMillis()
            try {
                if (releases != null) UpdateCheck.storeSuccess(appPrefs, releases, installed, now)
                else UpdateCheck.storeFailure(appPrefs, now)
            } finally {
                // Also when storing throws: the flag would otherwise block every check until the process ends.
                Handler(Looper.getMainLooper()).post {
                    UpdateCheck.running = false
                    if (!isDestroyed) refresh()
                }
            }
        }
    }

}
