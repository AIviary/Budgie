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
import androidx.core.widget.NestedScrollView
import com.google.android.material.R as MR
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.radiobutton.MaterialRadioButton

/** Pick Simple, Dev, or a saved custom cleanup prompt, and edit the saved prompts. */
class CleanupPromptsActivity : SettingsScreen() {

    override fun buildScreen(savedInstanceState: Bundle?) = showScreen()

    /** The selected prompt as of the last [refresh], read once for all rows (a JSON parse). */
    private var selectedId = ""

    override fun refresh() {
        selectedId = CleanupPrompts.load(prefs()).selectedId
        super.refresh()
    }

    override val listPrefs = setOf(Prefs.CUSTOM_CLEANUP_PROMPTS.key, Prefs.SELECTED_CLEANUP_PROMPT.key)

    /** The stored prompts the rows were built from. */
    private var shownPrompts: String? = null

    override fun rebuildIfStale() {
        if (CleanupPrompts.customJson(prefs()) != shownPrompts) showScreen(keepPosition = true) else refresh()
    }

    private fun showScreen(keepPosition: Boolean = false) {
        shownPrompts = CleanupPrompts.customJson(prefs())
        setScreen("Cleanup prompts", keepPosition = keepPosition) {
            addView(note(
                "The selected prompt is used for AI cleanup and for translation. " +
                    "The info button on a built-in prompt shows its text. From there you can copy it to your prompts and edit it. " +
                    "Simple cleanup uses the rewrite level and the switches below while it is selected."
            ))

            addView(sectionHeader("Built-in"))
            addView(builtinRow(
                CleanupPrompts.SIMPLE, CleanupPrompts.SIMPLE_TITLE, CleanupPrompts.SIMPLE_SUBTITLE,
            ))
            addView(builtinRow(
                CleanupPrompts.DEV, CleanupPrompts.DEV_TITLE, CleanupPrompts.DEV_SUBTITLE,
            ))

            if (CleanupPrompts.load(prefs()).selectedId == CleanupPrompts.SIMPLE) {
                addView(sectionHeader("Simple cleanup"))
                addView(note(
                    "The rewrite level sets the base prompt. The switches still add or drop their own rules, " +
                        "even when a switch conflicts with the level. Misheard words are always repaired."
                ))
                addView(choiceRow(
                    "How much the model may change the speaker's words",
                    Prefs.REWRITE_CHOICES,
                    current = { CleanupPrompts.rewriteLevel(prefs()) },
                    onPick = { prefs().edit { put(Prefs.SIMPLE_REWRITE_LEVEL, it) } },
                    unknownLabel = Prefs.REWRITE_CHOICES.first { it.first == Prefs.REWRITE_STANDARD }.second,
                ))
                addView(switchRow(
                    "Fix punctuation and capitalization", "",
                    Prefs.SIMPLE_FIX_RECOGNITION,
                ))
                addView(switchRow("End questions with a question mark", "", Prefs.SIMPLE_QUESTION_MARKS))
                addView(switchRow("Drop a restart, keep intended repetition", "", Prefs.SIMPLE_DROP_RESTARTS))
                addView(switchRow(
                    "Keep only the correction when the speaker corrects themselves", "",
                    Prefs.SIMPLE_KEEP_CORRECTIONS,
                ))
                addView(switchRow("Put lists of 3+ items on separate lines", "", Prefs.SIMPLE_FORMAT_LISTS))
                addView(switchRow(
                    "Spoken punctuation words become marks only when dictated", "",
                    Prefs.SIMPLE_SPOKEN_PUNCTUATION,
                ))
                addView(switchRow("Remove filler words (um, hmm, like)", "", Prefs.SIMPLE_REMOVE_FILLERS))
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
            addView(sectionHeader("Extra instructions"))
            val extra = extraRow()
            addView(extra)
            addView(navRow(
                "Export, import and sync", "Move your prompts and words to another phone",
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

    /** Simple or Dev: an info button that shows its text, and a radio; a tap on the row selects it. */
    private fun builtinRow(id: String, title: String, subtitle: String): View {
        val viewText = iconButton(R.drawable.ic_sym_info, "View $title") { showBuiltin(id) }
        return selectableRow(id, title, subtitle, viewText)
    }

    /** A saved prompt, previewed by its first non-blank line: edit and delete buttons, and a radio. */
    private fun customRow(prompt: SavedCleanupPrompt): View {
        val preview = CleanupPrompts.preview(prompt.text)
        val edit = iconButton(R.drawable.ic_sym_edit_note, "Edit ${prompt.name}") { editPrompt(prompt) }
        val delete = iconButton(R.drawable.ic_sym_delete, "Delete ${prompt.name}") { confirmDelete(prompt) }
        val row = selectableRow(prompt.id, prompt.name, preview, edit, delete)
        row.subtitle().apply {
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        return row
    }

    /**
     * A prompt row: [buttons] and a radio on the right. The row reports the radio's state to
     * TalkBack itself, so the radio only shows it.
     */
    private fun selectableRow(id: String, title: String, subtitle: String, vararg buttons: View): LinearLayout {
        val radio = MaterialRadioButton(this).also { it.isClickable = false; it.isFocusable = false }
        val trailing = LinearLayout(this).apply { gravity = Gravity.END or Gravity.CENTER_VERTICAL }
        for (part in buttons) trailing.addView(part)
        trailing.addView(radio)
        val row = settingsRow(title, subtitle, trailing) {
            CleanupPrompts.select(prefs(), id)
            showScreen(keepPosition = true)
        }
        onRefresh {
            val chosen = selectedId == id
            radio.isChecked = chosen
            markCheckable(row, CheckableKind.RADIO, chosen)
        }
        return row
    }

    private fun showBuiltin(id: String) {
        val title = CleanupPrompts.builtinTitle(id) ?: return
        val text = CleanupPrompts.builtinText(id, prefs()) ?: return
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
            .setPositiveButton("Copy to your prompts") { _, _ -> copyBuiltin(id) }
            .setNegativeButton("Close", null)
            .create(), DialogTags.BUILTIN, bundleOf(DialogTags.ARG_ID to id))
    }

    private fun copyBuiltin(id: String) {
        val text = CleanupPrompts.builtinText(id, prefs()) ?: return
        val name = CleanupPrompts.copyName(id, CleanupPrompts.load(prefs()).custom)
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
        val insertSimple = MaterialButton(this)
        insertSimple.setText("Insert Simple cleanup")
        insertSimple.setOnClickListener {
            promptField.input.setText(CleanupPrompts.composeSimple(CleanupPrompts.simpleRules(prefs())))
        }
        val adding = existing == null
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(if (adding) "Add prompt" else "Edit prompt")
            .setView(dialogContent(nameField, promptField, insertSimple))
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
            DialogTags.BUILTIN -> showBuiltin(id ?: return)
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
            .setMessage("This prompt is removed from the list. If it is selected, Simple cleanup is used instead.")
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
        const val BUILTIN_MAX_HEIGHT_DP = 360
    }
}
