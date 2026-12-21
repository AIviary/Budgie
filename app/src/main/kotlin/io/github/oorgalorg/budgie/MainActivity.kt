package io.github.oorgalorg.budgie

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.Button
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.app.ActivityCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import io.github.oorgalorg.budgie.Prefs.cleanupMode
import io.github.oorgalorg.budgie.Prefs.language
import io.github.oorgalorg.budgie.Prefs.modelName
import io.github.oorgalorg.budgie.Prefs.translationLanguages
import io.github.oorgalorg.budgie.Prefs.useLocal
import com.google.android.material.R as MR
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.radiobutton.MaterialRadioButton

/**
 * The main settings screen: status, setup, transcription (cloud or local models) and cleanup.
 * Less common settings live on the sub-screens linked at the bottom.
 */
class MainActivity : SettingsScreen() {

    override val showsBackArrow = false

    private lateinit var statusCard: LinearLayout
    private lateinit var statusBadge: ImageView
    private lateinit var statusTitle: TextView
    private lateinit var statusSubtitle: TextView
    private lateinit var audioRowSub: TextView
    private lateinit var accRowSub: TextView
    private lateinit var cloudContainer: LinearLayout
    private lateinit var modelContainer: LinearLayout
    private lateinit var promptContainer: LinearLayout

    private val modelRows = mutableMapOf<String, ModelRowViews>()

    private data class ModelRowViews(
        val radio: MaterialRadioButton,
        val progress: LinearProgressIndicator,
        val subtitle: TextView,
        val dlBtn: MaterialButton,
        val deleteBtn: MaterialButton,
        val row: View,
    )

