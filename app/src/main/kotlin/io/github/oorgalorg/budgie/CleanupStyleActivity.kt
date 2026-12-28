package io.github.oorgalorg.budgie

import android.content.Context
import android.content.DialogInterface
import android.content.Intent
import android.os.Bundle
import android.view.View
import androidx.activity.OnBackPressedCallback
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.lifecycle.Lifecycle
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.radiobutton.MaterialRadioButton

/**
 * One cleanup style and every setting it is made of, with an example of what they do. A style of
 * the user's own is changed at once. A built-in one stays as it is: changes are a [draft] until
 * they are saved as a style of their own.
 */
class CleanupStyleActivity : SettingsScreen() {
    /** A [CleanupStyle.id] or that of a [SavedCleanupPrompt] with settings. */
    private var id = CleanupStyle.EVERYDAY.id
    /** The changed settings of a built-in style, not saved yet. */
    private var draft: CleanupSettings? = null
    /** What the rows show; read once per refresh. */
    private var settings = CleanupSettings()
    private var inUse = false
    private var shownName = ""

    private val preset: CleanupStyle? get() = CleanupStyle.entries.firstOrNull { it.id == id }
    /** The style of the user's own, from the last [refresh] or [showScreen]. */
    private var ownStyle: SavedCleanupPrompt? = null
    private fun own(): SavedCleanupPrompt? = ownStyle
    /** The saved-list JSON [ownStyle] was read from. */
    private var shownJson: String? = null

    private fun readOwn(): CleanupPromptStore {
        shownJson = CleanupPrompts.customJson(prefs())
        val store = CleanupPrompts.load(prefs())
        ownStyle = store.custom.firstOrNull { it.id == id && it.settings != null }
        return store
    }

    private val askBeforeLeaving = object : OnBackPressedCallback(false) {
        override fun handleOnBackPressed() = askName(leaving = true)
    }

    override val listPrefs = setOf(Prefs.CUSTOM_CLEANUP_PROMPTS.key)

    override fun rebuildIfStale() {
        val json = CleanupPrompts.customJson(prefs())
        // Same list: [onResume] refreshes on start; a toggle already refreshed.
        if (json == shownJson) return
        readOwn()
        val name = preset?.title ?: own()?.name
        when (name) {
            // Deleted here, or by a sync or an import.
            null -> finish()
            shownName -> refresh()
            else -> showScreen(keepPosition = true)
        }
    }

