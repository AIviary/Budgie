package io.github.oorgalorg.budgie

import android.content.DialogInterface
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import androidx.core.content.edit
import androidx.core.os.bundleOf
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.R as MR
import com.google.android.material.button.MaterialButton
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** Your words and names: the spelling you want, and what the transcript may write instead. */
class VocabularyActivity : SettingsScreen() {

    private var filter = ""
    private lateinit var listContainer: LinearLayout
    private val fileActions = PromptVocabularyActions(this) { showScreen(keepPosition = true) }

    override fun buildScreen(savedInstanceState: Bundle?) = showScreen()

    override fun onResume() {
        if (::listContainer.isInitialized) showScreen(keepPosition = true)
        super.onResume()
    }

    private fun rawVocabulary() = prefs()[Prefs.VOCABULARY]

    private fun entries() = Vocabulary.parse(rawVocabulary()).entries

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
                        applyFilter()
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
            addView(settingsRow("Edit as text", "Paste or edit the whole list", icon = R.drawable.ic_sym_edit_note) {
                editAsText()
            })
            fileActions.addRows(this)
        }
    }

    /** One row per entry, built once per screen; the filter only hides and shows them. */
    private var rows: List<Pair<VocabularyEntry, View>> = emptyList()
    private var noMatch: View? = null

    private fun fillList() {
        val all = entries()
        if (all.isEmpty()) {
            rows = emptyList()
            noMatch = null
            listContainer.addView(note("No words yet. Add a name or a word you want spelled your way."))
            return
        }
        rows = all.mapIndexed { index, entry -> entry to entryRow(index, entry) }
        rows.forEach { listContainer.addView(it.second) }
        noMatch = note("No words match this filter.").also { listContainer.addView(it) }
        applyFilter()
    }

    private fun applyFilter() {
        val query = filter.trim()
        var any = false
        for ((entry, row) in rows) {
            val match = query.isEmpty() ||
                entry.term.contains(query, ignoreCase = true) ||
                entry.heard.any { it.contains(query, ignoreCase = true) }
            row.visibility = if (match) View.VISIBLE else View.GONE
            any = any || match
        }
        noMatch?.visibility = if (any) View.GONE else View.VISIBLE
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

    /**
     * Add (null) or edit the entry at [index]: the spelling to keep and one heard spelling per
     * line. A save replaces or adds only that entry's line in the stored text, so comments and
     * entries past [Vocabulary.MAX_ENTRIES] stay.
     */
    private fun editEntry(index: Int?) {
        val editing = index?.let { entries().getOrNull(it) ?: return }
        val termField = textField("Correct spelling", placeholder = "Claude Code") {
            isSingleLine = true
            setText(editing?.term.orEmpty())
        }
        val heardField = textField("Heard as", placeholder = "cloud code\nclawed code") {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            setMinLines(HEARD_MIN_LINES)
            gravity = Gravity.START or Gravity.TOP
            setText(editing?.heard.orEmpty().joinToString("\n"))
        }
        val editor = MaterialAlertDialogBuilder(this)
            .setTitle(if (editing == null) "Add word" else "Edit word")
            .setMessage("One heard spelling per line. Each one is replaced with the correct spelling.")
            .setView(dialogContent(termField, heardField))
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
            .create()
        // Save checks first and keeps the dialog open with a toast when something is wrong.
        editor.setOnShowListener {
            editor.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val term = termField.input.text.toString()
                val heard = heardField.input.text.toString().lines()
                val problem = Vocabulary.editorError(entries(), index, term, heard)
                if (problem != null) {
                    toast(problem)
                    return@setOnClickListener
                }
                val entry = Vocabulary.normalizeEntry(term, heard)
                val stored = rawVocabulary()
                val updated = if (index == null) Vocabulary.appendEntry(stored, entry)
                else Vocabulary.replaceEntry(stored, index, entry)
                prefs().edit { put(Prefs.VOCABULARY, updated) }
                PromptVocabularySync.afterLocalEdit(this@VocabularyActivity)
                editor.dismiss()
                showScreen(keepPosition = true)
            }
        }
        showDialog(editor, DialogTags.ENTRY, bundleOf(DialogTags.ARG_INDEX to (index ?: -1)), termField.input, heardField.input)
    }

    override fun reopenDialog(tag: String, args: Bundle) = when (tag) {
        // The entry is still at its index: the list only changes through these dialogs.
        DialogTags.ENTRY -> editEntry(args.getInt(DialogTags.ARG_INDEX).takeIf { it >= 0 })
        DialogTags.TEXT -> editAsText()
        else -> super.reopenDialog(tag, args)
    }

    /** The whole list as text, one entry per line, for pasting or editing many at once. */
    private fun editAsText() {
        val field = textField("Words and names", placeholder = "Claude Code = cloud code, clawed code\niPhone") {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE or
                InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            minLines = 6
            gravity = Gravity.TOP or Gravity.START
            setText(rawVocabulary().orEmpty())
        }
        showDialog(MaterialAlertDialogBuilder(this)
            .setTitle("Edit as text")
            .setMessage(
                "One word or name per line. After \"=\", list what the transcript says instead, separated by commas. " +
                    "Lines that start with # are comments. Only the first ${Vocabulary.MAX_ENTRIES} words are used."
            )
            .setView(dialogContent(field))
            .setPositiveButton("Save") { _, _ ->
                prefs().edit { put(Prefs.VOCABULARY, field.input.text.toString().trim()) }
                PromptVocabularySync.afterLocalEdit(this@VocabularyActivity)
                showScreen(keepPosition = true)
            }
            .setNegativeButton("Cancel", null)
            .create(), DialogTags.TEXT, null, field.input)
    }

    private fun confirmDelete(index: Int, entry: VocabularyEntry) {
        showDialog(MaterialAlertDialogBuilder(this)
            .setTitle("Delete ${entry.term}?")
            .setPositiveButton("Delete") { _, _ ->
                prefs().edit { put(Prefs.VOCABULARY, Vocabulary.removeEntry(rawVocabulary(), index)) }
                PromptVocabularySync.afterLocalEdit(this@VocabularyActivity)
                showScreen(keepPosition = true)
            }
            .setNegativeButton("Cancel", null)
            .create())
    }

    private companion object {
        /** Room for a few heard spellings without scrolling. */
        const val HEARD_MIN_LINES = 3
    }
}
