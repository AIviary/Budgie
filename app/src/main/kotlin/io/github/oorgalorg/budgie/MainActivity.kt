package io.github.oorgalorg.budgie

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.core.view.children
import androidx.core.view.isVisible
import androidx.core.widget.NestedScrollView
import com.google.android.material.R as MR
import com.google.android.material.appbar.AppBarLayout
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import io.github.oorgalorg.budgie.Prefs.cleanupMode
import io.github.oorgalorg.budgie.Prefs.translationLanguages

/**
 * The main settings screen: the input-path status, the status card, the next steps, transcription,
 * AI cleanup, the phone settings and the links to the other screens; it also runs the entry rules
 * that start the setup assistant (docs/specs/07-main-screen-and-setup.md).
 */
class MainActivity :
    StatusScreen() {

    override val showsBackArrow: Boolean get() = false

    override val modelRows = ModelRowBinder(
        this, RowStyle.LIST, isDeleting = { it.archive in Deletes.running }, confirmDelete = { confirmDelete(it) },
    )

    /** What the last refresh read; every row shows it. */
    private lateinit var reading: SetupReading

    // The targets a next step scrolls to.
    private lateinit var modelsHeading: View
    private lateinit var transcriptionProvider: View
    private lateinit var cleanupProvider: View

    /** Read once per screen. */
    private val installed: UpdateCheck.Installed by lazy { installedApp() }
    private val versionName: String get() = installed.versionName

    private lateinit var updatesRow: LinearLayout
    private var updateCheckRunning = false

    override fun buildScreen(savedInstanceState: Bundle?) {
        // Read before the page is built, so the card opens with its real text, not a placeholder.
        reading = readSetup()
        setScreen("Budgie") {
            addView(inputPathStatusView())
            addView(statusCardView())
            addView(nextStepsView())
            sharedSection(this)
            transcriptionSection(this)
            cleanupSection(this)
            accessibilitySection(this)
            voiceScreenSection(this)
            moreSection(this)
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
        ensureModelSelected(LocalTranscriber.availableModels(this))
        Deletes.onEnded = deleteEnded
        // The base class attaches the rows and the service, then refreshes.
        super.onResume()
        checkForUpdates()
    }

    override fun onPause() {
        if (Deletes.onEnded === deleteEnded) Deletes.onEnded = null
        super.onPause()
    }

    override fun reopenDialog(tag: String, args: Bundle) {
        if (tag == DialogTags.DISCLOSURE) openDisclosure() else super.reopenDialog(tag, args)
    }

    /** Reads the state once, then every row shows it. */
    override fun refresh() {
        reading = readSetup()
        super.refresh()
    }

    // --- Status card and next steps ---

    /**
     * The two input-path lines at the top of main settings. The field warning shows only while
     * keyboard voice typing is on. Android settings are the only enable control.
     */
    private fun inputPathStatusView(): View {
        val floating = TextView(this).apply {
            setTextAppearance(MR.style.TextAppearance_Material3_BodyLarge)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val voice = TextView(this).apply {
            setTextAppearance(MR.style.TextAppearance_Material3_BodyLarge)
            setPadding(0, dp(4), 0, 0)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val warning = TextView(this).apply {
            setTextAppearance(MR.style.TextAppearance_Material3_BodySmall)
            setPadding(0, dp(8), 0, 0)
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        val area = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply { setMargins(dp(16), dp(8), dp(16), dp(8)) }
            addView(floating)
            addView(voice)
            addView(warning)
            isFocusable = true
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
            accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
        }
        fun fill() {
            val status = inputPathStatus(
                floatingButtonOn = reading.shown != ServiceShown.OFF,
                keyboardVoiceTypingOn = VoiceInputMethodService.isEnabled(this),
            )
            floating.text = status.floatingButton
            voice.text = status.keyboardVoiceTyping
            warning.text = status.fieldWarning.orEmpty()
            warning.isVisible = status.fieldWarning != null
            val onSurface = attrColor(MR.attr.colorOnSurface)
            floating.setTextColor(onSurface)
            voice.setTextColor(onSurface)
            warning.setTextColor(attrColor(MR.attr.colorOnSurfaceVariant))
            area.background = rounded(attrColor(MR.attr.colorSurfaceBright), 24)
            area.contentDescription = listOfNotNull(status.floatingButton, status.keyboardVoiceTyping, status.fieldWarning)
                .joinToString(". ")
        }
        fill()
        onRefresh { fill() }
        return area
    }

    /** Opens Android keyboard settings. Budgie has no in-app switch for this path. */
    private fun keyboardVoiceTypingRow(): View {
        val row = reportAsButton(
            settingsRow("Keyboard voice typing", "", icon = R.drawable.ic_sym_mic) {
                openKeyboardVoiceTypingSettings()
            },
        )
        val state = row.subtitle()
        fun fill() {
            state.text = keyboardVoiceTypingRowSubtitle(VoiceInputMethodService.isEnabled(this))
            state.isVisible = true
        }
        fill()
        onRefresh { fill() }
        return row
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
            NextStepTarget.MODEL_LIST -> bringToTop(modelsHeading)
            NextStepTarget.TRANSCRIPTION_PROVIDER -> bringToTop(transcriptionProvider)
            NextStepTarget.CLEANUP_PROVIDER -> bringToTop(cleanupProvider)
            NextStepTarget.API_KEYS -> startActivity(Intent(this, ApiKeysActivity::class.java))
        }
    }

    /**
     * Scrolls [target] to the top of the visible page and moves TalkBack's focus there. The title
     * collapses first, as for a focused field: expanded, it would push the target down again. The
     * focus moves only on the user's own tap on a next step that says where it leads.
     */
    @SuppressLint("AccessibilityFocus")
    private fun bringToTop(target: View) {
        val scroll = generateSequence(target.parent) { it.parent }.filterIsInstance<NestedScrollView>().firstOrNull() ?: return
        (scroll.parent as? ViewGroup)?.children?.filterIsInstance<AppBarLayout>()?.firstOrNull()?.setExpanded(false, true)
        scroll.post {
            var offset = 0
            var view: View = target
            while (true) {
                offset += view.top
                val parent = view.parent
                if (parent === scroll) break
                view = parent as? View ?: return@post
            }
            scroll.smoothScrollTo(0, offset)
            target.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
        }
    }

    // --- Sections ---

    private fun transcriptionSection(page: LinearLayout) {
        page.addView(sectionHeader("Transcription"))
        page.addView(toggleRow(
            "Use cloud transcription", "OpenAI, OpenRouter, Gemini or your own server", R.drawable.ic_sym_cloud,
            get = { !prefs()[Prefs.USE_LOCAL] },
        ) { cloud -> prefs().edit { put(Prefs.USE_LOCAL, !cloud) } })
        page.addView(choiceRow("Your language", Prefs.LANGUAGES, R.drawable.ic_sym_language, Prefs.LANGUAGE))
        page.addView(note(LANGUAGE_NOTE))

        val cloudOnly = vertical(0)
        transcriptionProvider = providerRow(CloudTask.TRANSCRIPTION, "Transcription provider")
        cloudOnly.addView(transcriptionProvider)
        cloudOnly.addView(modelRow(CloudTask.TRANSCRIPTION, "Transcription model"))
        page.addView(cloudOnly)

        val vocabulary = reportAsButton(navRow("Vocabulary", "", VocabularyActivity::class.java, R.drawable.ic_sym_spellcheck))
        val words = vocabulary.subtitle()
        onRefresh {
            words.text = when (val count = Vocabulary.parse(prefs()[Prefs.VOCABULARY]).entries.size) {
                0 -> "Names and words to always spell your way"
                1 -> "1 word"
                else -> "$count words"
            }
            words.isVisible = true
        }
        page.addView(vocabulary)

        val localOnly = vertical(0)
        modelsHeading = sectionHeader("Local models")
        localOnly.addView(modelsHeading)
        for (model in MODEL_CATALOG) localOnly.addView(modelRowView(modelRows, model))
        localOnly.addView(note("Parakeet 110M and Moonshine understand English only."))
        page.addView(localOnly)

        onRefresh {
            cloudOnly.isVisible = !reading.useLocal
            localOnly.isVisible = reading.useLocal
        }
    }

    private fun cleanupSection(page: LinearLayout) {
        page.addView(sectionHeader("AI cleanup"))
        val holdLabel = Prefs.CLEANUP_CHOICES.first { it.first == Prefs.CLEANUP_HOLD }.second
        page.addView(choiceRow(
            "Clean up with AI", Prefs.CLEANUP_CHOICES, R.drawable.ic_sym_auto_awesome,
            current = { prefs().cleanupMode() }, onPick = { mode -> prefs().edit { put(Prefs.CLEANUP_MODE, mode) } },
            // An unknown stored mode acts as Hold.
            unknownLabel = holdLabel,
        ))
        val modeNote = note("")
        onRefresh {
            // Not inlined: a template written straight into setText draws Lint's SetTextI18n warnings.
            val explained = "A language model fixes punctuation, grammar and recognition errors. ${Prefs.cleanupHint(reading.cleanupMode)}"
            modeNote.text = explained
        }
        page.addView(modeNote)

        val translation = reportAsButton(navRow("Translation", "", TranslationSettingsActivity::class.java, R.drawable.ic_sym_translate))
        val languages = translation.subtitle()
        page.addView(translation)

        // Translation uses the cleanup provider, model and prompt too, so these stay while languages are picked.
        val aiRows = vertical(0)
        cleanupProvider = providerRow(CloudTask.POST_PROCESSING, "Cleanup and translation provider")
        aiRows.addView(cleanupProvider)
        aiRows.addView(modelRow(CloudTask.POST_PROCESSING, "Cleanup and translation model"))
        aiRows.addView(geminiThinkingRow())
        val prompt = reportAsButton(navRow("Style and tone", "", CleanupPromptsActivity::class.java, R.drawable.ic_sym_edit_note))
        val promptName = prompt.subtitle()
        aiRows.addView(prompt)
        page.addView(aiRows)
        val hotBar = reportAsButton(navRow("Hot bar", "", HotBarActivity::class.java, R.drawable.ic_sym_touch_app))
        val hotBarSummary = hotBar.subtitle()
        page.addView(hotBar)

        onRefresh {
            val picked = prefs().translationLanguages()
            languages.text = Translation.mainSubtitle(picked, prefs()[Prefs.LANGUAGE], reading.cleanup.isConfigured)
            languages.isVisible = languages.text.isNotEmpty()
            aiRows.isVisible = reading.cleanupMode != Prefs.CLEANUP_NEVER || picked.isNotEmpty()
            promptName.text = CleanupPrompts.selectedStyleAndTone(prefs())
            promptName.isVisible = true
            hotBarSummary.text = HotBar.summary(prefs())
            hotBarSummary.isVisible = true
        }
    }

    private fun sharedSection(page: LinearLayout) {
        page.addView(sectionHeader("Shared"))
        val microphone = reportAsButton(settingsRow("Microphone", "", icon = R.drawable.ic_sym_mic) { mic.tap() })
        val micState = microphone.subtitle()
        page.addView(microphone)
        onRefresh {
            micState.text = micRowSubtitle(reading.micGranted, reading.micBlocked)
            micState.isVisible = true
        }
    }

    private fun accessibilitySection(page: LinearLayout) {
        page.addView(sectionHeader("Accessibility"))
        val accessibility = reportAsButton(settingsRow("Accessibility service", "", icon = R.drawable.ic_sym_accessibility_new) { openDisclosure() })
        val serviceState = accessibility.subtitle()
        page.addView(accessibility)
        onRefresh {
            serviceState.text = serviceRowSubtitle(reading.shown)
            serviceState.isVisible = true
        }
        page.addView(reportAsButton(navRow(
            "Button & insertion", "When the floating button shows, vibration, edge glow, screen on and off",
            ButtonSettingsActivity::class.java, R.drawable.ic_sym_touch_app,
        )))
        val vendor = KeepRunningScreens.current().label
        page.addView(reportAsButton(navRow(
            "Keep running", "Background and battery settings for $vendor", KeepRunningActivity::class.java, R.drawable.ic_sym_battery_full,
        )))
    }

    private fun voiceScreenSection(page: LinearLayout) {
        page.addView(sectionHeader("Voice screen"))
        page.addView(keyboardVoiceTypingRow())
        page.addView(switchRow(
            "Keep the floating button while the keyboard is open",
            "When both paths are on, the floating button stays visible while the keyboard is open. Default on.",
            Prefs.KEEP_BUTTON_WITH_KEYBOARD, R.drawable.ic_sym_mic,
        ))
        page.addView(note(
            "A keyboard dictation uses the saved style, tone, language, and cleanup defaults. " +
                "The voice screen has no hot bar and no extra cleanup control."
        ))
    }

    private fun moreSection(page: LinearLayout) {
        page.addView(sectionHeader("More settings"))
        val links = listOf(
            navRow("Setup assistant", "Walk through the setup again", SetupWizardActivity::class.java, R.drawable.ic_sym_rocket_launch),
            navRow("API keys", "OpenAI, OpenRouter, Anthropic, Gemini and custom server", ApiKeysActivity::class.java, R.drawable.ic_sym_key),
            navRow("Advanced", "CPU threads, memory, silence trimming, microphone", AdvancedSettingsActivity::class.java, R.drawable.ic_sym_tune),
            settingsRow("About", "Budgie $versionName · started from Phone Whisper and evilknivel's fork", icon = R.drawable.ic_sym_info) { openRepo() },
        )
        for (row in links) page.addView(reportAsButton(row))
        updatesRow = reportAsButton(settingsRow("Updates", UpdateCheck.QUIET_SUBTITLE, icon = R.drawable.ic_sym_download) { openUpdate() })
        page.addView(updatesRow)
        page.addView(switchRow(
            "Include beta releases", "Also offer GitHub pre-releases", Prefs.INCLUDE_BETA_RELEASES, R.drawable.ic_sym_download,
        ))
        val updatesTitle = updatesRow.textColumn().getChildAt(0) as TextView
        val updatesSub = updatesRow.subtitle()
        onRefresh {
            val offer = currentOffer()
            updatesSub.text = UpdateCheck.rowSubtitle(offer)
            updatesSub.isVisible = true
            val highlight = offer != null
            updatesTitle.setTextColor(attrColor(if (highlight) androidx.appcompat.R.attr.colorPrimary else MR.attr.colorOnSurface))
            updatesSub.setTextColor(attrColor(if (highlight) androidx.appcompat.R.attr.colorPrimary else MR.attr.colorOnSurfaceVariant))
        }
    }

    private fun openRepo() {
        openUrl(REPO_URL)
    }

    private fun openUpdate() {
        openUrl(UpdateCheck.openUrl(currentOffer()))
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        } catch (_: ActivityNotFoundException) {
            toast("No browser installed")
        }
    }

    private fun currentOffer(): UpdateCheck.Release? {
        val releases = UpdateCheck.cachedReleases(prefs()) ?: return null
        return UpdateCheck.offer(releases, installed, prefs()[Prefs.INCLUDE_BETA_RELEASES])
    }

    /** Fetches GitHub Releases at most once a day. A failure leaves the row as it is. */
    private fun checkForUpdates() {
        val prefs = prefs()
        if (updateCheckRunning || !UpdateCheck.needsCheck(UpdateCheck.lastCheckMs(prefs), System.currentTimeMillis())) return
        updateCheckRunning = true
        val appPrefs = Prefs.of(applicationContext)
        UpdateCheck.fetch { releases ->
            val now = System.currentTimeMillis()
            if (releases != null) UpdateCheck.storeSuccess(appPrefs, releases, now)
            else UpdateCheck.storeFailure(appPrefs, now)
            Handler(Looper.getMainLooper()).post {
                updateCheckRunning = false
                if (!isDestroyed) refresh()
            }
        }
    }

    private fun installedApp(): UpdateCheck.Installed {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0)
        }
        return UpdateCheck.Installed(info.longVersionCode.toInt(), info.versionName.orEmpty())
    }

    private fun openDisclosure() {
        AccessibilityDisclosure.open(this) { showDialog(it, DialogTags.DISCLOSURE) }
    }

    // --- Models: the selection and deletes ---

    /** Selects an installed model when the selected one is gone and not on its way; writes nothing otherwise. */
    private fun ensureModelSelected(installed: List<String>) {
        val selected = prefs()[Prefs.MODEL_NAME]
        val pick = modelToSelect(selected, installed, ModelDownloader.activeDownloads().keys, catalogArchives()) ?: return
        prefs().edit { put(Prefs.MODEL_NAME, pick) }
    }

    private fun confirmDelete(model: Model) {
        val question = MaterialAlertDialogBuilder(this).apply {
            setTitle("Delete ${model.name}?")
            setMessage("Frees about ${model.sizeMb} MB. You can download it again later.")
            setPositiveButton("Delete") { _, _ -> deleteModel(model) }
            setNegativeButton("Cancel") { _, _ -> }
        }
        showDialog(question.create())
    }

    /**
     * Deletes off the main thread, where the checks that read the disk run too. Back on it, the
     * selection moves off a deleted model even when no main screen is open any more: the service
     * must not keep a deleted model selected.
     */
    private fun deleteModel(model: Model) {
        if (!Deletes.running.add(model.archive)) return
        refresh()
        val app = applicationContext
        Thread({
            val outcome = try {
                val removed = ModelDownloader.delete(app, model)
                DeleteOutcome(removed, ModelDownloader.isInstalled(app, model), LocalTranscriber.availableModels(app))
            } catch (t: Throwable) {
                // Uncaught on this thread it would end the process.
                Log.w(TAG, "Deleting ${model.archive} failed", t)
                null
            }
            Deletes.main.post { Deletes.ended(app, model, outcome) }
        }, "Budgie:delete").start()
    }

    /** The resumed screen's hand-off for [Deletes.ended]. */
    private val deleteEnded: (Model, Boolean) -> Unit = { model, removed ->
        if (!removed) toast("Couldn't delete ${model.name}")
        refresh()
    }

    /** [stillInstalled] and [installed] are read on the delete thread. */
    private class DeleteOutcome(val removed: Boolean, val stillInstalled: Boolean, val installed: List<String>)

    /**
     * Deletes outlive the screen that started them (a rotation, a closed screen): the set of
     * running ones is process-wide, so a new screen keeps their rows' taps off, and whichever
     * screen is resumed when one ends refreshes. Main thread only.
     */
    private object Deletes {
        val running = HashSet<String>()
        val main = Handler(Looper.getMainLooper())

        /** Set by the resumed main screen, cleared when it pauses. */
        var onEnded: ((Model, Boolean) -> Unit)? = null

        fun ended(app: Context, model: Model, outcome: DeleteOutcome?) {
            running.remove(model.archive)
            val prefs = Prefs.of(app)
            // A failed delete leaves the model installed, and selected.
            if (outcome != null && !outcome.stillInstalled && prefs[Prefs.MODEL_NAME] == model.archive) {
                val next = modelToSelect("", outcome.installed, ModelDownloader.activeDownloads().keys, catalogArchives())
                // One edit, so the service reacts once.
                prefs.edit { if (next == null) remove(Prefs.MODEL_NAME) else put(Prefs.MODEL_NAME, next) }
            }
            onEnded?.invoke(model, outcome?.removed == true)
        }
    }

    private companion object Texts {
        const val TAG = "Budgie"
        const val REPO_URL = "https://github.com/Oorgalorg/Budgie"
        fun catalogArchives(): List<String> = MODEL_CATALOG.map { it.archive }

        const val LANGUAGE_NOTE = "The language you speak. Used by Whisper and cloud transcription, and as the source when translating. Set it if short dictations come out in the wrong language. Parakeet always detects the language itself."
    }
}
