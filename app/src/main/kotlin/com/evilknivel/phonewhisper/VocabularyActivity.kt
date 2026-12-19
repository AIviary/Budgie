package com.evilknivel.phonewhisper

import android.content.res.ColorStateList
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import androidx.core.content.edit
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.R as MR
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Your words and names: the spelling you want, and what the transcript may write instead. */
class VocabularyActivity : SettingsScreen() {

    private var filter = ""
    private lateinit var listContainer: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showScreen()
    }

    private fun entries() = Vocabulary.parse(prefs().getString(Prefs.VOCABULARY, null)).entries

    private fun showScreen(keepPosition: Boolean = false) {
        setScreen("Vocabulary", keepPosition = keepPosition) {
            addView(note(
                "Each row is the spelling you want. Heard spellings are replaced with that term, " +
                    "as whole words. AI cleanup is also told the terms. A name like iPhone is fixed " +
                    "when only the capitals differ."
            ))

            val current = entries()
            if (current.isNotEmpty()) {
                val field = textField("Filter", placeholder = "Claude") {
                    isSingleLine = true
                    setText(filter)
                    doAfterTextChanged {
                        filter = it?.toString().orEmpty()
                        fillList()
                    }
                }
                addView(field, LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                    setMargins(dp(16), dp(8), dp(16), dp(8))
                })
            }

            listContainer = vertical(0)
            addView(listContainer)
            fillList()

            addView(settingsRow("Add word", "Correct spelling, and what the transcript says instead", icon = R.drawable.ic_sym_spellcheck) {
                editEntry(null)
            })
        }
    }

    private fun fillList() {
        if (!::listContainer.isInitialized) return
        listContainer.removeAllViews()
        val query = filter.trim()
        val shown = entries().withIndex().filter { (_, entry) ->
            query.isEmpty() ||
                entry.term.contains(query, ignoreCase = true) ||
                entry.heard.any { it.contains(query, ignoreCase = true) }
        }
        if (entries().isEmpty()) {
            listContainer.addView(note("No words yet. Add a name or a word you want spelled your way."))
            return
        }
        if (shown.isEmpty()) {
            listContainer.addView(note("No words match this filter."))
            return
        }
        for ((index, entry) in shown) listContainer.addView(entryRow(index, entry))
    }

    private fun entryRow(index: Int, entry: VocabularyEntry): View {
        val deleteBtn = MaterialButton(this, null, MR.attr.materialIconButtonStyle).apply {
            setIconResource(R.drawable.ic_sym_delete)
            iconTint = ColorStateList.valueOf(attrColor(MR.attr.colorOnSurfaceVariant))
            contentDescription = "Delete ${entry.term}"
            setOnClickListener { confirmDelete(index, entry) }
        }
        val subtitle = if (entry.heard.isEmpty()) "Spell this way"
        else "Heard as: " + entry.heard.joinToString(", ")
        return settingsRow(entry.term, subtitle, deleteBtn) { editEntry(index) }
    }

    private fun editEntry(index: Int?) {
        val existing = index?.let { entries().getOrNull(it) }
        val termField = textField("Correct spelling", placeholder = "Claude Code") {
            isSingleLine = true
            setText(existing?.term.orEmpty())
        }
        val heardField = textField("Heard as", placeholder = "cloud code\nclawed code") {
            inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            minLines = 3
            gravity = Gravity.TOP or Gravity.START
            setText(existing?.heard?.joinToString("\n").orEmpty())
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(if (existing == null) "Add word" else "Edit word")
            .setMessage("One heard spelling per line. Each one is replaced with the correct spelling.")
            .setView(dialogContent(termField, heardField))
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val term = termField.input.text.toString()
                val heard = heardField.input.text.toString().lineSequence().toList()
                val error = Vocabulary.editorError(entries(), index, term, heard)
                if (error != null) {
                    toast(error)
                    return@setOnClickListener
                }
                val saved = Vocabulary.normalizeEntry(term, heard)
                val updated = entries().toMutableList()
                if (index == null) updated += saved else updated[index] = saved
                prefs().edit { putString(Prefs.VOCABULARY, Vocabulary.format(updated)) }
                dialog.dismiss()
                showScreen(keepPosition = true)
            }
        }
        dialog.show()
    }

    private fun confirmDelete(index: Int, entry: VocabularyEntry) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete ${entry.term}?")
            .setPositiveButton("Delete") { _, _ ->
                val updated = entries().toMutableList()
                if (index in updated.indices) updated.removeAt(index)
                prefs().edit { putString(Prefs.VOCABULARY, Vocabulary.format(updated)) }
                showScreen(keepPosition = true)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }
}