    override fun buildScreen(savedInstanceState: Bundle?) {
        id = savedInstanceState?.getString(ID) ?: intent.getStringExtra(ID) ?: id
        draft = CleanupSettings.parse(savedInstanceState?.getString(DRAFT))
        onBackPressedDispatcher.addCallback(this, askBeforeLeaving)
        showScreen()
    }

    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        state.putString(ID, id)
        state.putString(DRAFT, draft?.encode())
    }

    override fun refresh() {
        val store = readOwn()
        settings = draft ?: preset?.let { CleanupPrompts.preset(prefs(), it) } ?: own()?.settings ?: settings
        val selected = CleanupPrompts.selectedId(store, prefs())
        inUse = selected == id
        askBeforeLeaving.isEnabled = draft != null
        super.refresh()
    }

    private fun showScreen(keepPosition: Boolean = false) {
        // The example is drawn from [settings] before [onResume] refreshes.
        refresh()
        shownName = preset?.title ?: own()?.name.orEmpty()
        val result = exampleText()
        setScreen(shownName, bottomBar = exampleBar(result), keepPosition = keepPosition) {
            addExample(result) { settings }

            addView(useRow())
            if (preset != null) {
                val save = reportAsButton(settingsRow(
                    "Save as my own style", "$shownName itself stays as it was", icon = R.drawable.ic_sym_edit_note,
                ) { askName(leaving = false) })
                addView(save)
                onRefresh { save.isVisible = draft != null }
                addView(note("Change anything below to make a style of your own from this one."))
            }

            addView(sectionHeader("Word changes"))
            addView(choiceRow(
                "How much the words may change", Wording.entries.map { it to it.label },
                current = { settings.wording }, onPick = { change(settings.copy(wording = it)) },
                descriptions = Wording.entries.map { it.description },
            ))

            addView(sectionHeader("Speech"))
            addView(switch("Remove filler words", "Um, uh, hmm, huh, like, you know", { it.removeFillers }) { s, on -> s.copy(removeFillers = on) })
            addView(switch(
                "Drop restarted phrases", "\"I need, I know we need eggs\" becomes \"I know we need eggs\"",
                { it.dropRestarts },
            ) { s, on -> s.copy(dropRestarts = on) })
            addView(switch(
                "Keep only the correction", "\"Tuesday, I mean Wednesday\" becomes \"Wednesday\"",
                { it.keepCorrections },
            ) { s, on -> s.copy(keepCorrections = on) })

            addView(sectionHeader("Punctuation and layout"))
            addView(switch(
                "Fix punctuation and capitalization", "Counts for Keep my words; rewritten sentences always have it",
                { it.punctuation },
            ) { s, on -> s.copy(punctuation = on) })
            addView(switch("End questions with a question mark", "", { it.questionMarks }) { s, on -> s.copy(questionMarks = on) })
            addView(switch(
                "Spoken punctuation", "\"Hello comma world\" becomes \"Hello, world\"",
                { it.spokenPunctuation },
            ) { s, on -> s.copy(spokenPunctuation = on) })
            addView(switch("Make lists", "3 or more items go on separate lines", { it.formatLists }) { s, on -> s.copy(formatLists = on) })

            addView(sectionHeader("Special"))
            addView(switch(
                "Technical terms", "Names of programs, spoken symbols, and \"command: …\" for a shell command",
                { it.technical },
            ) { s, on -> s.copy(technical = on) })
            addView(note("Misheard words and missing letters are always repaired."))

            if (preset == null) {
                addView(sectionHeader("This style"))
                addView(reportAsButton(settingsRow("Rename", "", icon = R.drawable.ic_sym_edit_note) { askName(leaving = false) }))
                addView(reportAsButton(settingsRow("Delete", "", icon = R.drawable.ic_sym_delete) { confirmDelete() }))
            }
        }
        // First build is before resume; [onResume] refreshes then. A rebuild while resumed fills the new rows.
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) refresh()
    }

    private fun useRow() = MaterialRadioButton(this).let { radio ->
        radio.isClickable = false
        radio.isFocusable = false
        settingsRow("Use this style", "For every app without a style of its own", radio) {
            CleanupPrompts.selectId(prefs(), id)
            refresh()
        }.also { row ->
            onRefresh {
                // While there are changes to save, "this style" could mean either.
                row.isVisible = draft == null
                radio.isChecked = inUse
                markCheckable(row, CheckableKind.RADIO, inUse)
            }
        }
    }

    private fun switch(
        title: String, subtitle: String, get: (CleanupSettings) -> Boolean, set: (CleanupSettings, Boolean) -> CleanupSettings,
    ) = toggleRow(title, subtitle, get = { get(settings) }, set = { change(set(settings, it)) })

    /** The caller, a row, refreshes the screen. */
    private fun change(changed: CleanupSettings) {
        val style = preset
        if (style == null) {
            val own = own() ?: return
            CleanupPrompts.upsert(prefs(), CleanupPrompts.ownStyle(own.name, changed, id))
        } else if (changed.style() == style) {
            // Back to the built-in settings, of which Compact has two.
            if (style == CleanupStyle.COMPACT) CleanupPrompts.setCompactLength(prefs(), changed.wording)
            draft = null
        } else draft = changed
    }

    /** Names the [draft] and saves it, or renames a style of the user's own. [leaving]: closes the screen after that. */
    private fun askName(leaving: Boolean) {
        val changed = draft
        val field = textField("Name", placeholder = "Work emails") {
            isSingleLine = true
            setText(preset?.let { CleanupPrompts.ownName(it, CleanupPrompts.load(prefs()).custom) } ?: shownName)
        }
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(if (changed != null) "Save as my own style?" else "Rename style")
            .setView(dialogContent(field))
            .setPositiveButton("Save", null)
            .setNegativeButton("Cancel", null)
        if (changed != null) builder.setMessage("It joins your styles and the hot bar. ${preset?.title} stays as it was.")
        if (leaving) builder.setNeutralButton("Discard") { _, _ ->
            draft = null
            finish()
        }
        val dialog = builder.create()
        dialog.setOnShowListener {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val name = field.input.text.toString().trim()
                if (name.isEmpty()) {
                    toast("Enter a name")
                    return@setOnClickListener
                }
                dialog.dismiss()
                save(name, changed)
                if (leaving) finish() else showScreen(keepPosition = true)
            }
        }
        showDialog(dialog, DialogTags.STYLE_NAME, bundleOf(LEAVING to leaving), field.input)
    }

    private fun save(name: String, changed: CleanupSettings?) {
        if (changed != null) {
            // A new one is also the one in use from now on.
            val style = CleanupPrompts.ownStyle(name, changed)
            id = style.id
            draft = null
            CleanupPrompts.upsert(prefs(), style)
            toast("$name is saved and in use")
        } else own()?.let { CleanupPrompts.upsert(prefs(), it.copy(name = name)) }
    }

    private fun confirmDelete() {
        showDialog(MaterialAlertDialogBuilder(this)
            .setTitle("Delete $shownName?")
            .setMessage("If it is in use, the built-in style you used last is used instead.")
            .setPositiveButton("Delete") { _, _ ->
                CleanupPrompts.delete(prefs(), id)
                finish()
            }
            .setNegativeButton("Cancel", null)
            .create())
    }

    override fun reopenDialog(tag: String, args: Bundle) {
        if (tag == DialogTags.STYLE_NAME) askName(args.getBoolean(LEAVING)) else super.reopenDialog(tag, args)
    }

    companion object {
        private const val ID = "style"
        private const val DRAFT = "draft"
        private const val LEAVING = "leaving"

        fun intent(context: Context, id: String): Intent = Intent(context, CleanupStyleActivity::class.java).putExtra(ID, id)
    }
}
