package io.github.oorgalorg.budgie

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.content.res.ColorStateList
import android.os.Build
import android.os.Bundle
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
 * The main settings screen: the status card, the next steps, transcription, AI cleanup, the
 * phone settings and the links to the other screens; it also runs the entry rules that start the
 * setup assistant (docs/specs/07-main-screen-and-setup.md).
 */
class MainActivity :
    SettingsScreen() {

    override val showsBackArrow: Boolean get() = false

    private val service = ServiceWatch(this)
    private val mic = MicPermissionAsker(this) { code -> requestMicrophone(code) }

    /** Archives whose delete is running: their rows ignore taps meanwhile. */
    private val deleting = HashSet<String>()
    private val modelRows = ModelRowBinder(
        this, RowStyle.LIST, isDeleting = { it.archive in deleting }, confirmDelete = { confirmDelete(it) },
    )

    /** What a refresh reads once and every row then shows. */
    private class Facts(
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
    }

    private lateinit var facts: Facts

    /** The list onResume made for its model check, handed to the refresh right after it. */
    private var installedOnResume: List<String>? = null

    // The targets a next step scrolls to.
    private lateinit var modelsHeading: View
    private lateinit var transcriptionProvider: View
    private lateinit var cleanupProvider: View

    /** Read once per screen. */
    private val versionName: String by lazy { installedVersion() }

    override fun buildScreen(savedInstanceState: Bundle?) {
        mic.restore(savedInstanceState)
        // Read before the page is built, so the card opens with its real text, not a placeholder.
        facts = readFacts(LocalTranscriber.availableModels(this))
        setScreen("Budgie") {
            addView(statusCardView())
            addView(nextStepsView())
            transcriptionSection(this)
            cleanupSection(this)
            phoneSection(this)
            moreSection(this)
        }
        // On every creation, a rotation too: a prune cut short would leave paused rows unshown.
        modelRows.pruneThenRefresh()
        followEntry(
            when {
                savedInstanceState != null -> EntryKind.RECREATED
                intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0 -> EntryKind.FROM_HISTORY
                else -> EntryKind.FRESH
            },
        )
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        followEntry(EntryKind.NEW_INTENT)
    }

    /** Runs [entryActions] for this entry: the assistant, the update notice's disclosure, or the microphone. */
    private fun followEntry(kind: EntryKind) {
        val noticeTapped = intent.getBooleanExtra(UpdateNotice.EXTRA_OPEN_DISCLOSURE, false)
        val now = readFacts(LocalTranscriber.availableModels(this))
        val setup = SetupFacts(
            micGranted = now.micGranted, service = now.service, useLocal = now.useLocal,
            hasLocalModel = now.installed.isNotEmpty(), modelDownloading = now.downloading,
            transcriptionConfigured = now.transcription.isConfigured,
        )
        val actions = entryActions(kind, prefs()[Prefs.SETUP_DONE], setup, noticeTapped)
        // Handled once; a recreated screen looks at nothing.
        if (kind != EntryKind.RECREATED) intent.removeExtra(UpdateNotice.EXTRA_OPEN_DISCLOSURE)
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
        val installed = LocalTranscriber.availableModels(this)
        ensureModelSelected(installed)
        installedOnResume = installed
        modelRows.resume()
        service.attach()
        // The base class refreshes.
        super.onResume()
    }

    override fun onPause() {
        modelRows.pause()
        service.detach()
        super.onPause()
    }

    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        mic.save(state)
    }

    override fun reopenDialog(tag: String, args: Bundle) {
        if (tag == DialogTags.DISCLOSURE) openDisclosure() else super.reopenDialog(tag, args)
    }

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, grantResults: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (mic.onResult(requestCode, grantResults)) refresh()
    }

    /** Reads the state once, then every row shows it. */
    override fun refresh() {
        facts = readFacts(installedOnResume ?: LocalTranscriber.availableModels(this))
        installedOnResume = null
        super.refresh()
    }

    private fun readFacts(installed: List<String>): Facts {
        val state = service.state()
        val prefs = prefs()
        return Facts(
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

    // --- Status card and next steps ---

    private fun currentCard(): StatusCard {
        val now = facts
        val missing = missingSetup(
            now.micGranted, now.service, now.useLocal, now.installed.isNotEmpty(),
            now.transcription, now.cleanupAlways, now.cleanup,
        )
        return statusCard(missing, now.shown)
    }

    private fun currentNextSteps(): List<NextStep> {
        val now = facts
        return nextSteps(
            micGranted = now.micGranted, micBlocked = mic.memory.blocked, shown = now.shown, useLocal = now.useLocal,
            hasLocalModel = now.installed.isNotEmpty(), modelDownloading = now.downloading,
            transcription = now.transcription, cleanupAlways = now.cleanupAlways, cleanup = now.cleanup,
            vendorLabel = KeepRunningScreens.current().label,
        )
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
        fill(currentCard())
        onRefresh { fill(currentCard()) }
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
                rows.addView(settingsRow(step.title, step.subtitle, icon = nextStepIcon(step.kind)) { follow(step.target) })
            }
        }
        show(currentNextSteps())
        onRefresh { show(currentNextSteps()) }
        return section
    }

    private fun nextStepIcon(kind: NextStepKind): Int = when (kind) {
        NextStepKind.MICROPHONE -> R.drawable.ic_sym_mic
        NextStepKind.TURN_ON, NextStepKind.RESTART -> R.drawable.ic_sym_accessibility_new
        NextStepKind.KEEP_RUNNING -> R.drawable.ic_sym_battery_full
        NextStepKind.MODEL -> R.drawable.ic_sym_download
        NextStepKind.TRANSCRIPTION -> R.drawable.ic_sym_cloud
        NextStepKind.CLEANUP -> R.drawable.ic_sym_auto_awesome
    }

    private fun follow(target: NextStepTarget) {
        when (target) {
            NextStepTarget.MIC_ROW -> mic.tap()
            NextStepTarget.DISCLOSURE -> openDisclosure()
            NextStepTarget.BACKGROUND_SCREEN -> startActivity(Intent(this, KeepRunningActivity::class.java))
            NextStepTarget.MODEL_LIST -> bringToTop(modelsHeading)
            NextStepTarget.TRANSCRIPTION_PROVIDER -> bringToTop(transcriptionProvider)
            NextStepTarget.CLEANUP_PROVIDER -> bringToTop(cleanupProvider)
            NextStepTarget.API_KEYS -> startActivity(Intent(this, ApiKeysActivity::class.java))
        }
    }

    /**
     * Scrolls [target] to the top of the visible page and moves TalkBack's focus there. The title
     * collapses first, as for a focused field: expanded, it would push the target down again.
     */
    // The focus moves only on the user's own tap on a next step that says where it leads.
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

        val vocabulary = navRow("Vocabulary", "", VocabularyActivity::class.java, R.drawable.ic_sym_spellcheck)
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
        for (model in MODEL_CATALOG) localOnly.addView(modelRowView(modelRows, model, RowStyle.LIST))
        localOnly.addView(note("Parakeet 110M and Moonshine understand English only."))
        page.addView(localOnly)

        onRefresh {
            cloudOnly.isVisible = !facts.useLocal
            localOnly.isVisible = facts.useLocal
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
            val explained = "A language model fixes punctuation, grammar and recognition errors. ${Prefs.cleanupHint(facts.cleanupMode)}"
            modeNote.text = explained
        }
        page.addView(modeNote)

        val translation = navRow("Translation", "", TranslationSettingsActivity::class.java, R.drawable.ic_sym_translate)
        val languages = translation.subtitle()
        page.addView(translation)

        // Translation uses the cleanup provider, model and prompt too, so these stay while languages are picked.
        val aiRows = vertical(0)
        cleanupProvider = providerRow(CloudTask.POST_PROCESSING, "Cleanup and translation provider")
        aiRows.addView(cleanupProvider)
        aiRows.addView(modelRow(CloudTask.POST_PROCESSING, "Cleanup and translation model"))
        aiRows.addView(geminiThinkingRow())
        val prompt = navRow("Cleanup prompt", "", CleanupPromptsActivity::class.java, R.drawable.ic_sym_edit_note)
        val promptName = prompt.subtitle()
        aiRows.addView(prompt)
        page.addView(aiRows)

        onRefresh {
            val picked = prefs().translationLanguages()
            languages.text = Translation.mainSubtitle(picked, prefs()[Prefs.LANGUAGE], facts.cleanup.isConfigured)
            languages.isVisible = languages.text.isNotEmpty()
            aiRows.isVisible = facts.cleanupMode != Prefs.CLEANUP_NEVER || picked.isNotEmpty()
            promptName.text = CleanupPrompts.load(prefs()).selectedName()
            promptName.isVisible = true
        }
    }

    private fun phoneSection(page: LinearLayout) {
        page.addView(sectionHeader("Phone settings"))
        val microphone = settingsRow("Microphone", "", icon = R.drawable.ic_sym_mic) { mic.tap() }
        val micState = microphone.subtitle()
        page.addView(microphone)
        val accessibility = settingsRow("Accessibility service", "", icon = R.drawable.ic_sym_accessibility_new) { openDisclosure() }
        val serviceState = accessibility.subtitle()
        page.addView(accessibility)
        onRefresh {
            micState.text = micRowSubtitle(facts.micGranted, mic.memory.blocked)
            micState.isVisible = true
            serviceState.text = serviceRowSubtitle(facts.shown)
            serviceState.isVisible = true
        }
        val vendor = KeepRunningScreens.current().label
        page.addView(navRow(
            "Keep running", "Background and battery settings for $vendor", KeepRunningActivity::class.java, R.drawable.ic_sym_battery_full,
        ))
    }

    private fun moreSection(page: LinearLayout) {
        page.addView(sectionHeader("More settings"))
        page.addView(navRow("Setup assistant", "Walk through the setup again", SetupWizardActivity::class.java, R.drawable.ic_sym_rocket_launch))
        page.addView(navRow(
            "API keys", "OpenAI, OpenRouter, Anthropic, Gemini and custom server", ApiKeysActivity::class.java, R.drawable.ic_sym_key,
        ))
        page.addView(navRow(
            "Button & insertion", "When the button shows, vibration, edge glow, screen on and off",
            ButtonSettingsActivity::class.java, R.drawable.ic_sym_touch_app,
        ))
        page.addView(navRow(
            "Advanced", "CPU threads, memory, silence trimming, microphone", AdvancedSettingsActivity::class.java, R.drawable.ic_sym_tune,
        ))
        page.addView(settingsRow("About", "Budgie $versionName · based on evilknivel/phone-whisper", icon = R.drawable.ic_sym_info) {
            try {
                startActivity(Intent(Intent.ACTION_VIEW, REPO_URL.toUri()))
            } catch (_: ActivityNotFoundException) {
                toast("No browser installed")
            }
        })
    }

    private fun installedVersion(): String {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            packageManager.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            packageManager.getPackageInfo(packageName, 0)
        }
        return info.versionName.orEmpty()
    }

    private fun openDisclosure() = AccessibilityDisclosure.open(this) { showDialog(it, DialogTags.DISCLOSURE) }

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
     * Deletes off the main thread. Back on it, the selection moves off a deleted model even when
     * this screen has closed meanwhile: the service must not keep a deleted model selected.
     */
    private fun deleteModel(model: Model) {
        if (!deleting.add(model.archive)) return
        refresh()
        val app = applicationContext
        Thread({
            val removed = try {
                ModelDownloader.delete(app, model)
            } catch (t: Throwable) {
                // Uncaught on this thread it would end the process.
                Log.w(TAG, "Deleting ${model.archive} failed", t)
                false
            }
            runOnUiThread { afterDelete(model, removed) }
        }, "Budgie:delete").start()
    }

    private fun afterDelete(model: Model, removed: Boolean) {
        deleting.remove(model.archive)
        val app = applicationContext
        val prefs = Prefs.of(app)
        if (prefs[Prefs.MODEL_NAME] == model.archive && !ModelDownloader.isInstalled(app, model)) {
            val next = modelToSelect("", LocalTranscriber.availableModels(app), ModelDownloader.activeDownloads().keys, catalogArchives())
            // One edit, so the service reacts once.
            prefs.edit { if (next == null) remove(Prefs.MODEL_NAME) else put(Prefs.MODEL_NAME, next) }
        }
        if (isDestroyed) return
        if (!removed) toast("Couldn't delete ${model.name}")
        refresh()
    }

    private fun catalogArchives(): List<String> = MODEL_CATALOG.map { it.archive }

    private companion object Texts {
        const val TAG = "Budgie"
        const val REPO_URL = "https://github.com/Oorgalorg/Budgie"
        const val LANGUAGE_NOTE = "The language you speak. Used by Whisper and cloud transcription, and as the source when translating. Set it if short dictations come out in the wrong language. Parakeet always detects the language itself."
    }
}
