package io.github.oorgalorg.budgie

import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.text.InputType.TYPE_CLASS_TEXT
import android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
import android.text.InputType.TYPE_TEXT_VARIATION_URI
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager.LayoutParams.FLAG_SECURE
import android.view.accessibility.AccessibilityNodeInfo
import android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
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
import java.util.Locale

/**
 * The first-run setup assistant: numbered steps, then AI cleanup and Keep running as optional pages
 * reached from the last one (docs/specs/07-main-screen-and-setup.md, D1 (b)).
 */
class SetupWizardActivity :
    StatusScreen() {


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

    /**
     * The cleanup page's choices, held there until Done accepts them; null: not changed on the
     * page. Back leaves the stored mode and provider as they were.
     */
    private var pickedMode: String? = null
    private var pickedProvider: CloudProvider? = null

    /** The address field's text from before a recreate; only the page that had the field takes it. */
    private var restoredAddress: String? = null

    /** The answer to the custom key question, for the Next that asked it. */
    private var keyAnswer: Boolean? = null

    /** The custom key question on screen, if any: a second Next doesn't ask it twice. */
    private var keyQuestion: AlertDialog? = null

    override fun buildScreen(savedInstanceState: Bundle?) {
        restoredAddress = savedInstanceState?.getString(STATE_ADDRESS)
        pickedMode = savedInstanceState?.getString(STATE_PICKED_MODE)
        pickedProvider = CloudProvider.fromPrefValue(savedInstanceState?.getString(STATE_PICKED_PROVIDER))
        val named = savedInstanceState?.getString(STATE_STEP) ?: intent.getStringExtra(EXTRA_STEP)
        val first = resolveSetupStep(parseSetupStep(named), useLocal(), paths())
        val number = setupStepNumber(first, useLocal(), paths())
        // A fresh start moves the bar onto its step; a recreated page shows it where it was. The
        // optional pages are reached from the last step, so Back from one moves on from there.
        barPosition = when {
            number == null -> setupSteps(useLocal(), paths()).size
            savedInstanceState == null -> number - 1
            else -> number
        }
        onBackPressedDispatcher.addCallback(this) { back() }
        // On every creation, a rotation too: a prune cut short would leave paused rows unshown.
        modelRows.pruneThenRefresh()
        openStep(first)
    }

    // --- Lifecycle ---

    override fun onResume() {
        // The mode may have changed on the main screen meanwhile.
        val fitting = resolveSetupStep(step, useLocal(), paths())
        if (fitting != step) openStep(fitting)
        // The base class attaches the rows and the service, then refreshes.
        super.onResume()
    }

    /**
     * The step, the address field's text and the cleanup page's choices (the base class adds the
     * microphone memory); never a typed key.
     */
    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        state.putString(STATE_STEP, step.name)
        fields?.address?.let { state.putString(STATE_ADDRESS, it.text.toString()) }
        pickedMode?.let { state.putString(STATE_PICKED_MODE, it) }
        pickedProvider?.let { state.putString(STATE_PICKED_PROVIDER, it.prefValue) }
    }

    private fun useLocal(): Boolean = prefs()[Prefs.USE_LOCAL]

    private fun paths(): InputPaths = parseInputPaths(prefs()[Prefs.INPUT_PATHS])

    // --- Moving between pages ---

    /** A page: its title, the label of its Next button, and what fills it. */
    private class Page(val title: String, val nextLabel: String, val fill: (LinearLayout) -> Unit)

    private fun pageFor(target: SetupStep): Page = when (target) {
        SetupStep.WELCOME -> Page("Welcome", "Start setup", ::welcomePage)
        SetupStep.MICROPHONE -> Page("Microphone", NEXT, ::microphonePage)
        SetupStep.MODE -> Page("Offline or online?", NEXT, ::modePage)
        SetupStep.LOCAL_MODEL -> Page("Choose a model", NEXT, ::modelPage)
        SetupStep.CLOUD -> Page("Cloud provider", NEXT, ::cloudPage)
        SetupStep.PATHS -> Page("How will you dictate?", NEXT, ::pathsPage)
        SetupStep.ACCESSIBILITY -> Page("Insert text into apps", NEXT, ::accessibilityPage)
        SetupStep.KEYBOARD -> Page("Keyboard voice typing", NEXT, ::keyboardPage)
        SetupStep.DONE -> Page(doneTitle(toDoTitles()), "Finish", ::donePage)
        SetupStep.CLEANUP -> Page("AI cleanup", "Done", ::cleanupPage)
        SetupStep.BACKGROUND -> Page("Keep running", "Done", ::keepRunningPage)
    }

    /**
     * Shows [target]. What the page on screen had typed goes into the drafts first. [keepPosition]
     * rebuilds the same page where it was, after a choice that changes its fields.
     */
    private fun openStep(target: SetupStep, keepPosition: Boolean = false) {
        keepDrafts()
        fields = null
        keyAnswer = null
        // Choices not accepted by Done are dropped with the cleanup page; its rebuilds keep them.
        if (target != SetupStep.CLEANUP) {
            pickedMode = null
            pickedProvider = null
        }
        if (!keepPosition) pickedOption = null
        step = target
        // Key fields: kept out of screenshots and the recent apps' previews.
        if (securesWindow(target)) window.addFlags(FLAG_SECURE) else window.clearFlags(FLAG_SECURE)
        val page = pageFor(target)
        setScreen(page.title, bottomBar(target, page.nextLabel), keepPosition) {
            stepHeader(this, target)
            page.fill(this)
        }
        // Only the page that was on screen before a recreate gets its address back.
        restoredAddress = null
        refresh()
        val root = findViewById<ViewGroup>(android.R.id.content).getChildAt(0)
        // A new page is announced by its title; a rebuilt one isn't announced again.
        if (!keepPosition) ViewCompat.setAccessibilityPaneTitle(root, page.title)
        // Checked options show checked at once, without the check animation.
        root.jumpDrawablesToCurrentState()
    }

    private fun back() {
        val earlier = previousSetupStep(step, useLocal(), paths())
        // Back on the welcome page leaves without setup_done: the next launch starts the assistant again.
        if (earlier == null) finish() else openStep(earlier)
    }

    private fun next() {
        val stays = when (step) {
            SetupStep.LOCAL_MODEL -> !catalogModelChosen().also { chosen ->
                if (!chosen) toast("Download a model first, or go back and choose online")
            }
            SetupStep.CLOUD -> saveCloud(shownProvider(CloudTask.TRANSCRIPTION), quiet = false) != CloudSave.SAVED
            SetupStep.CLEANUP -> !leaveCleanup()
            else -> false
        }
        if (stays) {
            // Something was stored all the same: the page shows it as stored, under "Key saved…".
            if (fields?.stored == true) openStep(step, keepPosition = true)
            return
        }
        if (step == SetupStep.PATHS && !prefs().contains(Prefs.INPUT_PATHS.key)) {
            prefs().edit { put(Prefs.INPUT_PATHS, InputPaths.FLOATING.stored) }
        }
        val following = nextSetupStep(step, useLocal(), paths())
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

    /** "Step n of m" under a progress bar that moves on from the step before; "Optional" on the extra pages. */
    private fun stepHeader(page: LinearLayout, target: SetupStep) {
        val number = setupStepNumber(target, useLocal(), paths())
        if (number == null) {
            page.addView(note("Optional"))
            return
        }
        val total = setupSteps(useLocal(), paths()).size
        val progress = LinearProgressIndicator(this).also {
            it.max = total
            it.progress = barPosition.coerceIn(0, total)
            // "Step n of m" says the same in words; TalkBack read both.
            it.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        page.addView(progress, LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply { setMargins(dp(32), dp(8), dp(32), 0) })
        page.addView(note("Step $number of $total"))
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
    private fun option(title: String, subtitle: String, checked: () -> Boolean, pick: () -> Unit): LinearLayout {
        val dot = MaterialRadioButton(this).also {
            it.isClickable = false
            it.isFocusable = false
        }
        val row = settingsRow(title, subtitle, dot) {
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
        page.addView(body(WELCOME_TEXT))
        page.addView(reportAsButton(settingsRow("Skip setup", "Set everything up yourself in the settings", icon = R.drawable.ic_sym_tune) { complete() }))
        page.addView(reportAsButton(settingsRow(
            "Privacy policy", "What Budgie keeps on your phone and what it sends", icon = R.drawable.ic_sym_lock,
        ) { openUrl(HelpActivity.PRIVACY_URL) }))
    }

    private fun microphonePage(page: LinearLayout) {
        page.addView(body("Budgie records only while you dictate: from your tap until your second tap."))
        val allow = reportAsButton(settingsRow("Allow microphone", "", icon = R.drawable.ic_sym_mic) { mic.tap() })
        val state = allow.subtitle()
        onRefresh {
            state.text = micRowSubtitle(mic.granted, mic.memory == MicMemory.BLOCKED)
            state.isVisible = true
        }
        page.addView(allow)
    }

    private fun modePage(page: LinearLayout) {
        page.addView(body("Where should your speech be turned into text?"))
        val offline = "Private and free. Needs a one-time download of ${downloadSizeRangeMb()} MB. Very good for English and other European languages."
        page.addView(option("Offline, on this phone", offline, checked = { useLocal() }) { chooseMode(local = true) })
        val online = "Highest accuracy for many languages and no download. Needs an API key (OpenAI, OpenRouter, Gemini or your own server) and costs a little per minute."
        page.addView(option("Online, with a cloud provider", online, checked = { !useLocal() }) { chooseMode(local = false) })
        page.addView(note(AUDIO_NOTE))
        page.addView(note("You can change this any time in the settings."))
    }

    /** Writes the mode only when it changes; the service loads or frees the model itself. */
    private fun chooseMode(local: Boolean) {
        if (useLocal() != local) prefs().edit { put(Prefs.USE_LOCAL, local) }
        refresh()
    }

    private fun modelPage(page: LinearLayout) {
        page.addView(body("Tap a model to download and use it. The download continues if you go on."))
        val recommended = recommendedModelName(Locale.getDefault().language)
        for (model in MODEL_CATALOG) page.addView(modelRowView(modelRows, model, model.name == recommended))
        page.addView(note(MODELS_NOTE))
    }

    /** Next on the model page: a catalog model installed, or one on its way. */
    private fun catalogModelChosen(): Boolean {
        val running = ModelDownloader.activeDownloads().keys
        return MODEL_CATALOG.any { it.archive in running || ModelDownloader.isInstalled(this, it) }
    }

    private fun cloudPage(page: LinearLayout) {
        page.addView(body("Pick the provider that turns your speech into text and paste its API key. Your key stays on this phone."))
        providerChoice(page, CloudTask.TRANSCRIPTION)
        page.addView(note(CLOUD_NOTE))
    }

    private fun pathsPage(page: LinearLayout) {
        page.addView(body("Pick the floating button, keyboard voice typing, or both. You can change this later by running the assistant again."))
        page.addView(option(
            "Floating button",
            "A small button sits over the text field. This path needs the accessibility service.",
            checked = { paths() == InputPaths.FLOATING },
        ) { choosePaths(InputPaths.FLOATING) })
        page.addView(option(
            "Keyboard voice typing",
            "A keyboard microphone key opens Budgie. Turn this path on in Android keyboard settings.",
            checked = { paths() == InputPaths.KEYBOARD },
        ) { choosePaths(InputPaths.KEYBOARD) })
        page.addView(option(
            "Both",
            "Use the floating button and keyboard voice typing.",
            checked = { paths() == InputPaths.BOTH },
        ) { choosePaths(InputPaths.BOTH) })
        page.addView(note("Budgie has no in-app switch for keyboard voice typing. Android keyboard settings are the only enable control."))
    }

    private fun choosePaths(paths: InputPaths) {
        if (prefs()[Prefs.INPUT_PATHS] != paths.stored || !prefs().contains(Prefs.INPUT_PATHS.key)) {
            prefs().edit { put(Prefs.INPUT_PATHS, paths.stored) }
        }
        openStep(SetupStep.PATHS, keepPosition = true)
    }

    private fun keyboardPage(page: LinearLayout) {
        page.addView(body("Turn on Keyboard voice typing in Android keyboard settings. Budgie has no in-app switch for this path."))
        val turnOn = reportAsButton(settingsRow("Turn on keyboard voice typing", "", icon = R.drawable.ic_sym_mic) {
            openKeyboardVoiceTypingSettings()
        })
        val state = turnOn.subtitle()
        page.addView(turnOn)
        onRefresh {
            state.text = keyboardVoiceTypingRowSubtitle(VoiceInputMethodService.isEnabled(this))
            state.isVisible = true
        }
        page.addView(note(KEYBOARD_VOICE_TYPING_WARNING))
    }

    private fun accessibilityPage(page: LinearLayout) {
        page.addView(body(AccessibilityDisclosure.TEXT))
        val agree = MaterialCheckBox(this)
        agree.setText(R.string.i_agree)
        // Ticking gives consent and unticking takes it back, right on the page that shows the disclosure.
        agree.setOnCheckedChangeListener { _, ticked -> followAgreement(ticked) }
        page.addView(agree, LinearLayout.LayoutParams(LP_WRAP, LP_WRAP).apply {
            marginStart = dp(24)
            bottomMargin = dp(8)
        })

        val restricted = reportAsButton(settingsRow(
            "1. Allow restricted settings", "Open App info, tap ⋮ in the top right, choose \"Allow restricted settings\"",
            icon = R.drawable.ic_sym_lock,
        ) { AccessibilityDisclosure.openAppInfo(this) })
        val restrictedNote = note(RESTRICTED_NOTE)
        val turnOn = reportAsButton(settingsRow(turnOnTitle(false), "", icon = R.drawable.ic_sym_accessibility_new) { openServiceSettings() })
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
            turnOnHeading.text = turnOnTitle(withRestricted)
            turnOnState.text = assistantServiceSubtitle(shown)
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
            toast("Please read and agree first")
            return
        }
        AccessibilityDisclosure.openSettings(this)
    }

    private fun donePage(page: LinearLayout) {
        page.addView(appIcon())
        val text = body("")
        page.addView(text)
        page.addView(sectionHeader("Optional"))
        val cleanup = reportAsButton(settingsRow("AI cleanup", "", icon = R.drawable.ic_sym_auto_awesome) { openStep(SetupStep.CLEANUP) })
        val cleanupState = cleanup.subtitle()
        page.addView(cleanup)
        val maker = KeepRunningScreens.current()
        val keepRunning = keepRunningSummary(maker.label, maker.maker != Maker.OTHER)
        page.addView(reportAsButton(settingsRow("Keep running", keepRunning, icon = R.drawable.ic_sym_battery_full) { openStep(SetupStep.BACKGROUND) }))
        onRefresh {
            val prefs = prefs()
            val mode = prefs.cleanupMode()
            val target = prefs.postProcessingTarget()
            val toDo = toDoTitles()
            text.text = donePageText(mode, target.isConfigured, toDo, paths())
            cleanupState.text = cleanupSummary(mode, target.provider?.label, target.isConfigured)
            cleanupState.isVisible = true
            retitle(doneTitle(toDo))
        }
    }

    /** The titles of the main screen's next steps, so both screens say the same. */
    private fun toDoTitles(): List<String> = nextSteps(readSetup()).map { it.title }

    private fun cleanupPage(page: LinearLayout) {
        page.addView(body(CLEANUP_TEXT))
        for ((mode, label) in Prefs.CLEANUP_CHOICES) {
            val title = if (mode == Prefs.CLEANUP_HOLD) "$label (recommended)" else label
            page.addView(option(title, Prefs.cleanupHint(mode), checked = { knownCleanupMode(shownCleanupMode()) == mode }) { pickCleanupMode(mode) })
        }
        if (shownCleanupMode() == Prefs.CLEANUP_NEVER) return
        page.addView(sectionHeader("Cleanup provider"))
        providerChoice(page, CloudTask.POST_PROCESSING)
    }

    /** The mode the cleanup page shows: its own pick, else the stored one. */
    private fun shownCleanupMode(): String = pickedMode ?: prefs().cleanupMode()

    /** Held until Done. The fields change with the mode (none for Never): typed keys go into the drafts, the page is rebuilt. */
    private fun pickCleanupMode(mode: String) {
        pickedMode = mode
        openStep(SetupStep.CLEANUP, keepPosition = true)
    }

    /**
     * Done on the cleanup page: saves the typed key for the provider shown, and only once that
     * lets the assistant go on writes the page's mode and provider (the proposal included).
     */
    private fun leaveCleanup(): Boolean {
        val mode = shownCleanupMode()
        val task = CloudTask.POST_PROCESSING
        // In Hold a missing key only leaves held dictations raw: no message for it.
        val saved = if (mode == Prefs.CLEANUP_NEVER) null else saveCloud(shownProvider(task), quiet = mode != Prefs.CLEANUP_ALWAYS)
        val verdict = cleanupNext(mode, saved)
        if (verdict == CleanupNext.STAY) return false
        val (proposal, prefSet) = cleanupProposal()
        val provider = cleanupProviderOnDone(mode, pickedProvider, prefSet, proposal)
        forgettingStaleThinkingLevel(task) {
            prefs().edit {
                pickedMode?.let { put(Prefs.CLEANUP_MODE, it) }
                provider?.let { putString(task.providerPref, it.prefValue) }
            }
        }
        if (verdict == CleanupNext.PROCEED_WITH_NOTE) {
            val missing = prefs().postProcessingTarget().missingSetup ?: "API key"
            toast("No $missing yet: held dictations are not cleaned up until you add it under AI services")
        }
        return true
    }

    private fun keepRunningPage(page: LinearLayout) {
        page.addView(body(KeepRunning.INTRO))
        page.addKeepRunningSteps()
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
            page.addView(option(provider.label, "", checked = { shownProvider(task) == provider }) { pickProvider(task, provider) })
        }
        val provider = shownProvider(task)
        val address = if (provider != CloudProvider.CUSTOM) null else {
            val start = restoredAddress ?: drafts.address() ?: storedAddress()
            textField("Server address", placeholder = "https://api.groq.com/openai/v1") { asAddressField(start) }.also {
                // An answer to the key question was about the address it asked for.
                it.input.doAfterTextChanged { keyAnswer = null }
                addField(page, it)
            }
        }
        val key = textField(keyLabel(provider)) { asKeyField(drafts.key(provider)) }
        addField(page, key)
        fields = PageFields(provider, key.input, address?.input)
    }

    /**
     * The fields follow the provider. On the cloud page it is written at once, as on every
     * settings page; the cleanup page holds it until Done.
     */
    private fun pickProvider(task: CloudTask, provider: CloudProvider) {
        if (task == CloudTask.POST_PROCESSING) pickedProvider = provider
        else forgettingStaleThinkingLevel(task) { prefs().edit { putString(task.providerPref, provider.prefValue) } }
        openStep(step, keepPosition = true)
    }

    private fun keyLabel(provider: CloudProvider?): String = when {
        provider == null -> "Pick a provider"
        savedKey(provider).isNotEmpty() -> "Key saved: paste a new one to replace it"
        provider == CloudProvider.CUSTOM -> "API key (optional)"
        else -> "${provider.label} API key"
    }

    private fun addField(page: LinearLayout, field: TextInputLayout) {
        page.addView(field, LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply { setMargins(dp(16), dp(12), dp(16), 0) })
    }

    /** Masked, kept out of the keyboard's memory and autofill; starts with the draft, never with the saved key. */
    private fun TextInputEditText.asKeyField(draft: String) {
        imeOptions = IME_FLAG_NO_PERSONALIZED_LEARNING
        importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
        // Masking last, and no setSingleLine after it, which would show the key. A password field is one line.
        inputType = TYPE_CLASS_TEXT or TYPE_TEXT_VARIATION_PASSWORD
        // Not the monospace a password field would switch to.
        typeface = Typeface.DEFAULT
        setText(draft)
        setSelection(draft.length)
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

    private fun storedAddress(): String = prefs().getString(CUSTOM_BASE_URL_PREF, null).orEmpty()

    private fun savedKey(provider: CloudProvider): String = cleanApiKey(prefs().getString(provider.keyPref, null).orEmpty())

    /**
     * [provider]'s target as far as setup goes (the model doesn't count there), whatever the
     * provider pref says: the cleanup page checks a provider it hasn't written yet.
     */
    private fun setupOf(provider: CloudProvider): CloudTarget =
        CloudTarget(provider, savedKey(provider), model = "", baseUrl = provider.fixedBaseUrl ?: normalizeBaseUrl(storedAddress()))

    /**
     * Stores what the page typed for [provider], the one it shows (docs/specs/02-cloud-requests.md):
     * a refused address stays, the custom key question is asked when no new key was typed (Next
     * runs again once it is answered), else key and address are saved in one edit. [quiet] leaves
     * out the messages about what is still missing. The provider pref isn't written here.
     */
    private fun saveCloud(provider: CloudProvider?, quiet: Boolean): CloudSave {
        if (provider == null) {
            if (!quiet) toast("Pick a provider")
            return CloudSave.INCOMPLETE
        }
        val own = fields?.takeIf { it.provider == provider }
        val typedKey = own?.key?.text?.toString()?.trim().orEmpty()
        val typedAddress = if (provider == CloudProvider.CUSTOM) own?.address?.text?.toString()?.trim() else null
        var removeKey = false
        if (typedAddress != null) {
            customAddressError(typedAddress)?.let { reason ->
                toast(reason)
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
        prefs().edit {
            if (typedKey.isNotEmpty()) putString(provider.keyPref, typedKey)
            if (typedAddress != null) {
                if (typedAddress.isEmpty()) remove(CUSTOM_BASE_URL_PREF) else putString(CUSTOM_BASE_URL_PREF, typedAddress)
            }
            if (removeKey) remove(CloudProvider.CUSTOM.keyPref)
        }
        keyAnswer = null
        // The drafts let go of it when the page is left or rebuilt: the fields still show it.
        own?.stored = true
        // Outside the edit: the permission dialog can pause this screen.
        typedAddress?.let { requestLocalNetworkFor(it) }
        val target = setupOf(provider)
        if (target.isConfigured) return CloudSave.SAVED
        if (!quiet) {
            val keyMissing = target.missingSetup == "${provider.label} API key"
            toast(if (keyMissing) "Paste your ${provider.label} API key" else "Enter the server address")
        }
        return CloudSave.INCOMPLETE
    }

    companion object Extras {
        /** The intent extra with the name of the step to start at; read only without saved state. */
        const val EXTRA_STEP: String = "setup_step"

        private const val STATE_STEP = "step"
        private const val STATE_ADDRESS = "address"
        private const val STATE_PICKED_MODE = "picked_cleanup_mode"
        private const val STATE_PICKED_PROVIDER = "picked_cleanup_provider"
        private const val NEXT = "Next"

        private val WELCOME_TEXT = listOf(
            "Budgie lets you dictate into almost any app, without changing your keyboard.",
            "• A small button appears while you type in a text field.\n• Tap it, speak, and tap again: your words appear in the field.",
            "This assistant sets up the microphone, where your speech is turned into text, and the path you dictate with. You can pick the floating button, keyboard voice typing, or both. AI cleanup and the settings that keep Budgie running come at the end, if you want them. It takes about two minutes.",
        ).joinToString("\n\n")

        private const val AUDIO_NOTE = "Offline: your recording stays on this phone. Online: Budgie sends your recording " +
            "to the provider you pick. AI cleanup and translation send the text, not the recording, to the provider you pick."

        private const val MODELS_NOTE = "Parakeet 0.6B and Ultra understand English and 24 more European languages; Whisper 99 languages; Parakeet 110M and Moonshine English only."

        private val CLOUD_NOTE = listOf(
            "OpenAI: platform.openai.com → API keys. OpenRouter: openrouter.ai → Keys (many models, one key). Gemini: aistudio.google.com (the same key as for cleanup). Custom: any OpenAI-compatible server, e.g. Groq or a Whisper server on your computer.",
            "Claude (Anthropic) is for AI cleanup and translation only. Pick it for AI cleanup on the last page of this assistant, or later under AI cleanup.",
        ).joinToString("\n\n")

        private const val RESTRICTED_NOTE = "Only needed if you installed the APK yourself. If the ⋮ menu doesn't offer it, go on with step 2: some Android versions show it only after Android has refused once (\"App was denied access\")."

        private const val CLEANUP_TEXT = "A language model can clean up your dictation: punctuation, capitalization, grammar and misheard words. It keeps your language. This sends the text (not the audio) to a cloud provider."
    }
}
