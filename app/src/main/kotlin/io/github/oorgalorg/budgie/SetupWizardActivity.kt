package io.github.oorgalorg.budgie

import android.os.Build
import android.os.Bundle
import android.text.InputType.TYPE_CLASS_TEXT
import android.text.InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
import android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
import android.text.InputType.TYPE_TEXT_VARIATION_URI
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.Space
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.activity.addCallback
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.R as MR
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.radiobutton.MaterialRadioButton
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout
import io.github.oorgalorg.budgie.Prefs.cleanupMode
import io.github.oorgalorg.budgie.Prefs.cleanupModeStored
import java.util.Locale

/**
 * The first-run setup assistant: one question or task per page, with the names and rows of the
 * settings. A yes to AI cleanup adds its pages (docs/specs/07-main-screen-and-setup.md, D1 (c)).
 */
class SetupWizardActivity : StatusScreen() {

    override val modelRows = ModelRowBinder(this, RowStyle.SETUP)

    /** Typed keys and the typed address, per provider, for as long as the assistant lives. */
    private val drafts = KeyDrafts()

    /** The page on screen. */
    private var step = SetupStep.WELCOME

    /** Where the progress bar stood on the page before, so the next one moves on from there. */
    private var barPosition = 0

    /**
     * The key fields of the page on screen and the provider they were built for; null on a page
     * without them. [stored]: a save stored what they hold since the page was built, so leaving
     * drops it from the drafts.
     */
    private class PageFields(val provider: CloudProvider?, val key: EditText, val address: EditText?, var stored: Boolean = false)

    private var fields: PageFields? = null

    /** The answer to the cleanup question, until the pages behind it have stored it; null: what the prefs say. */
    private var wantsCleanup: Boolean? = null

    /** The service page's provider, held there until Next accepts it; null: not changed on the page. */
    private var pickedProvider: CloudProvider? = null

    /** The "when" page's mode, held there until Next stores it; null: not changed on the page. */
    private var pickedMode: String? = null

    /** "See all models" is open on the model page. */
    private var allModelsShown = false

    /** The address field's text from before a recreate; only the page that had the field takes it. */
    private var restoredAddress: String? = null

    /** The answer to the custom key question, for the Next that asked it. */
    private var keyAnswer: Boolean? = null

    /** The custom key question on screen, if any: a second Next doesn't ask it twice. */
    private var keyQuestion: AlertDialog? = null

    override fun buildScreen(savedInstanceState: Bundle?) {
        restoredAddress = savedInstanceState?.getString(STATE_ADDRESS)
        wantsCleanup = savedInstanceState?.getString(STATE_WANTS_CLEANUP)?.toBooleanStrictOrNull()
        pickedProvider = CloudProvider.fromPrefValue(savedInstanceState?.getString(STATE_PICKED_PROVIDER))
        pickedMode = savedInstanceState?.getString(STATE_PICKED_MODE)
        allModelsShown = savedInstanceState?.getBoolean(STATE_ALL_MODELS) == true
        val named = savedInstanceState?.getString(STATE_STEP) ?: intent.getStringExtra(EXTRA_STEP)
        val first = resolveSetupStep(parseSetupStep(named), useLocal(), paths(), cleanupPages())
        val number = setupStepNumber(first, useLocal(), paths(), cleanupPages())
        // A fresh start moves the bar onto its step; a recreated page shows it where it was.
        barPosition = if (savedInstanceState == null) number - 1 else number
        onBackPressedDispatcher.addCallback(this) { back() }
        // On every creation, a rotation too: a prune cut short would leave paused rows unshown.
        modelRows.pruneThenRefresh()
        openStep(first)
    }

    // --- Lifecycle ---

    override fun onResume() {
        // The mode may have changed on the main screen meanwhile.
        val fitting = resolveSetupStep(step, useLocal(), paths(), cleanupPages())
        if (fitting != step) openStep(fitting)
        // The base class attaches the rows and the service, then refreshes.
        super.onResume()
    }

