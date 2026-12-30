package io.github.oorgalorg.budgie

import android.content.DialogInterface
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import com.google.android.material.R as MR
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.radiobutton.MaterialRadioButton
import io.github.oorgalorg.budgie.Prefs.cleanupMode

/**
 * "Cleanup": when to clean up and with which service; pick a built-in [CleanupStyle], a style of
 * the user's own or a saved prompt, open a style in [CleanupStyleActivity], pick the [Tone], and edit the saved prompts.
 */
class CleanupPromptsActivity : SettingsScreen() {

    override fun buildScreen(savedInstanceState: Bundle?) = showScreen()

    /** The row in use as of the last [refresh], read once for all rows (a JSON parse). */
    private var selectedId = ""

    override fun refresh() {
        selectedId = CleanupPrompts.selectedId(prefs())
        saved = CleanupPrompts.load(prefs()).custom
        super.refresh()
    }

    /** The saved styles and prompts, read with [selectedId]. */
    private var saved = emptyList<SavedCleanupPrompt>()

    private val savedPromptSelected: Boolean get() = saved.any { it.id == selectedId && it.settings == null }

    override val listPrefs = setOf(Prefs.CUSTOM_CLEANUP_PROMPTS.key, Prefs.SELECTED_CLEANUP_PROMPT.key)

    /** The stored prompts the rows were built from. */
    private var shownPrompts: String? = null

    private lateinit var stylesBox: LinearLayout
    private lateinit var promptsBox: LinearLayout
    /** Refreshers of the list rows, dropped when those rows are built again. */
    private var listUpdates = emptyList<() -> Unit>()