    private val downloadListener: (Model, DownloadState) -> Unit = { model, state ->
        runOnUiThread { onDownloadState(model, state) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        setScreen("Budgie") {
            addView(statusCard())

            // --- Setup ---
            addView(sectionHeader("Setup"))
            val audioRow = settingsRow("Microphone", "Checking…", icon = R.drawable.ic_sym_mic) {
                if (!hasPerm(Manifest.permission.RECORD_AUDIO)) {
                    ActivityCompat.requestPermissions(this@MainActivity, arrayOf(Manifest.permission.RECORD_AUDIO), MIC_ROW_REQUEST)
                }
            }
            audioRowSub = audioRow.subtitle()
            addView(audioRow)

            val accRow = settingsRow("Accessibility service", "Checking…", icon = R.drawable.ic_sym_accessibility_new) {
                openDisclosure()
            }
            accRowSub = accRow.subtitle()
            addView(accRow)
            addView(navRow(
                "Keep running", "Background and battery settings for ${BackgroundSettings.vendor().label}",
                BackgroundSettingsActivity::class.java, R.drawable.ic_sym_battery_full,
            ))

            // --- Transcription ---
            addView(sectionHeader("Transcription"))
            addView(toggleRow(
                "Use cloud transcription", "OpenAI, OpenRouter, Gemini or your own server", R.drawable.ic_sym_cloud,
                get = { !prefs().useLocal() },
            ) { cloud ->
                prefs().edit { putBoolean(Prefs.USE_LOCAL, !cloud) }
                // Loads the local model, or frees it in cloud mode.
                WhisperAccessibilityService.instance?.reloadModel()
            })
            addView(choiceRow(
                "Your language",
                Prefs.LANGUAGES,
                R.drawable.ic_sym_language,
                current = { prefs().language() },
                // The service reloads a local Whisper model when this pref changes.
                onPick = { prefs().edit { putString(Prefs.LANGUAGE, it) } },
            ))
            addView(note(
                "The language you speak. Used by Whisper and cloud transcription, and as the source when " +
                    "translating. Set it if short dictations come out in the wrong language. Parakeet always " +
                    "detects the language itself."
            ))

            cloudContainer = vertical(0).apply {
                addView(providerRow(CloudTask.TRANSCRIPTION, "Transcription provider"))
                addView(modelRow(CloudTask.TRANSCRIPTION, "Transcription model"))
            }
            addView(cloudContainer)

            val vocabularyRow = navRow("Vocabulary", "", VocabularyActivity::class.java, R.drawable.ic_sym_spellcheck)
            val vocabularySub = vocabularyRow.subtitle()
            onRefresh {
                val count = Vocabulary.parse(prefs().getString(Prefs.VOCABULARY, null)).entries.size
                vocabularySub.visibility = View.VISIBLE
                vocabularySub.text = if (count == 0) "Names and words to always spell your way"
                    else "$count ${if (count == 1) "word" else "words"}"
            }
            addView(vocabularyRow)

            modelContainer = vertical(0).apply {
                addView(sectionHeader("Local models"))
                for (m in MODEL_CATALOG) addView(buildModelRow(m))
                addView(note("Parakeet 110M and Moonshine understand English only."))
            }
            addView(modelContainer)

            // --- Cleanup ---
            addView(sectionHeader("AI cleanup"))
            addView(choiceRow(
                "Clean up with AI",
                Prefs.CLEANUP_CHOICES,
                R.drawable.ic_sym_auto_awesome,
                current = { prefs().cleanupMode() },
                onPick = { prefs().edit { putString(Prefs.CLEANUP_MODE, it) } },
            ))
            addView(note(
                "A language model fixes punctuation, grammar and recognition errors. " +
                    "Tap the button for a plain dictation; hold it to dictate with cleanup (the button turns purple)."
            ))
            val translationRow = navRow("Translation", "", TranslationSettingsActivity::class.java, R.drawable.ic_sym_translate)
            val translationSub = translationRow.subtitle()
            onRefresh {
                val selected = prefs().translationLanguages()
                translationSub.visibility = View.VISIBLE
                translationSub.text = if (selected.isEmpty()) "Hold, then slide onto a language: pick languages"
                    else "Hold, then slide onto: " + selected.joinToString(" · ") { it.uppercase() }
            }
            addView(translationRow)
            promptContainer = vertical(0).apply {
                addView(providerRow(CloudTask.POST_PROCESSING, "Cleanup and translation provider"))
                addView(modelRow(CloudTask.POST_PROCESSING, "Cleanup and translation model"))
                addView(geminiThinkingRow())
                val promptRow = navRow(
                    "Cleanup prompt", "", CleanupPromptsActivity::class.java, R.drawable.ic_sym_edit_note,
                )
                val promptSub = promptRow.subtitle()
                onRefresh {
                    promptSub.visibility = View.VISIBLE
                    promptSub.text = CleanupPrompts.load(prefs()).selectedName()
                }
                addView(promptRow)
            }
            addView(promptContainer)

            // --- More ---
            addView(sectionHeader("More settings"))
            addView(navRow("Setup assistant", "Walk through the setup again", SetupWizardActivity::class.java, R.drawable.ic_sym_rocket_launch))
            addView(navRow("API keys", "OpenAI, OpenRouter, Anthropic, Gemini and custom server", ApiKeysActivity::class.java, R.drawable.ic_sym_key))
            addView(navRow("Button & insertion", "When the button shows, vibration, edge glow, how text is inserted", ButtonSettingsActivity::class.java, R.drawable.ic_sym_touch_app))
            addView(navRow("Advanced", "CPU threads, memory, silence trimming, microphone", AdvancedSettingsActivity::class.java, R.drawable.ic_sym_tune))
            addView(settingsRow("About", "Budgie ${appVersion()} · based on evilknivel/phone-whisper", icon = R.drawable.ic_sym_info) {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, REPO_URL.toUri()))
                } catch (_: ActivityNotFoundException) {
                    toast("No browser installed")
                }
            })
        }

        // Once per opening of the screen, not again for every rotation.
        if (savedInstanceState == null) Thread { ModelDownloader.pruneInstalled(applicationContext) }.start()
        // Not again after a rotation or when the system recreates the screen: that would ask for the
        // microphone twice, or start a second assistant on top of the first. On first run the
        // assistant asks for the microphone in its own step.
        if (savedInstanceState == null && !startSetupOnFirstRun() && !hasPerm(Manifest.permission.RECORD_AUDIO)) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        }
        // Only on a fresh launch: a restore after process death, or a relaunch from recents,
        // still carries the extra (removeExtra changes only this process's copy).
        val fromHistory = intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0
        if (savedInstanceState == null && !fromHistory) openDisclosureIfAsked(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        openDisclosureIfAsked(intent)
    }

    /** The update notice opens this screen and then the accessibility disclosure. */
    private fun openDisclosureIfAsked(intent: Intent) {
        if (!intent.getBooleanExtra(UpdateNotice.EXTRA_OPEN_DISCLOSURE, false)) return
        intent.removeExtra(UpdateNotice.EXTRA_OPEN_DISCLOSURE)
        openDisclosure()
    }

    private fun openDisclosure() = AccessibilityDisclosure.open(this) { showDialog(it, DIALOG_DISCLOSURE) }

    override fun reopenDialog(tag: String, args: Bundle) =
        if (tag == DIALOG_DISCLOSURE) openDisclosure() else super.reopenDialog(tag, args)

    /** The installed models [onResume] has just listed, for the [refresh] that follows it. */
    private var resumeModels: List<String>? = null

    override fun onResume() {
        resumeModels = LocalTranscriber.availableModels(this)
        ensureModelSelected(installed = resumeModels!!)
        ModelDownloader.addListener(downloadListener)
        // The service often connects a moment after we return from the accessibility settings.
        WhisperAccessibilityService.onRunningChanged = { refresh() }
        PromptVocabularySync.onSettingsOpened(this)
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
        // app info is where the permission can still be given. Only for a tap on the row, not for
        // the request this screen makes when it opens.
        val mic = p.indexOf(Manifest.permission.RECORD_AUDIO)
        if (c == MIC_ROW_REQUEST && mic >= 0 && r.getOrNull(mic) == PackageManager.PERMISSION_DENIED &&
            !ActivityCompat.shouldShowRequestPermissionRationale(this, Manifest.permission.RECORD_AUDIO)
        ) {
            toast("Allow the microphone under Permissions")
            AccessibilityDisclosure.openAppInfo(this)
        }
    }

    /**
     * New installs start with the setup assistant. Installs that are already set up (from versions
     * before the assistant) are marked done instead of being walked through it again. Returns true
     * if the assistant was started.
     */
    private fun startSetupOnFirstRun(): Boolean {
        if (prefs().getBoolean(Prefs.SETUP_DONE, false)) return false
        // The service may connect a moment after this screen starts, so "switched on" is enough.
        val configured = accessibilityState() != AccessibilityState.OFF && (
            if (prefs().useLocal()) LocalTranscriber.availableModels(this).isNotEmpty()
            else prefs().transcriptionTarget().isConfigured
        )
        if (configured) prefs().edit { putBoolean(Prefs.SETUP_DONE, true) }
        else startActivity(Intent(this, SetupWizardActivity::class.java))
        return !configured
    }

    // --- Model rows ---

    private fun buildModelRow(model: Model): View {
        val radio = MaterialRadioButton(this).apply {
            isClickable = false
        }
        val dlBtn = MaterialButton(this, null, MR.attr.materialIconButtonFilledTonalStyle).apply {
            setIconResource(R.drawable.ic_sym_download)
            setOnClickListener {
                if (ModelDownloader.state(model) != null) ModelDownloader.cancel(model) else onModelAction(model)
            }
        }
        val deleteBtn = MaterialButton(this, null, MR.attr.materialIconButtonStyle).apply {
            setIconResource(R.drawable.ic_sym_delete)
            iconTint = ColorStateList.valueOf(attrColor(MR.attr.colorOnSurfaceVariant))
            contentDescription = "Delete ${model.name}"
            setOnClickListener { confirmDelete(model) }
        }

        val progress = LinearProgressIndicator(this).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, dp(4)).apply {
                topMargin = dp(8)
            }
        }

        val rightContainer = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(dlBtn)
            addView(deleteBtn)
            addView(radio)
        }

        val row = settingsRow(model.name, modelSummary(model), rightContainer) {
            onModelAction(model)
        }

        val textContainer = row.textColumn()
        textContainer.addView(progress)

        modelRows[model.archive] = ModelRowViews(
            radio, progress, textContainer.findViewWithTag("subtitle"), dlBtn, deleteBtn, row
        )
        onRefresh { refreshCard(model) }

        return row
    }

    private fun modelSummary(model: Model) = "${model.quality} · ${model.sizeMb} MB\n${model.languages}"

    private fun onModelAction(model: Model) {
        if (model.archive in deleting) return
        if (ModelDownloader.isInstalled(this, model)) {
            selectModel(model.archive)
            return
        }
        if (model.legacy) return
        // The download shows its progress in a notification (Android 13+ asks first).
        if (Build.VERSION.SDK_INT >= 33 && !hasPerm(Manifest.permission.POST_NOTIFICATIONS)) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.POST_NOTIFICATIONS), 2)
        }
        if (!DownloadService.start(this, model)) {
            toast("${model.name} is already downloading")
            return
        }
        ModelDownloader.selectWhenDone(model)
        refreshCard(model)
    }

    /** Download progress, also for downloads started before this screen was (re)created. */
    private fun onDownloadState(model: Model, state: DownloadState) {
        when (state) {
            // An error is shown from ModelDownloader.lastError, so a refresh doesn't wipe it.
            is DownloadState.Downloading, is DownloadState.Extracting, is DownloadState.Cancelled,
            is DownloadState.Error -> refreshCard(model)
            // ModelDownloader has selected it by now if it was downloaded to be used.
            is DownloadState.Done -> refresh()
        }
    }

    private fun confirmDelete(model: Model) {
        showDialog(MaterialAlertDialogBuilder(this)
            .setTitle("Delete ${model.name}?")
            .setMessage("Frees about ${model.sizeMb} MB. You can download it again later.")
            .setPositiveButton("Delete") { _, _ -> deleteModel(model) }
            .setNegativeButton("Cancel", null)
            .create())
    }

    /** Models whose files are being deleted; their rows ignore taps until that is done. */
    private val deleting = mutableSetOf<String>()

    /** Deleting several hundred MB takes a moment, so it runs off the main thread. */
    private fun deleteModel(model: Model) {
        if (!deleting.add(model.archive)) return
        val context = applicationContext
        Thread {
            val deleted = ModelDownloader.delete(context, model)
            runOnUiThread {
                deleting -= model.archive
                // The selection is put right even if the screen was closed meanwhile: the service
                // must not keep a deleted model selected. Only the screen's own views need it alive.
                if (prefs().modelName() == model.archive) {
                    prefs().edit { remove(Prefs.MODEL_NAME) }
                    ensureModelSelected(reload = false)
                    // Reload once: frees the deleted model and loads the one picked instead, if any.
                    WhisperAccessibilityService.instance?.reloadModel()
                }
                if (isDestroyed) return@runOnUiThread
                if (!deleted) toast("Couldn't delete ${model.name}")
                refresh()
            }
        }.start()
    }

    /**
     * If the selected model is not installed (deleted, never chosen), select the first installed
     * one. Runs on resume and after a delete, not in [refresh], which runs after every change.
     */
    private fun ensureModelSelected(
        reload: Boolean = true, installed: List<String> = LocalTranscriber.availableModels(this),
    ) {
        val selected = prefs().modelName()
        if (selected in installed) return
        // Still downloading: it is installed soon, and DownloadService loads it then.
        if (MODEL_CATALOG.any { it.archive == selected && ModelDownloader.state(it) != null }) return
        val pick = MODEL_CATALOG.map { it.archive }.firstOrNull { it in installed } ?: installed.firstOrNull() ?: return
        prefs().edit { putString(Prefs.MODEL_NAME, pick) }
        // Cloud mode keeps no model in memory.
        if (reload && prefs().useLocal()) WhisperAccessibilityService.instance?.reloadModel()
    }

    private fun selectModel(archive: String) {
        // Picked by hand: a download that finishes later doesn't take the selection away.
        ModelDownloader.clearPendingSelection()
        // Already selected: loaded, or (after its download) reloaded by DownloadService.
        if (prefs().modelName() != archive) {
            prefs().edit { putString(Prefs.MODEL_NAME, archive) }
            WhisperAccessibilityService.instance?.reloadModel()
        }
        refresh()
    }

    private fun refreshCard(model: Model) {
        val views = modelRows[model.archive] ?: return
        val active = prefs().modelName() == model.archive
        val installed = ModelDownloader.isInstalled(this, model)
        val download = ModelDownloader.state(model)

        views.row.visibility = if (model.legacy && !installed) View.GONE else View.VISIBLE
        views.radio.isChecked = active
        views.radio.visibility = if (installed) View.VISIBLE else View.GONE
        views.deleteBtn.visibility = if (installed && download == null) View.VISIBLE else View.GONE
        views.dlBtn.visibility = if (installed) View.GONE else View.VISIBLE
        // While downloading, the button cancels the download.
        views.dlBtn.setIconResource(if (download == null) R.drawable.ic_sym_download else R.drawable.ic_sym_close)
        views.dlBtn.contentDescription = if (download == null) "Download ${model.name}" else "Cancel download of ${model.name}"

        when (download) {
            is DownloadState.Downloading -> {
                views.progress.visibility = View.VISIBLE
                views.progress.isIndeterminate = false
                views.progress.progress = (download.progress * 100).toInt()
                views.subtitle.text = getString(R.string.download_progress, (download.progress * 100).toInt())
            }
            is DownloadState.Extracting -> {
                views.progress.visibility = View.VISIBLE
                views.progress.isIndeterminate = true
                views.subtitle.text = getString(R.string.installing)
            }
            else -> {
                views.progress.visibility = View.GONE
                // A failed download stays on the row until the model is downloaded again.
                views.subtitle.text = ModelDownloader.lastError(model)?.takeIf { !installed }
                    ?.let { "Error: $it" } ?: modelSummary(model)
            }
        }
    }

    // --- State updates ---

    override fun refresh() {
        val audio = hasPerm(Manifest.permission.RECORD_AUDIO)
        val acc = accessibilityState()
        val useLocal = prefs().useLocal()
        val cleanupMode = prefs().cleanupMode()
        // Only "always" makes cleanup part of every dictation; in "hold" mode a missing key just
        // means held dictations stay raw.
        val usePostProcessing = cleanupMode == Prefs.CLEANUP_ALWAYS
        val transTarget = prefs().transcriptionTarget()
        val ppTarget = prefs().postProcessingTarget()
        val installedModels = resumeModels ?: LocalTranscriber.availableModels(this)
        resumeModels = null

        audioRowSub.text = if (audio) "Allowed" else "Tap to allow"
        accRowSub.text = when (acc) {
            AccessibilityState.RUNNING -> "On"
            // The system killed the service (battery saver, "clear all", app update) and didn't let it
            // restart, or blocked it (restricted settings).
            AccessibilityState.ENABLED_NOT_RUNNING -> "On, but not running. Turn it off and on again, then check \"Keep running\" below so it doesn't happen again."
            AccessibilityState.OFF -> "Tap to turn on in settings"
        }

        modelContainer.visibility = if (useLocal) View.VISIBLE else View.GONE
        cloudContainer.visibility = if (useLocal) View.GONE else View.VISIBLE
        // Translation uses the cleanup provider, model and prompt too, also with cleanup set to "Never".
        val usesCleanupModel = cleanupMode != Prefs.CLEANUP_NEVER || prefs().translationLanguages().isNotEmpty()
        promptContainer.visibility = if (usesCleanupModel) View.VISIBLE else View.GONE

        val missing = missingSetup(audio, acc, useLocal, installedModels.isNotEmpty(), transTarget, usePostProcessing, ppTarget)
        showStatus(setupStatusLine(missing, acc))

        super.refresh()
    }

    private fun accessibilityState(): AccessibilityState {
        if (WhisperAccessibilityService.instance != null) return AccessibilityState.RUNNING
        return if (WhisperAccessibilityService.isEnabled(this)) AccessibilityState.ENABLED_NOT_RUNNING else AccessibilityState.OFF
    }

    // --- Status card ---

    /** The card at the top: Budgie in a circle, "Ready" or what is still missing. */
    private fun statusCard(): LinearLayout {
        statusBadge = ImageView(this).apply {
            setImageResource(R.drawable.ic_budgie)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
        }
        statusTitle = TextView(this).apply {
            setTextAppearance(MR.style.TextAppearance_Material3_TitleLarge)
            text = getString(R.string.checking)
        }
        statusSubtitle = TextView(this).apply {
            setTextAppearance(MR.style.TextAppearance_Material3_BodyMedium)
            setPadding(0, dp(2), 0, 0)
        }
        val texts = vertical(0).apply {
            addView(statusTitle)
            addView(statusSubtitle)
        }
        statusCard = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
            addView(statusBadge, LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginEnd = dp(16) })
            addView(texts, LinearLayout.LayoutParams(0, LP_WRAP, 1f))
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                setMargins(dp(16), dp(4), dp(16), dp(8))
            }
        }
        return statusCard
    }

    /** [problem] is what [setupStatusLine] says; null shows "Ready". */
    private fun showStatus(problem: String?) {
        val ready = problem == null
        val container = attrColor(if (ready) MR.attr.colorPrimaryContainer else MR.attr.colorErrorContainer)
        val onContainer = attrColor(if (ready) MR.attr.colorOnPrimaryContainer else MR.attr.colorOnErrorContainer)
        val accent = attrColor(if (ready) androidx.appcompat.R.attr.colorPrimary else androidx.appcompat.R.attr.colorError)
        val onAccent = attrColor(if (ready) MR.attr.colorOnPrimary else MR.attr.colorOnError)
        statusCard.background = rounded(container, 28)
        statusBadge.background = GradientDrawable().apply {
            shape = GradientDrawable.OVAL
            setColor(accent)
        }
        statusBadge.imageTintList = ColorStateList.valueOf(onAccent)
        statusTitle.setTextColor(onContainer)
        statusSubtitle.setTextColor(onContainer)
        statusTitle.text = if (ready) "Ready" else "Setup needed"
        statusSubtitle.text = problem ?: "Tap the Budgie button in any text field to dictate"
    }

    private fun appVersion(): String =
        packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()

    companion object {
        /** The request code of a tap on the Audio permission row (1 is the request on launch). */
        private const val MIC_ROW_REQUEST = 4
        private const val REPO_URL = "https://github.com/Oorgalorg/Budgie"
        private const val DIALOG_DISCLOSURE = "disclosure"
    }
}