    /**
     * The step, the address field's text and the cleanup answer and provider (the base class adds the
     * microphone memory); never a typed key.
     */
    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        state.putString(STATE_STEP, step.name)
        state.putBoolean(STATE_ALL_MODELS, allModelsShown)
        fields?.address?.let { state.putString(STATE_ADDRESS, it.text.toString()) }
        wantsCleanup?.let { state.putString(STATE_WANTS_CLEANUP, it.toString()) }
        pickedProvider?.let { state.putString(STATE_PICKED_PROVIDER, it.prefValue) }
        pickedMode?.let { state.putString(STATE_PICKED_MODE, it) }
    }

    private fun useLocal(): Boolean = prefs()[Prefs.USE_LOCAL]

    private fun paths(): InputPaths = parseInputPaths(prefs()[Prefs.INPUT_PATHS])

    private fun saysYesToCleanup(): Boolean =
        wantsCleanup ?: cleanupWanted(prefs().cleanupMode(), prefs().cleanupModeStored(), prefs().postProcessingTarget().isConfigured)

    private fun cleanupPages(): List<SetupStep> = cleanupSteps(saysYesToCleanup(), paths(), CleanupPrompts.takesTone(prefs()))

    private fun shownCleanupMode(): String =
        pickedMode ?: proposedCleanupMode(prefs().cleanupMode(), inUse = prefs().cleanupModeStored() || prefs()[Prefs.SETUP_DONE])

    // --- Moving between pages ---

    /** A page: its title, the label of its Next button, what fills it, and the example shown above the buttons. */
    private class Page(val title: String, val nextLabel: String, val fill: (LinearLayout) -> Unit, val example: TextView? = null)

    private fun pageFor(target: SetupStep): Page = when (target) {
        SetupStep.WELCOME -> Page(getString(R.string.welcome_to_budgie), getString(R.string.start_setup), ::welcomePage)
        SetupStep.MICROPHONE -> Page(getString(R.string.microphone), getString(R.string.next), ::microphonePage)
        SetupStep.LANGUAGE -> Page(getString(R.string.setup_language_title), getString(R.string.next), ::languagePage)
        SetupStep.MODE -> Page(getString(R.string.speech_to_text), getString(R.string.next), ::modePage)
        SetupStep.LOCAL_MODEL -> Page(getString(R.string.setup_model_title), getString(R.string.next), ::modelPage)
        SetupStep.CLOUD -> Page(getString(R.string.speech_service), getString(R.string.next), ::cloudPage)
        SetupStep.PATHS -> Page(getString(R.string.how_will_you_dictate), getString(R.string.next), ::pathsPage)
        SetupStep.ACCESSIBILITY -> Page(getString(R.string.floating_button), getString(R.string.next), ::accessibilityPage)
        SetupStep.KEYBOARD -> Page(getString(R.string.keyboard_voice_typing), getString(R.string.next), ::keyboardPage)
        SetupStep.CLEANUP -> Page(getString(R.string.ai_cleanup), getString(R.string.next), ::cleanupPage)
        SetupStep.CLEANUP_SERVICE -> Page(getString(R.string.cleanup_service), getString(R.string.next), ::cleanupServicePage)
        SetupStep.CLEANUP_WHEN -> Page(getString(R.string.when_to_clean_up), getString(R.string.next), ::cleanupWhenPage)
        SetupStep.CLEANUP_STYLE -> exampleText().let { result -> Page(getString(R.string.style), getString(R.string.next), { cleanupStylePage(it, result) }, result) }
        SetupStep.CLEANUP_TONE -> Page(getString(R.string.tone), getString(R.string.next), ::cleanupTonePage)
        SetupStep.DONE -> Page(text(doneTitle(toDoTitles())), getString(R.string.finish), ::donePage)
    }

    /**
     * Shows [target]. What the page on screen had typed goes into the drafts first. [keepPosition]
     * rebuilds the same page where it was, after a choice that changes its fields.
     */
    private fun openStep(target: SetupStep, keepPosition: Boolean = false) {
        keepDrafts()
        fields = null
        keyAnswer = null
        // A provider or mode not accepted by Next is dropped with its page; the page's rebuilds keep it.
        if (target != SetupStep.CLEANUP_SERVICE) pickedProvider = null
        if (!keepPosition) pickedOption = null
        if (target != SetupStep.CLEANUP_WHEN) pickedMode = null
        step = target
        // Key fields: kept out of screenshots and the recent apps' previews.
        if (securesWindow(target)) window.addFlags(FLAG_SECURE) else window.clearFlags(FLAG_SECURE)
        val page = pageFor(target)
        val buttons = bottomBar(target, page.nextLabel)
        val bottom = if (page.example == null) buttons else vertical(0).apply {
            // The strip under the buttons, behind the system's navigation bar.
            setBackgroundColor(attrColor(MR.attr.colorSurfaceContainer))
            addView(exampleBar(page.example))
            addView(buttons)
        }
        setScreen(page.title, bottom, keepPosition) {
            stepHeader(this, target)
            page.fill(this)
        }
        // Only the page that was on screen before a recreate gets its address back.
        restoredAddress = null
        // First page is before resume; [onResume] refreshes then.
        if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) refresh()
        val root = findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        // A new page is announced by its title; a rebuilt one isn't announced again.
        if (!keepPosition) ViewCompat.setAccessibilityPaneTitle(root, page.title)
        // Checked options show checked at once, without the check animation.
        root.jumpDrawablesToCurrentState()
    }

    private fun back() {
        val earlier = previousSetupStep(step, useLocal(), paths(), cleanupPages())
        // Back on the welcome page leaves without setup_done: the next launch starts the assistant again.
        if (earlier == null) finish() else openStep(earlier)
    }

    private fun next() {
        val stays = when (step) {
            SetupStep.LOCAL_MODEL -> !catalogModelChosen().also { chosen ->
                if (!chosen) toast(getString(R.string.download_a_model_first_or))
            }
            SetupStep.CLOUD -> saveCloud(shownProvider(CloudTask.TRANSCRIPTION)) != CloudSave.SAVED
            SetupStep.CLEANUP_SERVICE -> !storeCleanupService()
            else -> false
        }
        if (stays) {
            // Something was stored all the same: the page shows it as stored, under "Key saved…".
            if (fields?.stored == true) openStep(step, keepPosition = true)
            return
        }
        // A language that an install in use never stored stays as it is.
        if (step == SetupStep.LANGUAGE && !prefs()[Prefs.SETUP_DONE] && !prefs().contains(Prefs.LANGUAGE.key)) storeLanguage(shownLanguage())
        if (step == SetupStep.PATHS && !prefs().contains(Prefs.INPUT_PATHS.key)) {
            prefs().edit { put(Prefs.INPUT_PATHS, InputPaths.FLOATING.stored) }
        }
        if (step == SetupStep.CLEANUP && !saysYesToCleanup()) declineCleanup()
        if (step == SetupStep.CLEANUP_WHEN) storeCleanupMode(shownCleanupMode())
        val following = nextSetupStep(step, useLocal(), paths(), cleanupPages())
        if (following == null) complete() else openStep(following)
    }

    /** Finish and Skip: the only ways out that mark setup done. */
    private fun complete() {
        prefs().edit { put(Prefs.SETUP_DONE, true) }
        finish()
    }

    private fun bottomBar(target: SetupStep, nextLabel: String): View {
        val bar = LinearLayout(this).apply {
            gravity = android.view.Gravity.CENTER_VERTICAL
            setPadding(dp(16), dp(8), dp(16), dp(12))
            setBackgroundColor(attrColor(MR.attr.colorSurfaceContainer))
        }
        if (target != SetupStep.WELCOME) {
            val backButton = MaterialButton(this, null, androidx.appcompat.R.attr.borderlessButtonStyle)
            backButton.setText(R.string.back)
            backButton.setOnClickListener { back() }
            bar.addView(backButton)
        }
        bar.addView(Space(this), LinearLayout.LayoutParams(0, 0, 1f))
        val forward = MaterialButton(this)
        forward.text = nextLabel
        forward.setOnClickListener { next() }
        bar.addView(forward)
        return bar
    }

    /** "Step n of m" under a progress bar that moves on from the step before. An answer on the page can change m. */
    private fun stepHeader(page: LinearLayout, target: SetupStep) {
        val progress = LinearProgressIndicator(this).also {
            // "Step n of m" says the same in words; TalkBack read both.
            it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        page.addView(progress, LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply { setMargins(dp(32), dp(8), dp(32), 0) })
        val words = note("")
        page.addView(words)
        val number = setupStepNumber(target, useLocal(), paths(), cleanupPages())
        val from = barPosition
        onRefresh {
            val total = setupSteps(useLocal(), paths(), cleanupPages()).size
            progress.max = total
            val position = getString(R.string.step_of, number, total)
            words.text = position
        }
        progress.max = setupSteps(useLocal(), paths(), cleanupPages()).size
        progress.progress = from.coerceIn(0, progress.max)
        barPosition = number
        progress.post { progress.setProgressCompat(number, true) }
    }

    // --- Page parts ---

    private fun body(words: String): TextView = TextView(this).also {
        it.setTextAppearance(MR.style.TextAppearance_Material3_BodyLarge)
        it.setTextColor(attrColor(MR.attr.colorOnSurface))
        it.setPadding(dp(32), dp(8), dp(32), dp(8))
        it.setLineSpacing(0f, 1.15f)
        it.text = words
    }

    /** The app icon, large, in a circle. */
    private fun appIcon(): View {
        val icon = ImageView(this)
        icon.setImageResource(R.drawable.ic_launcher_foreground)
        // A fixed color, not a theme one: the navy circle is part of the icon's artwork.
        icon.background = rounded(ContextCompat.getColor(this, R.color.budgie_navy), 60)
        icon.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        icon.layoutParams = LinearLayout.LayoutParams(dp(120), dp(120)).apply {
            gravity = android.view.Gravity.CENTER_HORIZONTAL
            setMargins(0, dp(16), 0, dp(8))
        }
        return icon
    }

    /** The title of the option row tapped last, until the page it rebuilt shows that row again. */
    private var pickedOption: String? = null

    /**
     * An option: a row with a radio that takes no touches. The row reports itself as a radio button
     * with its state on every refresh, so TalkBack reads it in one stop. [pick] refreshes the page
     * (most picks rebuild it, which refreshes).
     */
    private fun option(title: String, subtitle: String, icon: Int? = null, checked: () -> Boolean, pick: () -> Unit): LinearLayout {
        val dot = MaterialRadioButton(this).also {
            it.isClickable = false
            it.isFocusable = false
        }
        val row = settingsRow(title, subtitle, dot, icon) {
            pickedOption = title
            pick()
        }
        // The pick rebuilt the page: TalkBack's focus goes back to the picked row, not to the top.
        if (title == pickedOption) {
            pickedOption = null
            row.post { row.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null) }
        }
        onRefresh {
            val on = checked()
            dot.isChecked = on
            markCheckable(row, CheckableKind.RADIO, on)
        }
        return row
    }

    // --- The pages ---

    private fun welcomePage(page: LinearLayout) {
        page.addView(appIcon())
        page.addView(body(getString(R.string.speak_and_your_words_appear)))
        page.addView(sectionHeader(getString(R.string.what_you_set_up)))
        page.addView(settingsRow(getString(R.string.speech_to_text), getString(R.string.the_microphone_and_what_turns), icon = R.drawable.ic_sym_mic))
        page.addView(settingsRow(getString(R.string.dictating), getString(R.string.a_floating_button_your_keyboards), icon = R.drawable.ic_sym_touch_app))
        page.addView(settingsRow(getString(R.string.ai_cleanup), getString(R.string.if_you_like_tidies_up), icon = R.drawable.ic_sym_auto_awesome))
        page.addView(note(getString(R.string.you_can_change_all_of)))
        page.addView(reportAsButton(settingsRow(getString(R.string.skip_setup), getString(R.string.set_everything_up_yourself_in), icon = R.drawable.ic_sym_tune) { complete() }))
        page.addView(reportAsButton(settingsRow(
            getString(R.string.privacy_policy), getString(R.string.what_budgie_keeps_on_your), icon = R.drawable.ic_sym_lock,
        ) { openUrl(HelpActivity.PRIVACY_URL) }))
    }

    private fun microphonePage(page: LinearLayout) {
        page.addView(body(getString(R.string.budgie_records_only_while_you)))
        val allow = reportAsButton(settingsRow(getString(R.string.allow_microphone), "", icon = R.drawable.ic_sym_mic) { mic.tap() })
        val state = allow.subtitle()
        onRefresh {
            state.text = text(micRowSubtitle(mic.granted, mic.memory == MicMemory.BLOCKED))
            state.isVisible = true
        }
        page.addView(allow)
    }

    private fun languagePage(page: LinearLayout) {
        page.addView(body(getString(R.string.setup_language_question)))
        page.addView(choiceRow(getString(R.string.your_language), spokenLanguages(), R.drawable.ic_sym_language, current = ::shownLanguage, onPick = ::storeLanguage))
        page.addView(note(getString(R.string.setup_language_note)))
    }

    private fun shownLanguage(): String = proposedLanguage(
        prefs()[Prefs.LANGUAGE].takeIf { prefs().contains(Prefs.LANGUAGE.key) }, prefs()[Prefs.SETUP_DONE], phoneLanguage(),
    )

    private fun storeLanguage(code: String) = prefs().edit { put(Prefs.LANGUAGE, code) }

    private fun phoneLanguage(): String = dictationLanguage(Locale.getDefault())

    private fun suggestion(): ModelSuggestion = suggestModels(shownLanguage(), phoneLanguage(), hasEnoughMemory())

    private fun modePage(page: LinearLayout) {
        page.addView(body(getString(R.string.setup_mode_question)))
        val offline = listOf(
            getString(R.string.setup_mode_offline_note, downloadSizeRangeMb()), getString(suggestion().first.accuracy.offline),
        ).joinToString("\n")
        page.addView(option(getString(R.string.setup_mode_offline), offline, R.drawable.ic_sym_memory, checked = { useLocal() }) { chooseMode(local = true) })
        page.addView(option(
            getString(R.string.setup_mode_cloud), getString(R.string.setup_mode_cloud_note), R.drawable.ic_sym_cloud, checked = { !useLocal() },
        ) { chooseMode(local = false) })
        page.addView(note(getString(AUDIO_NOTE)))
    }

    /** Writes the mode only when it changes; the service loads or frees the model itself. */
    private fun chooseMode(local: Boolean) {
        if (useLocal() != local) prefs().edit { put(Prefs.USE_LOCAL, local) }
        refresh()
    }

    private fun modelPage(page: LinearLayout) {
        page.addView(body(getString(R.string.setup_model_note)))
        val (first, second) = suggestion()
        page.addView(sectionHeader(getString(R.string.suggested_model)))
        page.addView(modelRowView(modelRows, first))
        if (second != null) {
            page.addView(sectionHeader(getString(R.string.another_option)))
            page.addView(modelRowView(modelRows, second, secondReason(first, second)))
        }
        val others = MODEL_CATALOG - setOfNotNull(first, second)
        // The model in use is never hidden.
        if (others.any { it.archive == prefs()[Prefs.MODEL_NAME] && ModelDownloader.isInstalled(this, it) }) allModelsShown = true
        val list = vertical(0)
        for (model in others) list.addView(modelRowView(modelRows, model))
        val seeAll = reportAsButton(settingsRow(getString(R.string.see_all_models), "", icon = R.drawable.ic_sym_tune) {
            allModelsShown = !allModelsShown
            refresh()
        })
        page.addView(seeAll)
        page.addView(list)
        onRefresh {
            list.isVisible = allModelsShown
            ViewCompat.setStateDescription(seeAll, getString(if (allModelsShown) R.string.list_shown else R.string.list_hidden))
        }
    }

    /** Next on the model page: a catalog model installed, or one on its way. */
    private fun catalogModelChosen(): Boolean {
        val running = ModelDownloader.activeDownloads().keys
        return MODEL_CATALOG.any { it.archive in running || ModelDownloader.isInstalled(this, it) }
    }

    private fun cloudPage(page: LinearLayout) {
        page.addView(body(getString(R.string.pick_the_service_that_turns, getString(R.string.key_explained))))
        providerChoice(page, CloudTask.TRANSCRIPTION)
        page.addView(note(getString(R.string.claude_anthropic_cant_turn_speech)))
    }

    private fun pathsPage(page: LinearLayout) {
        page.addView(body(getString(R.string.pick_what_suits_you_you)))
        page.addView(option(
            getString(R.string.floating_button_recommended),
            getString(R.string.a_small_button_appears_next),
            R.drawable.ic_sym_touch_app, checked = { paths() == InputPaths.FLOATING },
        ) { choosePaths(InputPaths.FLOATING) })
        page.addView(option(
            getString(R.string.keyboard_voice_typing),
            getString(R.string.the_microphone_key_of_your),
            R.drawable.ic_sym_edit_note, checked = { paths() == InputPaths.KEYBOARD },
        ) { choosePaths(InputPaths.KEYBOARD) })
        page.addView(option(
            getString(R.string.both),
            getString(R.string.the_floating_button_and_the),
            R.drawable.ic_sym_tune, checked = { paths() == InputPaths.BOTH },
        ) { choosePaths(InputPaths.BOTH) })
        page.addView(note(getString(KEYBOARD_VOICE_TYPING_GBOARD)))
    }

    private fun choosePaths(paths: InputPaths) {
        if (prefs()[Prefs.INPUT_PATHS] != paths.stored || !prefs().contains(Prefs.INPUT_PATHS.key)) {
            prefs().edit { put(Prefs.INPUT_PATHS, paths.stored) }
        }
        refresh()
    }

    private fun keyboardPage(page: LinearLayout) {
        page.addView(body(getString(R.string.tap_below_to_open_androids)))
        val turnOn = reportAsButton(settingsRow(getString(R.string.turn_on_keyboard_voice_typing), "", icon = R.drawable.ic_sym_mic) {
            openKeyboardVoiceTypingSettings()
        })
        val state = turnOn.subtitle()
        page.addView(turnOn)
        onRefresh {
            state.text = text(keyboardVoiceTypingRowSubtitle(VoiceInputMethodService.isEnabled(this)))
            state.isVisible = true
        }
        page.addView(note(getString(KEYBOARD_VOICE_TYPING_GBOARD)))
        page.addView(note(getString(KEYBOARD_VOICE_TYPING_WARNING)))
    }

    private fun accessibilityPage(page: LinearLayout) {
        page.addView(body(text(AccessibilityDisclosure.TEXT)))
        val agree = MaterialCheckBox(this)
        agree.setText(R.string.i_agree)
        // Ticking gives consent and unticking takes it back, right on the page that shows the disclosure.
        agree.setOnCheckedChangeListener { _, ticked -> followAgreement(ticked) }
        page.addView(agree, LinearLayout.LayoutParams(LP_WRAP, LP_WRAP).apply {
            marginStart = dp(24)
            bottomMargin = dp(8)
        })

        val restricted = reportAsButton(settingsRow(
            getString(R.string.step_1_allow_restricted_settings), getString(R.string.open_app_info_tap_in),
            icon = R.drawable.ic_sym_lock,
        ) { AccessibilityDisclosure.openAppInfo(this) })
        val restrictedNote = note(getString(RESTRICTED_NOTE))
        val turnOn = reportAsButton(settingsRow(text(turnOnTitle(false)), "", icon = R.drawable.ic_sym_accessibility_new) { openServiceSettings() })
        val turnOnHeading = turnOn.textColumn().getChildAt(0) as TextView
        val turnOnState = turnOn.subtitle()
        page.addView(restricted)
        page.addView(restrictedNote)
        page.addView(turnOn)
        onRefresh {
            agree.isChecked = AccessibilityDisclosure.hasConsent(this)
            val shown = service.shown(service.state())
            val withRestricted = showsRestrictedSettings(Build.VERSION.SDK_INT, shown, Store.PLAY)
            restricted.isVisible = withRestricted
            restrictedNote.isVisible = withRestricted
            turnOnHeading.text = text(turnOnTitle(withRestricted))
            turnOnState.text = text(assistantServiceSubtitle(shown))
            turnOnState.isVisible = true
        }
    }

    private fun followAgreement(ticked: Boolean) {
        // A refresh sets the box to the stored consent; that writes nothing.
        if (ticked == AccessibilityDisclosure.hasConsent(this)) return
        if (ticked) AccessibilityDisclosure.giveConsent(this) else AccessibilityDisclosure.revokeConsent(this)
    }

    /** Google Play wants the disclosure agreed to before the accessibility settings open. */
    private fun openServiceSettings() {
        if (!AccessibilityDisclosure.hasConsent(this)) {
            toast(getString(R.string.please_read_and_agree_first))
            return
        }
        AccessibilityDisclosure.openSettings(this)
    }

    /** Laid out like the main screen: the status card, the next steps, then rows of the settings. */
    private fun donePage(page: LinearLayout) {
        var now = readSetup()
        onRefresh {
            now = readSetup()
            retitle(text(doneTitle(toDoTitles(now))))
        }
        page.addView(statusCardView { now })
        page.addView(nextStepsView { now })
        val text = body("")
        page.addView(text)
        val tryIt = vertical(0)
        tryIt.addView(sectionHeader(getString(R.string.try_it)))
        addField(tryIt, textField(getString(R.string.tap_here_and_dictate_something)) {
            inputType = TYPE_CLASS_TEXT or TYPE_TEXT_FLAG_MULTI_LINE or TYPE_TEXT_FLAG_CAP_SENTENCES
            minLines = 3
            gravity = android.view.Gravity.TOP or android.view.Gravity.START
        })
        page.addView(tryIt)
        onRefresh {
            text.text = text(donePageText(now.cleanupMode, now.cleanup.isConfigured, now.paths))
            tryIt.isVisible = statusCard(now).tone == StatusTone.READY
        }
        page.addView(sectionHeader(getString(R.string.your_settings)))
        page.addHomeRow(getString(R.string.speech_to_text), SpeechSettingsActivity::class.java, R.drawable.ic_sym_mic) {
            text(speechSummary(now, prefs()[Prefs.MODEL_NAME]))
        }
        page.addHomeRow(getString(R.string.cleanup), CleanupPromptsActivity::class.java, R.drawable.ic_sym_auto_awesome) {
            text(cleanupSummary(now.cleanupMode, CleanupPrompts.selectedStyleAndTone(prefs())))
        }
        val maker = KeepRunningScreens.current()
        page.addHomeRow(getString(R.string.keep_running), KeepRunningActivity::class.java, R.drawable.ic_sym_battery_full) {
            text(keepRunningSummary(UiText(maker.label), maker.maker != Maker.OTHER))
        }
        page.addView(note(getString(R.string.run_this_setup_again_any)))
    }

    /** The titles of the main screen's next steps, so both screens say the same. */
    private fun toDoTitles(now: SetupReading = readSetup()): List<UiText> = nextSteps(now).map { it.title }

    // --- The cleanup pages ---

    private fun cleanupPage(page: LinearLayout) {
        page.addView(body(getString(R.string.people_dont_speak_the_way)))
        page.addView(settingsRow(getString(R.string.you_say), getString(R.string.um_can_you_can_you), icon = R.drawable.ic_sym_mic))
        page.addView(settingsRow(getString(R.string.budgie_writes), getString(R.string.can_you_send_me_the), icon = R.drawable.ic_sym_auto_awesome))
        page.addView(note(getString(R.string.the_text_of_your_dictation)))
        page.addView(note(getString(CleanupPrompts.DISCLAIMER)))
        page.addView(sectionHeader(getString(R.string.do_you_want_ai_cleanup)))
        page.addView(option(getString(R.string.yes_set_it_up), getString(R.string.pick_a_service_a_style), checked = { saysYesToCleanup() }) { answerCleanup(true) })
        page.addView(option(getString(R.string.not_now), getString(R.string.your_words_are_inserted_as), checked = { !saysYesToCleanup() }) { answerCleanup(false) })
    }

    private fun answerCleanup(yes: Boolean) {
        wantsCleanup = yes
        refresh()
    }

    /** Stores the no. */
    private fun declineCleanup() = storeCleanupMode(Prefs.CLEANUP_NEVER)

    /** From here on the prefs hold the answer to the cleanup question too. */
    private fun storeCleanupMode(mode: String) {
        prefs().edit { put(Prefs.CLEANUP_MODE, mode) }
        wantsCleanup = null
    }

    private fun cleanupServicePage(page: LinearLayout) {
        page.addView(body(getString(R.string.pick_the_ai_service_that, getString(R.string.key_explained))))
        providerChoice(page, CloudTask.POST_PROCESSING)
        // Without a key there is no way on from here but this one.
        if (shownProvider(CloudTask.POST_PROCESSING)?.let { setupOf(it).isConfigured } != true) {
            page.addView(sectionHeader(getString(R.string.no_key_yet)))
            page.addView(reportAsButton(settingsRow(
                getString(R.string.set_up_later), getString(R.string.go_on_without_ai_cleanup), icon = R.drawable.ic_sym_timer,
            ) {
                declineCleanup()
                openStep(SetupStep.DONE)
            }))
        }
    }

    /** Next on the service page: saves the typed key, and once the service is ready also the provider. */
    private fun storeCleanupService(): Boolean {
        val task = CloudTask.POST_PROCESSING
        if (saveCloud(shownProvider(task)) != CloudSave.SAVED) return false
        val (proposal, prefSet) = cleanupProposal()
        cleanupProviderOnNext(pickedProvider, prefSet, proposal)?.let { provider ->
            forgettingStaleThinkingLevel(task) { prefs().edit { putString(task.providerPref, provider.prefValue) } }
        }
        // Keyboard voice typing has no "when" page to store the mode.
        if (SetupStep.CLEANUP_WHEN !in cleanupPages()) storeCleanupMode(shownCleanupMode())
        return true
    }

    private fun cleanupWhenPage(page: LinearLayout) {
        page.addView(body(getString(R.string.should_budgie_clean_up_everything)))
        page.addView(option(
            getString(R.string.always_recommended), text(Prefs.cleanupHint(Prefs.CLEANUP_ALWAYS)), R.drawable.ic_sym_auto_awesome,
            checked = { shownCleanupMode() == Prefs.CLEANUP_ALWAYS },
        ) { pickCleanupMode(Prefs.CLEANUP_ALWAYS) })
        page.addView(option(
            getString(R.string.only_when_i_hold_the), text(Prefs.cleanupHint(Prefs.CLEANUP_HOLD)), R.drawable.ic_sym_touch_app,
            checked = { shownCleanupMode() == Prefs.CLEANUP_HOLD },
        ) { pickCleanupMode(Prefs.CLEANUP_HOLD) })
        if (paths().needsKeyboard) page.addView(note(getString(R.string.with_keyboard_voice_typing_both)))
    }

    private fun pickCleanupMode(mode: String) {
        pickedMode = mode
        refresh()
    }

    /** What the style in use sets; null for a saved prompt. */
    private fun styleSettings(): CleanupSettings? {
        val id = CleanupPrompts.selectedId(prefs())
        val savedPrompt = CleanupPrompts.load(prefs()).custom.any { it.id == id && it.settings == null }
        return if (savedPrompt) null else CleanupPrompts.settings(prefs())
    }

    private fun cleanupStylePage(page: LinearLayout, example: TextView) {
        page.addView(body(getString(R.string.how_much_may_budgie_change)))
        page.addExample(example) { styleSettings() }
        fun add(id: String, title: String, subtitle: String) = page.addView(option(title, subtitle, checked = { CleanupPrompts.selectedId(prefs()) == id }) {
            CleanupPrompts.selectId(prefs(), id)
            refresh()
        })
        for (style in CleanupStyle.entries) {
            val title = getString(style.title)
            add(style.id, if (style == CleanupStyle.EVERYDAY) getString(R.string.recommended_named, title) else title, getString(style.subtitle))
        }
        // Not on a first run: styles and prompts of the user's own.
        for (own in CleanupPrompts.load(prefs()).custom) {
            add(own.id, own.name, own.settings?.let { text(it.summary()) } ?: CleanupPrompts.preview(own.text))
        }
        page.addView(note(getString(R.string.under_cleanup_in_the_settings)))
    }

    private fun cleanupTonePage(page: LinearLayout) {
        page.addView(body(getString(R.string.how_should_the_result_sound)))
        for (tone in Tone.entries) {
            val title = if (tone == Tone.MINE) getString(R.string.recommended_named, getString(tone.label)) else getString(tone.label)
            page.addView(option(title, getString(tone.subtitle), checked = { CleanupPrompts.tone(prefs()) == tone }) {
                CleanupPrompts.selectTone(prefs(), tone)
                refresh()
            })
        }
        if (paths().needsFloating) page.addView(note(getString(R.string.for_a_single_dictation_hold)))
    }

    // --- Providers and keys ---

    /** The cleanup provider the page shows (viewing it writes nothing), and whether the pref is set. */
    private fun cleanupProposal(): Pair<CloudProvider?, Boolean> {
        val task = CloudTask.POST_PROCESSING
        val raw = prefs().getString(task.providerPref, null)
        val prefSet = !raw.isNullOrBlank()
        val stored = CloudProvider.fromPrefValue(raw)?.takeIf { it in task.providers }
        return Pair(proposedCleanupProvider(stored, prefSet, useLocal(), prefs().transcriptionTarget().provider), prefSet)
    }

    private fun shownProvider(task: CloudTask): CloudProvider? = when (task) {
        CloudTask.TRANSCRIPTION -> prefs().transcriptionTarget().provider
        CloudTask.POST_PROCESSING -> pickedProvider ?: cleanupProposal().first
    }

    /** One option per provider of [task], then the address field (custom only) and the key field. */
    private fun providerChoice(page: LinearLayout, task: CloudTask) {
        for (provider in task.providers) {
            page.addView(option(provider.label, providerHint(provider, savedKey(provider).isNotEmpty())?.let(::text).orEmpty(), checked = { shownProvider(task) == provider }) { pickProvider(task, provider) })
        }
        val provider = shownProvider(task)
        if (provider != null) page.addView(sectionHeader(if (provider == CloudProvider.CUSTOM) getString(R.string.your_server) else getString(R.string.your_key)))
        provider?.keyUrl?.takeIf { savedKey(provider).isEmpty() }?.let { url ->
            page.addView(reportAsButton(settingsRow(
                getString(R.string.get_a_key), getString(R.string.opens_the_website_sign_in, provider.label), icon = R.drawable.ic_sym_key,
            ) { openUrl(url) }))
        }
        val address = if (provider != CloudProvider.CUSTOM) null else {
            val start = restoredAddress ?: drafts.address() ?: storedAddress()
            textField(getString(R.string.server_address), placeholder = "https://api.groq.com/openai/v1") { asAddressField(start) }.also { field ->
                // An answer to the key question was about the address it asked for.
                field.helperText = lanHttpWarning(start)?.let(::getString)
                field.input.doAfterTextChanged { typed ->
                    keyAnswer = null
                    field.helperText = lanHttpWarning(typed?.toString().orEmpty())?.let(::getString)
                }
                addField(page, field)
            }
        }
        val key = textField(keyLabel(provider)) { asKeyField(drafts.key(provider)) }
        addField(page, key)
        fields = PageFields(provider, key.input, address?.input)
    }

    /**
     * The fields follow the provider. On the cloud page it is written at once, as on every
     * settings page; the cleanup service page holds it until Next.
     */
    private fun pickProvider(task: CloudTask, provider: CloudProvider) {
        if (task == CloudTask.POST_PROCESSING) pickedProvider = provider
        else forgettingStaleThinkingLevel(task) { prefs().edit { putString(task.providerPref, provider.prefValue) } }
        openStep(step, keepPosition = true)
    }

    private fun keyLabel(provider: CloudProvider?): String = when {
        provider == null -> getString(R.string.pick_a_provider)
        savedKey(provider).isNotEmpty() -> getString(R.string.key_saved_paste_a_new)
        provider == CloudProvider.CUSTOM -> getString(R.string.api_key_optional)
        else -> getString(R.string.named_api_key, provider.label)
    }

    private fun addField(page: LinearLayout, field: TextInputLayout) {
        page.addView(field, LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply { setMargins(dp(16), dp(12), dp(16), 0) })
    }

    private fun TextInputEditText.asAddressField(start: String) {
        inputType = TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_URI
        setSingleLine()
        setText(start)
        setSelection(start.length)
    }

    /** What the page on screen had typed, into the drafts, unless it was stored; a page without key fields leaves them. */
    private fun keepDrafts() {
        val shown = fields ?: return
        drafts.leavePage(shown.provider, shown.key.text.toString(), shown.address?.text?.toString(), shown.stored)
    }

    /**
     * [provider]'s target as far as setup goes (the model doesn't count there), whatever the
     * provider pref says: the cleanup service page checks a provider it hasn't written yet.
     */
    private fun setupOf(provider: CloudProvider): CloudTarget =
        CloudTarget(provider, savedKey(provider), model = "", baseUrl = provider.fixedBaseUrl ?: normalizeBaseUrl(storedAddress()))

    /**
     * Stores what the page typed for [provider], the one it shows (docs/specs/02-cloud-requests.md):
     * a refused address stays, the custom key question is asked when no new key was typed (Next
     * runs again once it is answered), else key and address are saved in one edit. The
     * provider pref isn't written here.
     */
    private fun saveCloud(provider: CloudProvider?): CloudSave {
        if (provider == null) {
            toast(getString(R.string.pick_a_service))
            return CloudSave.INCOMPLETE
        }
        val own = fields?.takeIf { it.provider == provider }
        val typedKey = own?.key?.text?.toString()?.trim().orEmpty()
        val typedAddress = if (provider == CloudProvider.CUSTOM) own?.address?.text?.toString()?.trim() else null
        var removeKey = false
        if (typedAddress != null) {
            customAddressError(typedAddress)?.let { reason ->
                toast(getString(reason))
                return CloudSave.REFUSED
            }
            val oldAddress = storedAddress()
            val keySaved = savedKey(CloudProvider.CUSTOM).isNotEmpty()
            // A typed key replaces the saved one anyway: no question then.
            if (typedKey.isEmpty() && customKeyNeedsConfirmation(oldAddress, typedAddress, keySaved)) {
                val answer = keyAnswer
                if (answer == null) {
                    if (keyQuestion?.isShowing != true) {
                        val askedOn = step
                        keyQuestion = askAboutCustomKey(oldAddress, typedAddress) { remove ->
                            // An answer counts only on the page that asked: nothing else may move on.
                            if (step == askedOn) {
                                keyAnswer = remove
                                next()
                            }
                        }
                    }
                    return CloudSave.REFUSED
                }
                removeKey = answer
            }
        }
        val wrote = cloudSaveWrites(typedKey, removeKey, typedAddress, storedAddress())
        prefs().edit {
            if (typedKey.isNotEmpty()) putString(provider.keyPref, typedKey)
            if (typedAddress != null) {
                if (typedAddress.isEmpty()) remove(CUSTOM_BASE_URL_PREF) else putString(CUSTOM_BASE_URL_PREF, typedAddress)
            }
            if (removeKey) remove(CloudProvider.CUSTOM.keyPref)
        }
        keyAnswer = null
        // The drafts let go of it when the page is left or rebuilt: the fields still show it.
        // Nothing written: the page isn't rebuilt, so focus and the keyboard stay.
        if (wrote) own?.stored = true
        // Outside the edit: the permission dialog can pause this screen.
        typedAddress?.let { requestLocalNetworkFor(it) }
        val target = setupOf(provider)
        if (target.isConfigured) return CloudSave.SAVED
        val keyMissing = target.missingSetup == UiText(R.string.named_api_key, provider.label)
        toast(if (keyMissing) getString(R.string.paste_your_named_api_key, provider.label) else getString(R.string.enter_the_server_address))
        return CloudSave.INCOMPLETE
    }

    companion object Extras {
        /** The intent extra with the name of the step to start at; read only without saved state. */
        const val EXTRA_STEP: String = "setup_step"

        private const val STATE_ALL_MODELS: String = "all_models"
        private const val STATE_STEP = "step"
        private const val STATE_ADDRESS = "address"
        private const val STATE_WANTS_CLEANUP = "wants_cleanup"
        private const val STATE_PICKED_PROVIDER = "picked_cleanup_provider"
        private const val STATE_PICKED_MODE = "picked_cleanup_mode"


        private const val AUDIO_NOTE = R.string.on_this_phone_your_recording

        private const val RESTRICTED_NOTE = R.string.only_needed_if_you_installed
    }
}
