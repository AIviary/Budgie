package io.github.oorgalorg.budgie

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.inputmethod.EditorInfo
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.OnBackPressedCallback
import androidx.core.app.ActivityCompat
import androidx.core.content.edit
import io.github.oorgalorg.budgie.Prefs.cleanupMode
import io.github.oorgalorg.budgie.Prefs.modelName
import io.github.oorgalorg.budgie.Prefs.useLocal
import com.google.android.material.R as MR
import com.google.android.material.button.MaterialButton
import com.google.android.material.checkbox.MaterialCheckBox
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.radiobutton.MaterialRadioButton
import com.google.android.material.textfield.TextInputEditText
import java.util.Locale

internal enum class SetupStep { WELCOME, MICROPHONE, MODE, LOCAL_MODEL, CLOUD, CLEANUP, ACCESSIBILITY, BACKGROUND, DONE }

internal fun parseSetupStep(name: String?): SetupStep =
    SetupStep.entries.firstOrNull { it.name == name } ?: SetupStep.WELCOME

internal fun visibleSetupSteps(useLocal: Boolean): List<SetupStep> = SetupStep.entries.filter {
    when (it) {
        SetupStep.LOCAL_MODEL -> useLocal
        SetupStep.CLOUD -> !useLocal
        else -> true
    }
}

internal fun resolveSetupStep(current: SetupStep, useLocal: Boolean): SetupStep = when {
    current == SetupStep.LOCAL_MODEL && !useLocal -> SetupStep.CLOUD
    current == SetupStep.CLOUD && useLocal -> SetupStep.LOCAL_MODEL
    else -> current
}

internal fun nextSetupStep(current: SetupStep, useLocal: Boolean): SetupStep? {
    val steps = visibleSetupSteps(useLocal)
    return steps.getOrNull(steps.indexOf(resolveSetupStep(current, useLocal)) + 1)
}

internal fun previousSetupStep(current: SetupStep, useLocal: Boolean): SetupStep? {
    val steps = visibleSetupSteps(useLocal)
    return steps.getOrNull(steps.indexOf(resolveSetupStep(current, useLocal)) - 1)
}

internal fun setupStepNumber(current: SetupStep, useLocal: Boolean): Int {
    val steps = visibleSetupSteps(useLocal)
    return steps.indexOf(resolveSetupStep(current, useLocal)) + 1
}

/**
 * The model the assistant marks "(recommended)": the small English model on a phone set to
 * English, else the multilingual Parakeet. A test checks that the catalog has both names.
 */
internal fun recommendedModelName(language: String): String =
    if (language == "en") "Parakeet 110M" else "Parakeet 0.6B"

/** The sizes of the smallest and the largest model the assistant offers, as "min–max" in MB. */
internal fun downloadSizeRangeMb(): String {
    val sizes = MODEL_CATALOG.filter { !it.legacy }.map { it.sizeMb }
    return "${sizes.min()}–${sizes.max()}"
}

/**
 * Holds a typed cleanup key across a setup-wizard rebuild.
 * A cleanup-mode change calls [capture], then rebuilds, then [restoredKey].
 * A provider change calls [discard], so the typed key does not move to the new provider.
 * Leaving the cleanup step also discards the draft.
 * [capture] with a null field leaves that draft as it is, so Never keeps a typed key.
 */
internal class SetupWizardKeyDraft {
    var key: String? = null
        private set
    var address: String? = null
        private set
    var restore: Boolean = false
        private set

    fun capture(keyText: String?, addressText: String?) {
        keyText?.let { key = it }
        addressText?.let { address = it }
        restore = true
    }

    fun discard() {
        key = null
        address = null
        restore = false
    }

    fun leaveStep(step: SetupStep) {
        if (step != SetupStep.CLEANUP) discard()
    }

    fun restoredKey(): String = if (restore) key.orEmpty() else ""

    fun restoredAddress(): String = if (restore) address.orEmpty() else ""
}

