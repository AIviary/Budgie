package io.github.oorgalorg.budgie

import android.content.DialogInterface
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.os.bundleOf
import androidx.core.widget.NestedScrollView
import com.google.android.material.R as MR
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.radiobutton.MaterialRadioButton

/** Pick Simple, Dev, or a saved custom cleanup prompt, and edit the saved prompts. */
class CleanupPromptsActivity : SettingsScreen() {

    private lateinit var fileActions: PromptVocabularyActions

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        fileActions = PromptVocabularyActions(this) { showScreen(keepPosition = true) }
        showScreen()
    }

    override fun onResume() {
        super.onResume()
        showScreen(keepPosition = true)
    }

    /** The selected prompt as of the last [refresh], read once for all rows (a JSON parse). */
    private var selectedId = ""

    override fun refresh() {
        selectedId = CleanupPrompts.load(prefs()).selectedId
        super.refresh()
    }

    private fun showScreen(keepPosition: Boolean = false) {
        setScreen("Cleanup prompts", keepPosition = keepPosition) {
            addView(note(
                "The selected prompt is used for AI cleanup and for translation. " +
                    "The info button on a built-in prompt shows its text. From there you can copy it to your prompts and edit it."
            ))

            addView(sectionHeader("Built-in"))
            addView(builtinRow(
                CleanupPrompts.SIMPLE, CleanupPrompts.SIMPLE_TITLE, CleanupPrompts.SIMPLE_SUBTITLE,
            ))
            addView(builtinRow(
                CleanupPrompts.DEV, CleanupPrompts.DEV_TITLE, CleanupPrompts.DEV_SUBTITLE,
            ))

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
            fileActions.addRows(this)
        }
        refresh()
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

    private fun builtinRow(id: String, title: String, subtitle: String): View {
        val radio = MaterialRadioButton(this).apply { isClickable = false }
        val viewBtn = iconButton(R.drawable.ic_sym_info, "View $title") { showBuiltin(id) }
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(viewBtn)
            addView(radio)
        }
        val row = settingsRow(title, subtitle, actions) {
            CleanupPrompts.select(prefs(), id)
            PromptVocabularySync.afterLocalEdit(this)
            refresh()
        }
        onRefresh { radio.isChecked = selectedId == id }
        return row
    }

    private fun customRow(prompt: SavedCleanupPrompt): View {
        val radio = MaterialRadioButton(this).apply { isClickable = false }
        val editBtn = iconButton(R.drawable.ic_sym_edit_note, "Edit ${prompt.name}") { editPrompt(prompt) }
        val deleteBtn = iconButton(R.drawable.ic_sym_delete, "Delete ${prompt.name}") { confirmDelete(prompt) }
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(editBtn)
            addView(deleteBtn)
            addView(radio)
        }
        val preview = CleanupPrompts.preview(prompt.text)
        val row = settingsRow(prompt.name, preview, actions) {
            CleanupPrompts.select(prefs(), prompt.id)
            PromptVocabularySync.afterLocalEdit(this)
            refresh()
        }
        onRefresh { radio.isChecked = selectedId == prompt.id }
        return row
    }

    private fun showBuiltin(id: String) {
        val title = CleanupPrompts.builtinTitle(id) ?: return
        val text = CleanupPrompts.builtinText(id) ?: return
        val body = promptTextView().apply {
            setPadding(0, 0, 0, 0)
            this.text = text
        }
        val scroll = NestedScrollView(this).apply {
            addView(body)
            layoutParams = LinearLayout.LayoutParams(LP_MATCH, dp(360))
        }
        showDialog(MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setView(dialogContent(scroll))
            .setPositiveButton("Copy to your prompts") { _, _ -> copyBuiltin(id) }
            .setNegativeButton("Close", null)
            .create(), DIALOG_BUILTIN, bundleOf("id" to id))
    }

    private fun copyBuiltin(id: String) {
        val text = CleanupPrompts.builtinText(id) ?: return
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
        val adding = existing == null
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(if (adding) "Add prompt" else "Edit prompt")
            .setView(dialogContent(nameField, promptField))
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
                        PromptVocabularySync.afterLocalEdit(this@CleanupPromptsActivity)
                        dialog.dismiss()
                        showScreen(keepPosition = true)
                    }
                }
            }
        }
        showDialog(dialog, DIALOG_PROMPT, bundleOf("id" to existing?.id), nameField.input, promptField.input)
    }

    override fun reopenDialog(tag: String, args: Bundle) {
        val id = args.getString("id")
        when (tag) {
            DIALOG_BUILTIN -> showBuiltin(id ?: return)
            // A new prompt has no id; its name and text come back as the dialog's drafts.
            DIALOG_PROMPT -> editPrompt(
                if (id == null) null else CleanupPrompts.load(prefs()).custom.firstOrNull { it.id == id } ?: return
            )
            else -> super.reopenDialog(tag, args)
        }
    }

    private fun confirmDelete(prompt: SavedCleanupPrompt) {
        showDialog(MaterialAlertDialogBuilder(this)
            .setTitle("Delete ${prompt.name}?")
            .setMessage("This prompt is removed from the list. If it is selected, Simple cleanup is used instead.")
            .setPositiveButton("Delete") { _, _ ->
                CleanupPrompts.delete(prefs(), prompt.id)
                PromptVocabularySync.afterLocalEdit(this@CleanupPromptsActivity)
                showScreen(keepPosition = true)
            }
            .setNegativeButton("Cancel", null)
            .create())
    }

    private companion object {
        const val DIALOG_BUILTIN = "builtin"
        const val DIALOG_PROMPT = "prompt"
    }
}
