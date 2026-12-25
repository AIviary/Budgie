package io.github.oorgalorg.budgie

import android.content.Context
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
import androidx.core.widget.NestedScrollView
import com.google.android.material.R as MR
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.radiobutton.MaterialRadioButton
import io.github.oorgalorg.budgie.Prefs.cleanupMode

/**
 * "Cleanup": when to clean up and with which service; pick a built-in [CleanupStyle], Custom (settings of the user's own, made in
 * [CleanupAdvancedActivity]) or a saved prompt, pick the [Tone], and edit the saved prompts.
 */
class CleanupPromptsActivity : SettingsScreen() {

    override fun buildScreen(savedInstanceState: Bundle?) = showScreen()

    /** The row in use as of the last [refresh], read once for all rows (a JSON parse). */
    private var selectedId = ""

    override fun refresh() {
        selectedId = CleanupPrompts.selectedId(prefs())
        super.refresh()
    }

    private val savedPromptSelected: Boolean
        get() = selectedId != CUSTOM_ID && CleanupStyle.entries.none { it.id == selectedId }

    override val listPrefs = setOf(Prefs.CUSTOM_CLEANUP_PROMPTS.key, Prefs.SELECTED_CLEANUP_PROMPT.key)

    /** The stored prompts the rows were built from. */
    private var shownPrompts: String? = null

    override fun rebuildIfStale() {
        if (CleanupPrompts.customJson(prefs()) != shownPrompts) showScreen(keepPosition = true) else refresh()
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
            addView(sectionHeader("Style: how much changes"))
            addView(note(
                "Style is how much Budgie changes. Tone is how the result sounds. Both are used for AI cleanup " +
                    "and for translation. Every style repairs misheard words, missing letters and wrong punctuation."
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
                addView(styleRow(style.id, style.title, style.subtitle) { CleanupPrompts.selectStyle(prefs(), style) })
            }
            val custom = styleRow(CUSTOM_ID, CleanupPrompts.CUSTOM_TITLE, "") { CleanupPrompts.selectCustom(prefs()) }
            val customSummary = custom.subtitle()
            addView(custom)
            // Always there: Compact may be in use only in some apps.
            addView(choiceRow(
                "Compact length", Wording.COMPACT.map { it to it.label },
                R.drawable.ic_sym_content_cut,
                current = { CleanupPrompts.compactLength(prefs()) }, onPick = { CleanupPrompts.setCompactLength(prefs(), it) },
                descriptions = Wording.COMPACT.map { it.compactDescription },
                message = "Used when Compact is the style.",
            ))
            addView(note("Used when Compact is the style."))
            val advanced = navRow(
                "Advanced", "See and change what the style does", CleanupAdvancedActivity::class.java, R.drawable.ic_sym_tune,
            )
            addView(advanced)
            onRefresh {
                val own = CleanupPrompts.customSettings(prefs())
                custom.isVisible = own != null
                customSummary.text = own?.summary().orEmpty()
                customSummary.isVisible = own != null
                // A saved prompt is sent as written: there is nothing to set.
                advanced.isVisible = !savedPromptSelected
            }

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
            val store = CleanupPrompts.load(prefs())
            if (store.custom.isEmpty()) {
                addView(note("No saved prompts yet. Add one to reuse it later."))
            } else {
                for (prompt in store.custom) addView(customRow(prompt))
            }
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
            addView(navRow(
                "Backup and sync", "Move your prompts and words to another phone",
                PromptVocabularyActivity::class.java, R.drawable.ic_sym_link,
            ))
        }
        refresh()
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

    /** A built-in style or Custom: an info button that shows its prompt, and a radio. */
    private fun styleRow(id: String, title: String, subtitle: String, select: () -> Unit): LinearLayout {
        val viewText = iconButton(R.drawable.ic_sym_info, "View $title") { showStyle(id) }
        return selectableRow({ selectedId == id }, title, subtitle, viewText, select = select)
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
     * A style, prompt or tone row: [buttons] and a radio on the right. The row reports the radio's state to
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

    /** The title and prompt behind a style row; null for Custom once there is none. */
    private fun titleAndPrompt(id: String): Pair<String, String>? {
        val style = CleanupStyle.entries.firstOrNull { it.id == id }
        val settings = style?.let { CleanupPrompts.preset(prefs(), it) } ?: CleanupPrompts.customSettings(prefs()).takeIf { id == CUSTOM_ID } ?: return null
        return (style?.title ?: CleanupPrompts.CUSTOM_TITLE) to CleanupComposer.compose(settings)
    }

    private fun showStyle(id: String) {
        val (title, text) = titleAndPrompt(id) ?: return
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
        val insertLabel = "Insert the ${builtIn.style()?.title ?: CleanupPrompts.CUSTOM_TITLE} style"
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
                        showScreen(keepPosition = true)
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
                showScreen(keepPosition = true)
            }
            .setNegativeButton("Cancel", null)
            .create())
    }

    /** A scroll that wraps its content but is at most [cap] pixels tall, and at most what its parent offers. */
    private class CappedScroll(context: Context, private val cap: Int) : NestedScrollView(context) {
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(cappedHeight(heightMeasureSpec, cap), MeasureSpec.AT_MOST))
        }
    }

    private companion object {
        const val CUSTOM_ID = CleanupPrompts.CUSTOM_ID
        const val BUILTIN_MAX_HEIGHT_DP = 360
    }
}
