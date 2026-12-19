package com.evilknivel.phonewhisper

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.Gravity
import android.view.View
import android.widget.*
import androidx.core.app.ActivityCompat
import androidx.core.content.edit
import androidx.core.net.toUri
import androidx.core.widget.doAfterTextChanged
import com.evilknivel.phonewhisper.Prefs.cleanupMode
import com.evilknivel.phonewhisper.Prefs.language
import com.evilknivel.phonewhisper.Prefs.modelName
import com.evilknivel.phonewhisper.Prefs.translationLanguages
import com.evilknivel.phonewhisper.Prefs.useLocal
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
    private val promptRows = mutableMapOf<String, PromptRowViews>()

    private data class ModelRowViews(
        val radio: MaterialRadioButton,
        val progress: LinearProgressIndicator,
        val subtitle: TextView,
        val dlBtn: MaterialButton,
        val deleteBtn: MaterialButton,
        val row: View,
    )

    private data class PromptRowViews(
        val radio: MaterialRadioButton,
        val subtitle: TextView
    )

    private val downloadListener: (Model, DownloadState) -> Unit = { model, state ->
        runOnUiThread { onDownloadState(model, state) }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        migratePrompts()

        setScreen("Budgie") {
            addView(statusCard())

            // --- Setup ---
            addView(sectionHeader("Setup"))
            val audioRow = settingsRow("Audio permission", "Checking...", icon = R.drawable.ic_sym_mic) {
                if (!hasPerm(Manifest.permission.RECORD_AUDIO)) {
                    ActivityCompat.requestPermissions(this@MainActivity, arrayOf(Manifest.permission.RECORD_AUDIO), 1)
                }
            }
            audioRowSub = audioRow.subtitle()
            addView(audioRow)

            val accRow = settingsRow("Accessibility service", "Checking...", icon = R.drawable.ic_sym_accessibility_new) {
                AccessibilityDisclosure.open(this@MainActivity)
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
                "Use cloud transcription", "OpenAI, OpenRouter or your own server", R.drawable.ic_sym_cloud,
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

            val vocabularyRow = settingsRow("Vocabulary", "", icon = R.drawable.ic_sym_spellcheck) { editVocabulary() }
            val vocabularySub = vocabularyRow.subtitle()
            onRefresh {
                val count = Vocabulary.parse(prefs().getString(Prefs.VOCABULARY, null)).entries.size
                vocabularySub.visibility = View.VISIBLE
                vocabularySub.text = if (count == 0) "Names and words to always spell your way"
                    else "$count ${if (count == 1) "word" else "words"}"
            }
            addView(vocabularyRow)

            modelContainer = vertical(0).apply {
                addView(sectionHeader("On-device models"))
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
                addView(providerRow(CloudTask.POST_PROCESSING, "Cleanup provider"))
                addView(modelRow(CloudTask.POST_PROCESSING, "Cleanup model"))
                addView(sectionHeader("Cleanup prompt"))
                for (preset in promptPresets()) addView(buildPromptRow(preset))
                val editRow = settingsRow("Edit current prompt", "", icon = R.drawable.ic_sym_edit_note) { promptPostProcessing() }
                val editSub = editRow.subtitle().apply {
                    maxLines = 2
                    ellipsize = android.text.TextUtils.TruncateAt.END
                }
                onRefresh { editSub.visibility = View.VISIBLE; editSub.text = currentPrompt() }
                addView(editRow)
            }
            addView(promptContainer)

            // --- More ---
            addView(sectionHeader("More settings"))
            addView(navRow("Setup assistant", "Walk through the setup again", SetupWizardActivity::class.java, R.drawable.ic_sym_rocket_launch))
            addView(navRow("API keys", "OpenAI, OpenRouter, Anthropic, Gemini and custom server", ApiKeysActivity::class.java, R.drawable.ic_sym_key))
            addView(navRow("Button & insertion", "When the button shows, vibration, clipboard", ButtonSettingsActivity::class.java, R.drawable.ic_sym_touch_app))
            addView(navRow("Advanced", "CPU threads, memory, silence trimming, microphone", AdvancedSettingsActivity::class.java, R.drawable.ic_sym_tune))
            addView(settingsRow("About", "Budgie ${appVersion()} · based on evilknivel/phone-whisper", icon = R.drawable.ic_sym_info) {
                try {
                    startActivity(Intent(Intent.ACTION_VIEW, REPO_URL.toUri()))
                } catch (_: ActivityNotFoundException) {
                    toast("No browser installed")
                }
            })
        }

        Thread { ModelDownloader.pruneInstalled(applicationContext) }.start()
        // Not again after a rotation or when the system recreates the screen: that would ask for the
        // microphone twice, or start a second assistant on top of the first. On first run the
        // assistant asks for the microphone in its own step.
        if (savedInstanceState == null && !startSetupOnFirstRun() && !hasPerm(Manifest.permission.RECORD_AUDIO)) {
            ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.RECORD_AUDIO), 1)
        }
    }

    override fun onResume() {
        ensureModelSelected()
        ModelDownloader.addListener(downloadListener)
        // The service often connects a moment after we return from the accessibility settings.
        WhisperAccessibilityService.onRunningChanged = { refresh() }
        super.onResume()
    }

    override fun onPause() {
        ModelDownloader.removeListener(downloadListener)
        WhisperAccessibilityService.onRunningChanged = null
        super.onPause()
    }

    override fun onRequestPermissionsResult(c: Int, p: Array<String>, r: IntArray) {
        super.onRequestPermissionsResult(c, p, r); refresh()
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

    /** Stored prompts that are old versions of a preset become the current preset. */
    private fun migratePrompts() {
        val edit = prefs().edit()
        for (key in listOf("post_processing_prompt", "custom_post_processing_prompt")) {
            val stored = prefs().getString(key, null)
            val migrated = PostProcessor.migratePrompt(stored)
            if (migrated != stored) edit.putString(key, migrated)
        }
        edit.apply()
    }

    // --- Cloud rows ---

    private fun providerRow(task: CloudTask, title: String) =
        choiceRow(
            title,
            task.providers.map { it to it.label },
            R.drawable.ic_sym_dns,
            current = { prefs().cloudTarget(task).provider },
            onPick = { prefs().edit { putString(task.providerPref, it.prefValue) } },
        )

    private fun modelRow(task: CloudTask, title: String) =
        settingsRow(title, "", icon = R.drawable.ic_sym_memory) { pickModel(task, title) }.also { row ->
            val sub = row.subtitle()
            onRefresh { sub.visibility = View.VISIBLE; sub.text = prefs().cloudTarget(task).model }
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
        refreshCard(model)
    }

    /** Download progress, also for downloads started before this screen was (re)created. */
    private fun onDownloadState(model: Model, state: DownloadState) {
        when (state) {
            is DownloadState.Downloading, is DownloadState.Extracting, is DownloadState.Cancelled -> refreshCard(model)
            is DownloadState.Done -> selectModel(model.archive)
            is DownloadState.Error -> {
                refreshCard(model)
                modelRows[model.archive]?.subtitle?.text = "Error: ${state.message}"
            }
        }
    }

    private fun confirmDelete(model: Model) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete ${model.name}?")
            .setMessage("Frees about ${model.sizeMb} MB. You can download it again later.")
            .setPositiveButton("Delete") { _, _ ->
                if (!ModelDownloader.delete(this, model)) {
                    toast("Could not delete ${model.name}")
                }
                if (prefs().modelName() == model.archive) {
                    prefs().edit { remove(Prefs.MODEL_NAME) }
                    ensureModelSelected(reload = false)
                }
                // Reload once either way: to free the deleted model, or to load the one picked instead.
                WhisperAccessibilityService.instance?.reloadModel()
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /**
     * If the selected model is not installed (deleted, never chosen), select the first installed
     * one. Runs on resume and after a delete, not in [refresh], which runs after every change.
     */
    private fun ensureModelSelected(reload: Boolean = true) {
        val installed = LocalTranscriber.availableModels(this)
        if (prefs().modelName() in installed) return
        val pick = MODEL_CATALOG.map { it.archive }.firstOrNull { it in installed } ?: installed.firstOrNull() ?: return
        prefs().edit { putString(Prefs.MODEL_NAME, pick) }
        if (reload) WhisperAccessibilityService.instance?.reloadModel()
    }

    private fun selectModel(archive: String) {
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
                views.subtitle.text = "Downloading: ${(download.progress * 100).toInt()}%"
            }
            is DownloadState.Extracting -> {
                views.progress.visibility = View.VISIBLE
                views.progress.isIndeterminate = true
                views.subtitle.text = "Installing..."
            }
            else -> {
                views.progress.visibility = View.GONE
                views.subtitle.text = modelSummary(model)
            }
        }
    }

    // --- Prompt rows ---

    private fun buildPromptRow(preset: PromptPreset): View {
        val radio = MaterialRadioButton(this).apply {
            isClickable = false
        }

        val row = settingsRow(preset.title, preset.subtitle, radio) {
            selectPrompt(preset.key)
        }

        promptRows[preset.key] = PromptRowViews(radio, row.subtitle())
        onRefresh { refreshPromptRow(preset) }
        return row
    }

    private fun selectPrompt(key: String) {
        val prompt = when (key) {
            "custom" -> customPrompt()
            else -> promptPresets().firstOrNull { it.key == key }?.prompt
        } ?: return
        prefs().edit { putString("post_processing_prompt", prompt) }
        refresh()
    }

    private fun refreshPromptRow(preset: PromptPreset) {
        val views = promptRows[preset.key] ?: return
        val current = currentPrompt()
        val active = when (preset.key) {
            "custom" -> current != PostProcessor.DEV_PROMPT && current != PostProcessor.SIMPLE_PROMPT
            else -> current == preset.prompt
        }
        views.radio.isChecked = active
        views.subtitle.text = if (preset.key == "custom") customPromptSummary() else preset.subtitle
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
        val installedModels = LocalTranscriber.availableModels(this)

        audioRowSub.text = if (audio) "Granted" else "Tap to grant permission"
        accRowSub.text = when (acc) {
            AccessibilityState.RUNNING -> "Enabled"
            // The system killed the service (battery saver, "clear all", app update) and didn't let it
            // restart, or blocked it (restricted settings).
            AccessibilityState.ENABLED_NOT_RUNNING -> "On, but not running. Turn it off and on again, then check \"Keep running\" below so it doesn't happen again"
            AccessibilityState.OFF -> "Tap to enable in settings"
        }

        modelContainer.visibility = if (useLocal) View.VISIBLE else View.GONE
        cloudContainer.visibility = if (useLocal) View.GONE else View.VISIBLE
        promptContainer.visibility = if (cleanupMode != Prefs.CLEANUP_NEVER) View.VISIBLE else View.GONE

        val missing = missingSetup(audio, acc, useLocal, installedModels.isNotEmpty(), transTarget, usePostProcessing, ppTarget)
        val ready = missing.isEmpty()
        showStatus(ready, missing)

        super.refresh()
    }

    private fun accessibilityState(): AccessibilityState {
        if (WhisperAccessibilityService.instance != null) return AccessibilityState.RUNNING
        val self = ComponentName(this, WhisperAccessibilityService::class.java)
        val enabled = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            .orEmpty().split(':').any { ComponentName.unflattenFromString(it) == self }
        return if (enabled) AccessibilityState.ENABLED_NOT_RUNNING else AccessibilityState.OFF
    }

    /**
     * Free-text model ID with a filterable list: presets first, replaced by the provider's live
     * model list once loaded (OpenRouter's is public; OpenAI's and a custom server's use the key).
     */
    private fun pickModel(task: CloudTask, title: String) {
        val target = prefs().cloudTarget(task)
        val provider = target.provider
        val presets = task.presets(provider)
        val default = task.defaultModel(provider)
        val prefKey = task.modelPref(provider)
        var allModels = presets
        val field = textField("Model ID", placeholder = if (provider == CloudProvider.OPENROUTER) "provider/model" else "model") {
            isSingleLine = true
            setText(target.model)
        }
        val input = field.input
        val status = TextView(this).apply {
            text = "Loading models from ${provider.label}..."
            setTextAppearance(MR.style.TextAppearance_Material3_BodyMedium)
            setTextColor(attrColor(MR.attr.colorOnSurfaceVariant))
            setPadding(0, dp(8), 0, dp(8))
        }
        val adapter = ArrayAdapter(this, android.R.layout.simple_list_item_1, presets.toMutableList())
        val list = ListView(this).apply {
            this.adapter = adapter
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, dp(300))
        }

        // Only filter once the user edits the field, so the full list shows when the dialog opens.
        var edited = false
        fun applyFilter() {
            val query = if (edited) input.text.toString().trim() else ""
            val matches = allModels.filter { it.contains(query, ignoreCase = true) }
            adapter.clear()
            adapter.addAll(matches.ifEmpty { allModels })
        }

        list.setOnItemClickListener { _, _, pos, _ ->
            input.setText(adapter.getItem(pos))
            input.setSelection(input.length())
        }
        input.doAfterTextChanged { edited = true; applyFilter() }

        val onModels: (List<String>?, String?) -> Unit = { models, error ->
            runOnUiThread {
                // The list can arrive after the screen (and its dialog) is gone.
                if (isDestroyed) return@runOnUiThread
                if (!models.isNullOrEmpty()) {
                    allModels = models
                    status.visibility = View.GONE
                    applyFilter()
                } else {
                    status.text = "Could not load model list (${error ?: "empty"}). Enter a model ID."
                }
            }
        }
        when {
            provider == CloudProvider.OPENROUTER -> OpenRouter.listModels(task.outputModality, onModels)
            // Show preset models for Anthropic and Gemini; users can enter any model ID.
            provider == CloudProvider.ANTHROPIC || provider == CloudProvider.GEMINI -> onModels(task.presets(provider), null)
            target.baseUrl.isBlank() -> status.text = "Set the custom API address under API keys."
            provider == CloudProvider.OPENAI && target.apiKey.isBlank() ->
                status.text = "Set an OpenAI API key to load all models."
            else -> OpenAiModels.listModels(target, task, onModels)
        }

        MaterialAlertDialogBuilder(this)
            .setTitle("$title (${provider.label})")
            .setView(dialogContent(field, status).apply { addView(list) })
            .setPositiveButton("Save") { _, _ ->
                val model = input.text.toString().trim().ifBlank { default }
                prefs().edit { putString(prefKey, model) }
                refresh()
            }
            .setNeutralButton("Default") { _, _ ->
                prefs().edit { remove(prefKey) }
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** One entry per line, `Term = heard1, heard2`; see [Vocabulary]. */
    private fun editVocabulary() {
        val field = textField("Words and names", placeholder = "Claude Code = cloud code, clawed code\niPhone") {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            minLines = 6
            gravity = Gravity.TOP or Gravity.START
            setText(prefs().getString(Prefs.VOCABULARY, "").orEmpty())
        }
        val input = field.input
        MaterialAlertDialogBuilder(this)
            .setTitle("Vocabulary")
            .setMessage(
                "One word or name per line. After \"=\", list what the transcript says instead, separated by " +
                    "commas; those are replaced with your spelling. AI cleanup is told the spellings too."
            )
            .setView(dialogContent(field))
            .setPositiveButton("Save") { _, _ ->
                prefs().edit { putString(Prefs.VOCABULARY, input.text.toString().trim()) }
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun promptPostProcessing() {
        val field = textField("Prompt") {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
            setText(currentPrompt())
        }
        val input = field.input
        MaterialAlertDialogBuilder(this)
            .setTitle("Edit current prompt")
            .setView(dialogContent(field))
            .setPositiveButton("Save") { _, _ ->
                val text = input.text.toString().trim()
                val finalPrompt = if (text.isBlank()) PostProcessor.DEFAULT_PROMPT else text
                prefs().edit()
                    .putString("custom_post_processing_prompt", finalPrompt)
                    .putString("post_processing_prompt", finalPrompt)
                    .apply()
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun currentPrompt() = prefs().getString("post_processing_prompt", PostProcessor.DEFAULT_PROMPT) ?: PostProcessor.DEFAULT_PROMPT
    private fun customPrompt() = prefs().getString("custom_post_processing_prompt", PostProcessor.DEFAULT_PROMPT) ?: PostProcessor.DEFAULT_PROMPT

    private fun customPromptSummary(): String {
        val prompt = customPrompt()
        return if (prompt == PostProcessor.DEFAULT_PROMPT) "Your edited prompt"
        else prompt.replace("\n", " ")
    }

    private data class PromptPreset(val key: String, val title: String, val subtitle: String, val prompt: String)

    private fun promptPresets() = listOf(
        PromptPreset(
            key = "simple",
            title = "Simple cleanup",
            subtitle = "Punctuation and grammar, applies your corrections, formats lists",
            prompt = PostProcessor.SIMPLE_PROMPT
        ),
        PromptPreset(
            key = "dev",
            title = "Dev cleanup",
            subtitle = "For coding, CLI, and project names",
            prompt = PostProcessor.DEV_PROMPT
        ),
        PromptPreset(
            key = "custom",
            title = "Custom",
            subtitle = customPromptSummary(),
            prompt = customPrompt()
        )
    )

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
            text = "Checking..."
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

    private fun showStatus(ready: Boolean, missing: List<String>) {
        val container = attrColor(if (ready) MR.attr.colorPrimaryContainer else MR.attr.colorErrorContainer)
        val onContainer = attrColor(if (ready) MR.attr.colorOnPrimaryContainer else MR.attr.colorOnErrorContainer)
        val accent = attrColor(if (ready) androidx.appcompat.R.attr.colorPrimary else androidx.appcompat.R.attr.colorError)
        val onAccent = attrColor(if (ready) MR.attr.colorOnPrimary else MR.attr.colorOnError)
        statusCard.background = rounded(container, 28)
        statusBadge.background = android.graphics.drawable.GradientDrawable().apply {
            shape = android.graphics.drawable.GradientDrawable.OVAL
            setColor(accent)
        }
        statusBadge.imageTintList = ColorStateList.valueOf(onAccent)
        statusTitle.setTextColor(onContainer)
        statusSubtitle.setTextColor(onContainer)
        statusTitle.text = if (ready) "Ready" else "Setup needed"
        statusSubtitle.text = if (ready) "Tap the Budgie button in any text field to dictate"
            else "Missing: ${missing.joinToString()}"
    }

    private fun appVersion(): String =
        packageManager.getPackageInfo(packageName, 0).versionName.orEmpty()

    companion object {
        private const val REPO_URL = "https://github.com/Oorgalorg/Budgie"
    }
}
