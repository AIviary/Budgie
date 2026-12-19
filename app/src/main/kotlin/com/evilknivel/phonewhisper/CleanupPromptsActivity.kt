package com.evilknivel.phonewhisper

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import com.google.android.material.R as MR
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.radiobutton.MaterialRadioButton

/** Pick Simple, Dev, or a saved custom cleanup prompt, and edit the saved prompts. */
class CleanupPromptsActivity : SettingsScreen() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        CleanupPrompts.migratePrefs(prefs())
        showScreen()
    }

    private fun showScreen(keepPosition: Boolean = false) {
        setScreen("Cleanup prompts", keepPosition = keepPosition) {
            addView(note(
                "The selected prompt is used for AI cleanup and for translation. " +
                    "Simple and Dev stay as they are. Save your own prompts below."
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
        }
    }

    private fun builtinRow(id: String, title: String, subtitle: String): View {
        val radio = MaterialRadioButton(this).apply { isClickable = false }
        val row = settingsRow(title, subtitle, radio) {
            CleanupPrompts.select(prefs(), id)
            refresh()
        }
        onRefresh { radio.isChecked = CleanupPrompts.load(prefs()).selectedId == id }
        return row
    }

    private fun customRow(prompt: SavedCleanupPrompt): View {
        val radio = MaterialRadioButton(this).apply { isClickable = false }
        val editBtn = MaterialButton(this, null, MR.attr.materialIconButtonStyle).apply {
            setIconResource(R.drawable.ic_sym_edit_note)
            iconTint = ColorStateList.valueOf(attrColor(MR.attr.colorOnSurfaceVariant))
            contentDescription = "Edit ${prompt.name}"
            setOnClickListener { editPrompt(prompt) }
        }
        val deleteBtn = MaterialButton(this, null, MR.attr.materialIconButtonStyle).apply {
            setIconResource(R.drawable.ic_sym_delete)
            iconTint = ColorStateList.valueOf(attrColor(MR.attr.colorOnSurfaceVariant))
            contentDescription = "Delete ${prompt.name}"
            setOnClickListener { confirmDelete(prompt) }
        }
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            addView(editBtn)
            addView(deleteBtn)
            addView(radio)
        }
        val preview = CleanupPromptStore(prompt.id, listOf(prompt)).preview(prompt.text)
        val row = settingsRow(prompt.name, preview, actions) {
            CleanupPrompts.select(prefs(), prompt.id)
            refresh()
        }
        onRefresh { radio.isChecked = CleanupPrompts.load(prefs()).selectedId == prompt.id }
        return row
    }

    private fun editPrompt(existing: SavedCleanupPrompt?) {
        val nameField = textField("Name", placeholder = "Meeting notes") {
            isSingleLine = true
            setText(existing?.name.orEmpty())
        }
        val promptField = textField("Prompt") {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 4
            gravity = Gravity.TOP or Gravity.START
            setText(existing?.text.orEmpty())
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(if (existing == null) "Add prompt" else "Edit prompt")
            .setView(dialogContent(nameField, promptField))
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val name = nameField.input.text.toString().trim()
                val text = promptField.input.text.toString().trim()
                when {
                    name.isEmpty() -> toast("Enter a name")
                    text.isEmpty() -> toast("Enter a prompt")
                    else -> {
                        val saved = if (existing == null) CleanupPrompts.newPrompt(name, text)
                        else existing.copy(name = name, text = text)
                        CleanupPrompts.upsert(prefs(), saved)
                        dialog.dismiss()
                        showScreen(keepPosition = true)
                    }
                }
            }
        }
        dialog.show()
    }

    private fun confirmDelete(prompt: SavedCleanupPrompt) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete ${prompt.name}?")
            .setMessage("This prompt is removed from the list. If it is selected, Simple cleanup is used instead.")
            .setPositiveButton("Delete") { _, _ ->
                CleanupPrompts.delete(prefs(), prompt.id)
                showScreen(keepPosition = true)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