/**
 * First-run setup: explains the app, then walks through the microphone permission, offline or
 * online transcription, a model or a provider with its key, AI cleanup, the accessibility
 * service (with the disclosure Google Play requires), and the phone maker's settings that keep it
 * running. Every choice is written to the same prefs
 * the settings screens use, so the assistant can be run again at any time.
 */
class SetupWizardActivity : SettingsScreen() {

    private var step = SetupStep.WELCOME
    /** Where the progress bar stood on the previous step, so it can move from there. */
    private var shownProgress = 0

    private val useLocal get() = prefs().useLocal()

    /** Download progress arrives once per percent; only the model step shows it. */
    private val downloadListener: (Model, DownloadState) -> Unit = { _, _ ->
        runOnUiThread { if (step == SetupStep.LOCAL_MODEL) refresh() }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        step = resolveSetupStep(parseSetupStep(savedInstanceState?.getString("step")), useLocal)
        restoredAddress = savedInstanceState?.getString("address")
        restoredAgree = savedInstanceState?.takeIf { it.containsKey("agree") }?.getBoolean("agree")
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                val previous = previousStep()
                if (previous == null) finish() else show(previous)
            }
        })
        show(step)
        // Only for the step that was on screen; a later visit shows the stored values.
        restoredAddress = null
        restoredAgree = null
    }

    /**
     * What was typed on the step when the screen was recreated (rotation, dark mode): the server
     * address and "I agree". Never the API key, which must not be written to saved state.
     */
    private var restoredAddress: String? = null
    private var restoredAgree: Boolean? = null
    private var agreeBox: MaterialCheckBox? = null

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putString("step", step.name)
        // Null unless the step on screen has the field: show clears it for each page.
        addressInput?.text?.toString()?.let { outState.putString("address", it) }
        if (step == SetupStep.ACCESSIBILITY) agreeBox?.let { outState.putBoolean("agree", it.isChecked) }
    }

    override fun onResume() {
        ModelDownloader.addListener(downloadListener)
        // Coming back from the accessibility settings: show whether the service now runs.
        WhisperAccessibilityService.onRunningChanged = { refresh() }
        val resolved = resolveSetupStep(step, useLocal)
        if (resolved != step) show(resolved)
        super.onResume()
    }

    override fun onPause() {
        ModelDownloader.removeListener(downloadListener)
        WhisperAccessibilityService.onRunningChanged = null
        super.onPause()
    }

    override fun onRequestPermissionsResult(c: Int, p: Array<String>, r: IntArray) {
        super.onRequestPermissionsResult(c, p, r); refresh()
        // After two denials Android answers "denied" without a prompt, and the row would do nothing:
        // app info is where the permission can still be given.
        val mic = p.indexOf(Manifest.permission.RECORD_AUDIO)
        if (c == 1 && mic >= 0 && r.getOrNull(mic) == PackageManager.PERMISSION_DENIED &&
            !ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.RECORD_AUDIO)
        ) {
            toast("Allow the microphone under Permissions")
            AccessibilityDisclosure.openAppInfo(this)
        }
    }

    // --- Navigation ---

    /** Local mode skips the cloud step and vice versa. */
    private fun visibleSteps() = visibleSetupSteps(useLocal)

    private fun nextStep() = nextSetupStep(step, useLocal)
    private fun previousStep() = previousSetupStep(step, useLocal)

    private fun show(newStep: SetupStep) {
        step = resolveSetupStep(newStep, useLocal)
        // The page about to be built sets its own fields; the previous page's are gone.
        keyInput = null
        addressInput = null
        cleanupDraft.leaveStep(step)
        // API keys are typed on the cloud and cleanup steps: keep them out of screenshots.
        if (step == SetupStep.CLOUD || step == SetupStep.CLEANUP) window.addFlags(WindowManager.LayoutParams.FLAG_SECURE)
        else window.clearFlags(WindowManager.LayoutParams.FLAG_SECURE)
        when (step) {
            SetupStep.WELCOME -> welcome()
            SetupStep.MICROPHONE -> microphone()
            SetupStep.MODE -> mode()
            SetupStep.LOCAL_MODEL -> localModel()
            SetupStep.CLOUD -> cloud()
            SetupStep.CLEANUP -> cleanup()
            SetupStep.ACCESSIBILITY -> accessibility()
            SetupStep.BACKGROUND -> background()
            SetupStep.DONE -> done()
        }
        refresh()
        // A new page shows its choices as they are, without the radio buttons' check animation.
        window.decorView.jumpDrawablesToCurrentState()
        shownStep = step
    }

    /** The step on screen; a choice on a page shows the same step again, scrolled where it was. */
    private var shownStep: SetupStep? = null

    private fun finishSetup() {
        prefs().edit { putBoolean(Prefs.SETUP_DONE, true) }
        finish()
    }

    /** What the Next button of the page on screen does; a question that interrupted it runs it again. */
    private var pressNext: (() -> Unit)? = null

    /** Progress at the top, the step's content, and Back / Next in a bar at the bottom. */
    private fun page(title: String, nextLabel: String = "Next", onNext: () -> Boolean = { true }, content: LinearLayout.() -> Unit) {
        val steps = visibleSteps()
        val number = setupStepNumber(step, useLocal)
        val buttons = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(24), dp(12), dp(24), dp(16))
            if (previousStep() != null) {
                addView(MaterialButton(this@SetupWizardActivity, null, MR.attr.materialButtonOutlinedStyle).apply {
                    text = getString(R.string.back)
                    setOnClickListener { previousStep()?.let { show(it) } }
                })
            }
            addView(View(this@SetupWizardActivity), LinearLayout.LayoutParams(0, 0, 1f))
            val advance = {
                if (onNext()) {
                    val next = nextStep()
                    if (next == null) finishSetup() else show(next)
                }
            }
            pressNext = advance
            addView(MaterialButton(this@SetupWizardActivity).apply {
                text = nextLabel
                setOnClickListener { advance() }
            })
        }
        setScreen(title, bottomBar = buttons, keepPosition = step == shownStep) {
            addView(LinearProgressIndicator(this@SetupWizardActivity).apply {
                max = steps.size
                progress = shownProgress.coerceIn(0, steps.size)
                post { setProgressCompat(number, true) }
                // The note below says the same in words; TalkBack would read it twice.
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }, LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply { setMargins(dp(32), dp(4), dp(32), dp(4)) })
            addView(note("Step $number of ${steps.size}"))
            content()
        }
        shownProgress = number
    }

    private fun text(body: String) = TextView(this).apply {
        text = body
        setTextAppearance(MR.style.TextAppearance_Material3_BodyLarge)
        setTextColor(attrColor(MR.attr.colorOnSurface))
        setPadding(dp(32), dp(8), dp(32), dp(8))
        setLineSpacing(0f, 1.15f)
    }

    /** The app icon, large, at the top of the first and last step. */
    private fun budgie() = FrameLayout(this).apply {
        addView(ImageView(this@SetupWizardActivity).apply {
            setImageResource(R.drawable.ic_launcher_foreground)
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(getColor(R.color.budgie_navy))
            }
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }, FrameLayout.LayoutParams(dp(120), dp(120), Gravity.CENTER))
        setPadding(0, dp(16), 0, dp(16))
    }

    /** A radio option row; [selected] is re-read on every refresh. */
    private fun option(title: String, subtitle: String, selected: () -> Boolean, onSelect: () -> Unit): LinearLayout {
        val radio = MaterialRadioButton(this).apply {
            isClickable = false
        }
        onRefresh { radio.isChecked = selected() }
        return settingsRow(title, subtitle, radio) { onSelect(); refresh() }
    }

    // --- Steps ---

    private fun welcome() = page("Welcome", nextLabel = "Start setup") {
        addView(budgie())
        addView(text(
            "Budgie lets you dictate into almost any app, without changing your keyboard.\n\n" +
                "• A small button appears while you type in a text field.\n" +
                "• Tap it, speak, tap again: your words appear in the text field.\n" +
                "• Hold it instead to have AI clean up punctuation and grammar.\n\n" +
                "This assistant sets up the microphone, where your speech is turned into text, " +
                "optional AI cleanup, the permission to insert text, and your phone's settings that keep " +
                "Budgie running. It takes about two minutes."
        ))
        addView(settingsRow("Skip setup", "Set everything up yourself in the settings", icon = R.drawable.ic_sym_tune) { finishSetup() })
    }

    private fun microphone() = page("Microphone") {
        addView(text("Budgie records only while you dictate: from your tap until your second tap."))
        val status = settingsRow("Allow microphone", "", icon = R.drawable.ic_sym_mic) {
            ActivityCompat.requestPermissions(this@SetupWizardActivity, arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        }
        val sub = status.subtitle()
        onRefresh {
            sub.visibility = View.VISIBLE
            sub.text = if (hasPerm(Manifest.permission.RECORD_AUDIO)) "Allowed" else "Tap to allow"
        }
        addView(status)
    }

    private fun mode() = page("Offline or online?") {
        addView(text("Where should your speech be turned into text?"))
        addView(option(
            "Offline, on this phone",
            "Private and free. Needs a one-time download of ${downloadSizeRangeMb()} MB. Very good for English and other European languages.",
            selected = { useLocal },
        ) { setLocal(true) })
        addView(option(
            "Online, with a cloud provider",
            "Highest accuracy for many languages and no download. Needs an API key (OpenAI, OpenRouter, Gemini or your own server) and costs a little per minute.",
            selected = { !useLocal },
        ) { setLocal(false) })
        addView(note("You can change this any time in the settings."))
    }

    private fun setLocal(local: Boolean) {
        if (local == useLocal) return // a reload frees and loads the model again
        prefs().edit { putBoolean(Prefs.USE_LOCAL, local) }
        WhisperAccessibilityService.instance?.reloadModel()
    }

    private fun localModel() = page("Choose a model", onNext = {
        val installed = MODEL_CATALOG.any { ModelDownloader.isInstalled(this, it) || ModelDownloader.state(it) != null }
        if (!installed) toast("Download a model first, or go back and choose online")
        installed
    }) {
        addView(text("Tap a model to download and use it. The download continues if you go on."))
        val recommended = recommendedModelName(Locale.getDefault().language)
        for (model in MODEL_CATALOG.filter { !it.legacy }) addView(modelOption(model, model.name == recommended))
        addView(note("Parakeet 0.6B and Ultra understand English and 24 more European languages; Whisper 99 languages; Parakeet 110M and Moonshine English only."))
    }

    private fun modelOption(model: Model, recommended: Boolean): LinearLayout {
        val progress = LinearProgressIndicator(this).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, dp(4)).apply { topMargin = dp(8) }
        }
        val title = if (recommended) "${model.name} (recommended)" else model.name
        // A model that is still downloading shows as picked; it is selected once it is installed
        // (ModelDownloader.selectWhenDone), and the current model stays in use until then.
        val row = option(title, "", selected = { (ModelDownloader.pendingSelection() ?: prefs().modelName()) == model.archive }) {
            if (ModelDownloader.isInstalled(this, model)) {
                ModelDownloader.clearPendingSelection()
                if (prefs().modelName() != model.archive) {
                    prefs().edit { putString(Prefs.MODEL_NAME, model.archive) }
                    WhisperAccessibilityService.instance?.reloadModel()
                }
            } else {
                if (Build.VERSION.SDK_INT >= 33 && !hasPerm(Manifest.permission.POST_NOTIFICATIONS)) {
                    ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
                }
                // False if it is already downloading: picking it again still asks for it.
                DownloadService.start(this, model)
                ModelDownloader.selectWhenDone(model)
            }
        }
        row.textColumn().addView(progress)
        val sub = row.subtitle()
        onRefresh {
            sub.visibility = View.VISIBLE
            val download = ModelDownloader.state(model)
            progress.visibility = if (download != null) View.VISIBLE else View.GONE
            sub.text = when {
                download is DownloadState.Downloading -> {
                    progress.isIndeterminate = false
                    progress.progress = (download.progress * 100).toInt()
                    "Downloading: ${(download.progress * 100).toInt()}%"
                }
                download is DownloadState.Extracting -> { progress.isIndeterminate = true; "Installing…" }
                ModelDownloader.isInstalled(this, model) -> "Installed · ${model.languages}"
                else -> "${model.sizeMb} MB · ${model.languages}"
            }
        }
        return row
    }

    private fun cloud() = page("Cloud provider", onNext = { saveCloud(CloudTask.TRANSCRIPTION) == CloudSave.SAVED }) {
        addView(text("Pick the provider that turns your speech into text and paste its API key. Your key stays on this phone."))
        providerOptions(CloudTask.TRANSCRIPTION)
        keyFields(CloudTask.TRANSCRIPTION)
        addView(note(
            "OpenAI: platform.openai.com → API keys. OpenRouter: openrouter.ai → Keys (many models, one key). " +
                "Gemini: aistudio.google.com (the same key as for cleanup). " +
                "Custom: any OpenAI-compatible server, e.g. Groq or a Whisper server on your computer.\n\n" +
                "Claude (Anthropic) is for AI cleanup and translation only. " +
                "Select Claude for AI cleanup in the next step, or later under AI cleanup, then Translation."
        ))
    }

    private fun cleanup() = page("AI cleanup", onNext = {
        when (prefs().cleanupMode()) {
            Prefs.CLEANUP_NEVER -> true
            Prefs.CLEANUP_ALWAYS -> saveCloud(CloudTask.POST_PROCESSING) == CloudSave.SAVED
            // Holding without a key just inserts the raw text, so a key can be added later.
            else -> when (saveCloud(CloudTask.POST_PROCESSING, quiet = true)) {
                CloudSave.SAVED -> true
                // What was typed was not saved: stay, so it can be corrected.
                CloudSave.REFUSED -> false
                CloudSave.INCOMPLETE -> {
                    val missing = prefs().postProcessingTarget().missingSetup
                    toast("No $missing yet: held dictations are not cleaned up until you add it under API keys")
                    true
                }
            }
        }
    }) {
        addView(text(
            "A language model can clean up your dictation: punctuation, capitalization, grammar and " +
                "misheard words. It keeps your language. This sends the text (not the audio) to a cloud provider."
        ))
        for ((mode, label) in Prefs.CLEANUP_CHOICES) {
            val subtitle = when (mode) {
                Prefs.CLEANUP_HOLD -> "Tap the button for a plain dictation, hold it for one with cleanup (recommended)"
                Prefs.CLEANUP_ALWAYS -> "Every dictation is cleaned up"
                else -> "Dictations are inserted as recognized"
            }
            addView(option(label, subtitle, selected = { prefs().cleanupMode() == mode }) {
                // Rebuild the page, but keep a typed key. The mode change does not change the provider.
                cleanupDraft.capture(keyInput?.text?.toString(), addressInput?.text?.toString())
                prefs().edit { putString(Prefs.CLEANUP_MODE, mode) }
                // The provider and key fields below only matter with cleanup.
                show(SetupStep.CLEANUP)
            })
        }
        if (prefs().cleanupMode() != Prefs.CLEANUP_NEVER) {
            if (!useLocal && !prefs().contains(CloudTask.POST_PROCESSING.providerPref)) {
                // Online users most likely want the same service for cleanup.
                forgettingStaleThinkingLevel(CloudTask.POST_PROCESSING) {
                    // Without a transcription provider the cleanup pref stays unset (OpenAI, the default).
                    val same = prefs().transcriptionTarget().provider
                    if (same != null) prefs().edit { putString(CloudTask.POST_PROCESSING.providerPref, same.prefValue) }
                }
            }
            addView(sectionHeader("Cleanup provider"))
            providerOptions(CloudTask.POST_PROCESSING)
            keyFields(CloudTask.POST_PROCESSING)
        }
    }

    private fun accessibility() = page("Insert text into apps") {
        addView(text(AccessibilityDisclosure.TEXT))
        val agree = MaterialCheckBox(this@SetupWizardActivity).apply {
            text = getString(R.string.i_agree)
            isChecked = restoredAgree ?: AccessibilityDisclosure.hasConsent(this@SetupWizardActivity)
            layoutParams = LinearLayout.LayoutParams(LP_WRAP, LP_WRAP).apply { marginStart = dp(24); bottomMargin = dp(8) }
        }
        agreeBox = agree
        addView(agree)
        // Apps installed from a file need "Allow restricted settings" before Android lets the
        // service be switched on, so that comes first.
        addView(settingsRow("1. Allow restricted settings", "Open App info, tap ⋮ in the top right, choose \"Allow restricted settings\"") {
            AccessibilityDisclosure.openAppInfo(this@SetupWizardActivity)
        })
        addView(note(
            "Only needed if you installed the APK yourself. If the ⋮ menu doesn't offer it, go on with step 2: " +
                "some Android versions show it only after Android has refused once (\"App was denied access\")."
        ))
        val open = settingsRow("2. Turn on Budgie", "") {
            if (!agree.isChecked) { toast("Please read and agree first"); return@settingsRow }
            AccessibilityDisclosure.giveConsent(this@SetupWizardActivity)
            AccessibilityDisclosure.openSettings(this@SetupWizardActivity)
        }
        val sub = open.subtitle()
        onRefresh {
            sub.visibility = View.VISIBLE
            sub.text = if (WhisperAccessibilityService.instance != null) "On"
                else "Opens the accessibility settings: find \"Budgie\" under installed apps and turn it on"
        }
        addView(open)
    }

    private fun background() = page("Keep running") {
        addView(text(BackgroundSettingsActivity.BACKGROUND_INTRO))
        addBackgroundSteps()
    }

    private fun done() = page("All set", nextLabel = "Finish") {
        addView(budgie())
        addView(text(
            "Open any app and tap into a text field. The Budgie button appears next to the keyboard.\n\n" +
                "• Tap: dictate. Tap again to stop.\n" +
                "• Hold: dictate with AI cleanup (the button turns purple).\n" +
                "• Orange button: something went wrong. Tap to retry, or tap the ✕ next to it to discard.\n\n" +
                "The status at the top of the settings tells you if anything is still missing. " +
                "You can run this assistant again from the settings."
        ))
    }

    // --- Cloud helpers ---

    private fun LinearLayout.providerOptions(task: CloudTask) {
        for (provider in task.providers) {
            addView(option(provider.label, "", selected = { prefs().cloudTarget(task).provider == provider }) {
                // Each provider has its own saved key. Do not keep a key typed for the previous one.
                cleanupDraft.discard()
                forgettingStaleThinkingLevel(task) { prefs().edit { putString(task.providerPref, provider.prefValue) } }
                show(step)
            })
        }
    }

    private var keyInput: TextInputEditText? = null
    private var addressInput: TextInputEditText? = null
    private val cleanupDraft = SetupWizardKeyDraft()

    /** Key field (masked, never prefilled) and, for a custom server, the address. */
    private fun LinearLayout.keyFields(task: CloudTask) {
        val target = prefs().cloudTarget(task)
        addressInput = if (target.provider == CloudProvider.CUSTOM) textField("Server address", placeholder = "https://api.groq.com/openai/v1") {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_URI
            isSingleLine = true
            setText(restoredAddress ?: prefs().getString(CUSTOM_BASE_URL_PREF, ""))
        }.also { addView(it, fieldParams()) }.input else null
        keyInput = textField(when {
            target.apiKey.isNotBlank() -> "Key saved: paste a new one to replace it"
            target.provider == null -> "Pick a provider"
            target.provider == CloudProvider.CUSTOM -> "API key (optional)"
            else -> "${target.provider.label} API key"
        }) {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            typeface = Typeface.DEFAULT // a password field would otherwise switch to monospace
            imeOptions = EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
            importantForAutofill = View.IMPORTANT_FOR_AUTOFILL_NO
            // No isSingleLine: it replaces the password transformation and shows the key.
            // Password input is one line already.
        }.also { addView(it, fieldParams()) }.input
        if (task == CloudTask.POST_PROCESSING) {
            val typed = cleanupDraft.restoredKey()
            if (typed.isNotEmpty()) {
                keyInput?.setText(typed)
                keyInput?.setSelection(typed.length)
            }
            val address = cleanupDraft.restoredAddress()
            if (address.isNotEmpty()) {
                addressInput?.setText(address)
                addressInput?.setSelection(address.length)
            }
        }
    }

    private fun fieldParams() = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
        marginStart = dp(16); marginEnd = dp(16); topMargin = dp(12)
    }

    /** How [saveCloud] ended. */
    private enum class CloudSave {
        /** Stored, and the provider is ready. */
        SAVED,
        /** Stored, but something is still missing (`CloudTarget.missingSetup` says what). */
        INCOMPLETE,
        /**
         * Nothing was stored: an address that can't be saved (a message said why), or the
         * question about the saved custom key is open and runs Next again once answered.
         */
        REFUSED,
    }

    /** Store what was typed. Anything but [CloudSave.SAVED] means the provider isn't usable yet. */
    private fun saveCloud(task: CloudTask, quiet: Boolean = false): CloudSave {
        // A stored provider this version doesn't know: nothing to save until one is picked.
        val provider = prefs().cloudTarget(task).provider
        if (provider == null) {
            if (!quiet) toast("Pick a provider")
            return CloudSave.INCOMPLETE
        }
        val address = addressInput?.text?.toString()?.trim()
        val typedKey = keyInput?.text?.toString()?.trim().orEmpty()
        if (address != null) {
            customAddressError(address)?.let { reason ->
                toast(reason) // even when quiet: what was typed is not saved
                return CloudSave.REFUSED
            }
            // A key typed below replaces the saved one anyway; otherwise ask before it goes to another host.
            val stored = prefs().getString(CUSTOM_BASE_URL_PREF, null).orEmpty()
            val keySaved = cleanApiKey(prefs().getString(provider.keyPref, null).orEmpty()).isNotEmpty()
            if (typedKey.isEmpty() && customKeyNeedsConfirmation(stored, address, keySaved)) {
                askAboutCustomKey(stored, address) { removeKey ->
                    prefs().edit {
                        putString(CUSTOM_BASE_URL_PREF, address)
                        if (removeKey) remove(provider.keyPref)
                    }
                    pressNext?.invoke()
                }
                return CloudSave.REFUSED
            }
        }
        prefs().edit {
            if (typedKey.isNotEmpty()) putString(provider.keyPref, typedKey)
            if (address != null) putString(CUSTOM_BASE_URL_PREF, address)
        }
        if (address != null) requestLocalNetworkFor(address)
        val target = prefs().cloudTarget(task)
        if (!target.isConfigured) {
            if (!quiet) toast(if (target.baseUrl.isBlank()) "Enter the server address" else "Paste your ${provider.label} API key")
            return CloudSave.INCOMPLETE
        }
        return CloudSave.SAVED
    }
}