    override fun rebuildIfStale() {
        // [onResume] refreshes; a check on start that refreshed too would do it twice.
        if (CleanupPrompts.customJson(prefs()) != shownPrompts) showLists()
        else if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) refresh()
    }

    /** After a change only the style and prompt rows are built again: the page and its position stay. */
    private fun showLists() {
        if (!::stylesBox.isInitialized) return showScreen(keepPosition = true)
        fillLists()
        if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) refresh()
    }

    private fun fillLists() {
        dropRefreshers(listUpdates)
        val from = refresherCount()
        shownPrompts = CleanupPrompts.customJson(prefs())
        saved = CleanupPrompts.load(prefs()).custom
        val (styles, prompts) = saved.partition { it.settings != null }
        stylesBox.removeAllViews()
        for (style in styles) stylesBox.addView(styleRow(style.id, style.name, style.settings!!.summary()))
        promptsBox.removeAllViews()
        if (prompts.isEmpty()) {
            promptsBox.addView(note("No saved prompts yet. Add one to reuse it later."))
        } else {
            for (prompt in prompts) promptsBox.addView(customRow(prompt))
        }
        listUpdates = refreshersFrom(from)
    }

    private fun showScreen(keepPosition: Boolean = false) {
        shownPrompts = CleanupPrompts.customJson(prefs())
        setScreen("Cleanup", keepPosition = keepPosition) {
            addView(choiceRow(
                "Clean up with AI", Prefs.CLEANUP_CHOICES, R.drawable.ic_sym_auto_awesome,
                current = { prefs().cleanupMode() }, onPick = { mode -> prefs().edit { put(Prefs.CLEANUP_MODE, mode) } },
                // An unknown stored mode acts as Hold.
                unknownLabel = Prefs.CLEANUP_CHOICES.first { it.first == Prefs.CLEANUP_HOLD }.second,
            ))
            val modeNote = note("")
            onRefresh {
                // Not inlined: a template written straight into setText draws Lint's SetTextI18n warnings.
                val explained = "A language model fixes punctuation, grammar and recognition errors. ${Prefs.cleanupHint(prefs().cleanupMode())}"
                modeNote.text = explained
            }
            addView(modeNote)
            addView(note(CleanupPrompts.DISCLAIMER))
            addView(sectionHeader("Style: how much changes"))
            addView(note(
                "Style is how much Budgie changes. Tone is how the result sounds. Both are used for AI cleanup " +
                    "and for translation.\nTap a style to see and change what it does. Tap its circle to use it."
            ))
            val byApp = note(
                "An app where you picked another style or tone on the hot bar keeps that one. What you choose here is " +
                    "for all other apps."
            )
            addView(byApp)
            onRefresh {
                byApp.isVisible = HotBar.apps(prefs()).values.any { HotBar.describe(prefs(), it.copy(language = null)).isNotEmpty() }
            }

            for (style in CleanupStyle.entries) {
                addView(styleRow(style.id, style.title, style.subtitle))
            }
            stylesBox = vertical(0)
            addView(stylesBox)
            addView(reportAsButton(settingsRow(
                "New style", "Start from one of these and change what you like", icon = R.drawable.ic_sym_tune,
            ) { newStyle() }))
            // Always there: Compact may be in use only in some apps.
            addView(choiceRow(
                "Compact length", Wording.COMPACT.map { it to it.label },
                R.drawable.ic_sym_content_cut,
                current = { CleanupPrompts.compactLength(prefs()) }, onPick = { CleanupPrompts.setCompactLength(prefs(), it) },
                descriptions = Wording.COMPACT.map { it.compactDescription },
                message = "Used when Compact is the style.",
            ))
            addView(note("Used when Compact is the style."))

            addView(sectionHeader("Tone: how it sounds"))
            val tones = Tone.entries.map { toneRow(it) }
            tones.forEach(::addView)
            val noTone = note("")
            addView(noTone)
            onRefresh {
                val takesTone = CleanupPrompts.takesTone(prefs())
                tones.forEach { it.isVisible = takesTone }
                noTone.isVisible = !takesTone
                noTone.text = if (savedPromptSelected) "A saved prompt is sent as you wrote it, so it has no tone."
                    else "${CleanupStyle.QUICK_FIX.title} only corrects errors, so it has no tone. Pick another style to choose one."
            }

            addView(sectionHeader("Your prompts"))
            promptsBox = vertical(0)
            addView(promptsBox)
            addView(settingsRow("Add prompt", "Name it and write the instructions", icon = R.drawable.ic_sym_edit_note) {
                editPrompt(null)
            })
            addView(sectionHeader("For every style"))
            val extra = extraRow()
            addView(extra)
            addView(sectionHeader("Done by"))
            addView(providerRow(CloudTask.POST_PROCESSING, "Service"))
            addView(modelRow(CloudTask.POST_PROCESSING, "Cleanup and translation model"))
            addView(geminiThinkingRow())
            addView(navRow("AI services", ApiKeysActivity::class.java, R.drawable.ic_sym_key) { servicesSummary(prefs()) })
            addView(note("Translation uses the same service and model."))
            addView(note("The text of a cleaned-up or translated dictation goes to this service. The recording does not."))
            addView(navRow(
                "Backup and sync", "Move your styles, prompts and words to another phone",
                PromptVocabularyActivity::class.java, R.drawable.ic_sym_link,
            ))
        }
        fillLists()
        // First build is before resume; [onResume] refreshes then.
        if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) refresh()
    }

    private fun extraRow(): LinearLayout {
        val row = settingsRow("Extra instructions", "", icon = R.drawable.ic_sym_edit_note) {
            editExtraInstructions()
        }
        val subtitle = row.subtitle()
        onRefresh {
            val text = prefs()[Prefs.CLEANUP_EXTRA_INSTRUCTIONS]?.trim().orEmpty()
            subtitle.text = if (text.isEmpty()) "None. Empty adds nothing." else CleanupPrompts.preview(text)
            subtitle.visibility = View.VISIBLE
        }
        return row
    }

    private fun editExtraInstructions() {
        val field = textField("Extra instructions") {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 4
            gravity = Gravity.TOP or Gravity.START
            setText(prefs()[Prefs.CLEANUP_EXTRA_INSTRUCTIONS].orEmpty())
        }
        showDialog(MaterialAlertDialogBuilder(this)
            .setTitle("Extra instructions")
            .setMessage("These lines are added after the selected prompt. Leave the box empty to add nothing.")
            .setView(dialogContent(field))
            .setPositiveButton("Save") { _, _ ->
                val text = field.input.text.toString().trim()
                prefs().edit { put(Prefs.CLEANUP_EXTRA_INSTRUCTIONS, text.ifEmpty { null }) }
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .create(), DialogTags.EXTRA, null, field.input)
    }

    private fun promptTextView() = TextView(this).apply {
        setTextAppearance(MR.style.TextAppearance_Material3_BodySmall)
        setTextColor(attrColor(MR.attr.colorOnSurfaceVariant))
        setPadding(dp(32), dp(8), dp(32), dp(8))
        setTextIsSelectable(true)
    }

    private fun iconButton(icon: Int, description: String, onClick: () -> Unit) =
        MaterialButton(this, null, MR.attr.materialIconButtonStyle).apply {
            setIconResource(icon)
            iconTint = ColorStateList.valueOf(attrColor(MR.attr.colorOnSurfaceVariant))
            contentDescription = description
            setOnClickListener { onClick() }
        }

    /** A style, built in or the user's own: a tap opens it. An info button shows its prompt, and the radio uses it. */
    private fun styleRow(id: String, title: String, subtitle: String): LinearLayout {
        val radio = MaterialRadioButton(this).apply {
            contentDescription = "Use $title"
            setOnClickListener {
                CleanupPrompts.selectId(prefs(), id)
                refresh()
            }
        }
        onRefresh { radio.isChecked = selectedId == id }
        val trailing = LinearLayout(this).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            addView(iconButton(R.drawable.ic_sym_info, "View $title") { showStyle(id) })
            addView(radio)
        }
        return reportAsButton(settingsRow(title, subtitle, trailing) { startActivity(CleanupStyleActivity.intent(this, id)) })
    }

    /** Copies a style, which is then in use, and opens the copy. */
    private fun newStyle() {
        val styles = CleanupPrompts.options(prefs()).filter { option -> saved.none { it.id == option.id && it.settings == null } }
        chooseOne("Start from", styles.map { it.title }, checked = -1) { index ->
            val from = styles[index].id
            val preset = CleanupStyle.entries.firstOrNull { it.id == from }
            val own = saved.firstOrNull { it.id == from }
            val name = if (preset != null) CleanupPrompts.ownName(preset, saved) else CleanupPrompts.copyName(styles[index].title, saved)
            val settings = preset?.let { CleanupPrompts.preset(prefs(), it) } ?: own?.settings ?: return@chooseOne
            val copy = CleanupPrompts.ownStyle(name, settings)
            CleanupPrompts.upsert(prefs(), copy)
            startActivity(CleanupStyleActivity.intent(this, copy.id))
        }
    }

    private fun toneRow(tone: Tone): LinearLayout =
        selectableRow({ CleanupPrompts.tone(prefs()) == tone }, tone.label, tone.subtitle) { CleanupPrompts.selectTone(prefs(), tone) }

    /** A saved prompt, previewed by its first non-blank line: edit and delete buttons, and a radio. */
    private fun customRow(prompt: SavedCleanupPrompt): View {
        val preview = CleanupPrompts.preview(prompt.text)
        val edit = iconButton(R.drawable.ic_sym_edit_note, "Edit ${prompt.name}") { editPrompt(prompt) }
        val delete = iconButton(R.drawable.ic_sym_delete, "Delete ${prompt.name}") { confirmDelete(prompt) }
        val row = selectableRow({ selectedId == prompt.id }, prompt.name, preview, edit, delete) { CleanupPrompts.select(prefs(), prompt.id) }
        row.subtitle().apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        return row
    }

    /**
     * A prompt or tone row: [buttons] and a radio on the right. The row reports the radio's state to
     * TalkBack itself, so the radio only shows it.
     */
    private fun selectableRow(
        isChosen: () -> Boolean, title: String, subtitle: String, vararg buttons: View, select: () -> Unit,
    ): LinearLayout {
        val radio = MaterialRadioButton(this).also { it.isClickable = false; it.isFocusable = false }
        val trailing = LinearLayout(this).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        for (part in buttons) trailing.addView(part)
        trailing.addView(radio)
        val row = settingsRow(title, subtitle, trailing) {
            select()
            refresh()
        }
        onRefresh {
            val chosen = isChosen()
            radio.isChecked = chosen
            markCheckable(row, CheckableKind.RADIO, chosen)
        }
        return row
    }

    private fun showStyle(id: String) {
        val (_, title, text) = CleanupPrompts.options(prefs()).firstOrNull { it.id == id } ?: return
        val body = promptTextView().apply {
            setPadding(0, 0, 0, 0)
            this.text = text
        }
        // As tall as the text, up to 360 dp, and never taller than the dialog has room for
        // (landscape, split screen), so the buttons stay on screen.
        val scroll = CappedScroll(this, dp(BUILTIN_MAX_HEIGHT_DP)).apply {
            addView(body)
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, LP_WRAP)
        }
        showDialog(MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setView(dialogContent(scroll))
            .setPositiveButton("Copy to your prompts") { _, _ -> copyStyle(title, text) }
            .setNegativeButton("Close", null)
            .create(), DialogTags.BUILTIN, bundleOf(DialogTags.ARG_ID to id))
    }

    private fun copyStyle(title: String, text: String) {
        val name = CleanupPrompts.copyName(title, CleanupPrompts.load(prefs()).custom)
        editPrompt(existing = null, name = name, text = text)
    }

    private fun editPrompt(existing: SavedCleanupPrompt?, name: String = "", text: String = "") {
        val startName = existing?.name ?: name
        val startText = existing?.text ?: text
        val nameField = textField("Name", placeholder = "Meeting notes") {
            isSingleLine = true
            setText(startName)
        }
        val promptField = textField("Prompt") {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 4
            gravity = Gravity.TOP or Gravity.START
            setText(startText)
        }
        val builtIn = CleanupPrompts.settings(prefs())
        val insertStyle = MaterialButton(this)
        val insertLabel = "Insert the ${if (savedPromptSelected) builtIn.style()?.title.orEmpty() else CleanupPrompts.selectedName(prefs())} style"
        insertStyle.text = insertLabel
        insertStyle.setOnClickListener { promptField.input.setText(CleanupComposer.compose(builtIn)) }
        val adding = existing == null
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(if (adding) "Add prompt" else "Edit prompt")
            .setView(dialogContent(nameField, promptField, insertStyle))
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val savedName = nameField.input.text.toString().trim()
                val savedText = promptField.input.text.toString().trim()
                when {
                    savedName.isEmpty() -> toast("Enter a name")
                    savedText.isEmpty() -> toast("Enter a prompt")
                    else -> {
                        val saved = if (existing == null) CleanupPrompts.newPrompt(savedName, savedText)
                        else existing.copy(name = savedName, text = savedText)
                        CleanupPrompts.upsert(prefs(), saved)
                        dialog.dismiss()
                        showLists()
                    }
                }
            }
        }
        showDialog(dialog, DialogTags.PROMPT, existing?.let { bundleOf(DialogTags.ARG_ID to it.id) }, nameField.input, promptField.input)
    }

    override fun reopenDialog(tag: String, args: Bundle) {
        val id = args.getString(DialogTags.ARG_ID)
        when (tag) {
            DialogTags.BUILTIN -> showStyle(id ?: return)
            // A new prompt has no id; its name and text come back as the dialog's drafts.
            DialogTags.PROMPT -> editPrompt(
                if (id == null) null else CleanupPrompts.load(prefs()).custom.firstOrNull { it.id == id } ?: return
            )
            DialogTags.EXTRA -> editExtraInstructions()
            else -> super.reopenDialog(tag, args)
        }
    }

    private fun confirmDelete(prompt: SavedCleanupPrompt) {
        showDialog(MaterialAlertDialogBuilder(this)
            .setTitle("Delete ${prompt.name}?")
            .setMessage("This prompt is removed from the list. If it is selected, the built-in style you used last is used instead.")
            .setPositiveButton("Delete") { _, _ ->
                CleanupPrompts.delete(prefs(), prompt.id)
                showLists()
            }
            .setNegativeButton("Cancel", null)
            .create())
    }

    private companion object {
        const val BUILTIN_MAX_HEIGHT_DP = 360
    }
}
