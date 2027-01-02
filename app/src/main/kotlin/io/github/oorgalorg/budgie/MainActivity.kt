package io.github.oorgalorg.budgie

import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.edit
import com.google.android.material.R as MR
import io.github.oorgalorg.budgie.Prefs.overlayKeyboardOnly
import io.github.oorgalorg.budgie.Prefs.translationLanguages

/**
 * The main settings screen: the two input-path lines, the status card, the next steps, and one row per topic that shows what
 * is in use and opens its screen; it also runs the entry rules that start the setup assistant (docs/specs/07-main-screen-and-setup.md).
 */
class MainActivity : StatusScreen() {

    override val showsBackArrow: Boolean get() = false

    override val modelRows = ModelRowBinder(this, RowStyle.SETUP)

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
            addView(statusCardView { reading })
            addView(nextStepsView { reading })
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

    // --- Input paths ---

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
            floating.text = getString(status.floatingButton)
            voice.text = getString(status.keyboardVoiceTyping)
            area.contentDescription = "${floating.text}. ${voice.text}"
        }
        fill()
        onRefresh { fill() }
        return area
    }

    // --- Sections ---

    /** Every row shows what is in use, so most questions need no second screen. */
    private fun sections(page: LinearLayout) {
        page.addView(sectionHeader(getString(R.string.your_text)))
        page.addHomeRow(getString(R.string.speech_to_text), SpeechSettingsActivity::class.java, R.drawable.ic_sym_mic) {
            text(speechSummary(reading, prefs()[Prefs.MODEL_NAME]))
        }
        page.addHomeRow(getString(R.string.cleanup), CleanupPromptsActivity::class.java, R.drawable.ic_sym_auto_awesome) {
            text(cleanupSummary(reading.cleanupMode, CleanupPrompts.selectedStyleAndTone(prefs())))
        }
        page.addHomeRow(getString(R.string.vocabulary), VocabularyActivity::class.java, R.drawable.ic_sym_spellcheck) {
            when (val count = Vocabulary.parse(prefs()[Prefs.VOCABULARY]).entries.size) {
                0 -> getString(R.string.names_and_words_to_always)
                else -> resources.getQuantityString(R.plurals.words, count, count)
            }
        }
        page.addHomeRow(getString(R.string.translation), TranslationSettingsActivity::class.java, R.drawable.ic_sym_translate) {
            text(Translation.mainSubtitle(prefs().translationLanguages(), prefs()[Prefs.LANGUAGE], reading.cleanup.isConfigured))
        }

        page.addView(sectionHeader(getString(R.string.dictating)))
        page.addHomeRow(getString(R.string.button_and_hot_bar), ButtonSettingsActivity::class.java, R.drawable.ic_sym_touch_app) {
            if (reading.shown != ServiceShown.ON) text(serviceRowSubtitle(reading.shown))
            else if (prefs().overlayKeyboardOnly()) getString(R.string.on_only_while_typing_in) else getString(R.string.on_always_visible)
        }
        page.addHomeRow(getString(R.string.keyboard_voice_typing), KeyboardSettingsActivity::class.java, R.drawable.ic_sym_edit_note) {
            if (reading.keyboardVoiceTypingOn) getString(R.string.on) else getString(R.string.off)
        }
        page.addHomeRow(getString(R.string.recording), RecordingSettingsActivity::class.java, R.drawable.ic_sym_timer) {
            text(recordingSummary(reading.micGranted, prefs()[Prefs.MAX_RECORDING_MINUTES]))
        }
        page.addHomeRow(getString(R.string.app_by_app), AppsActivity::class.java, R.drawable.ic_sym_tune) {
            text(appsSummary(AppFilter.from(prefs()).apps + HotBar.apps(prefs()).keys))
        }

        page.addView(sectionHeader("Budgie"))
        Store.row?.let { row -> page.addHomeRow(getString(row.title), row.screen, R.drawable.ic_sym_download) { getString(row.subtitle) } }
        page.addHomeRow(getString(R.string.ai_services), ApiKeysActivity::class.java, R.drawable.ic_sym_key) { text(servicesSummary(prefs())) }
        page.addHomeRow(getString(R.string.battery_and_speed), BatterySettingsActivity::class.java, R.drawable.ic_sym_battery_full) {
            getString(SpeedPreset.of(prefs(), Runtime.getRuntime().availableProcessors(), CpuLayout.clusters())?.title ?: SpeedPreset.OWN_MIX)
        }
        page.addHomeRow(getString(R.string.backup_and_sync), PromptVocabularyActivity::class.java, R.drawable.ic_sym_link) {
            if (prefs()[Prefs.PROMPT_FILE_SYNC]) getString(R.string.syncing_with_a_folder) else getString(R.string.your_words_styles_and_prompts)
        }
        page.addHomeRow(getString(R.string.help_and_about), HelpActivity::class.java, R.drawable.ic_sym_info) {
            UpdateCheck.currentOffer(prefs(), installed)?.let { text(UpdateCheck.rowSubtitle(it)) } ?: getString(R.string.setup_updates_version, installed.versionName)
        }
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
