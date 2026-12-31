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
        val name = preset?.title?.let(::getString) ?: own()?.name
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
        shownName = preset?.title?.let(::getString) ?: own()?.name.orEmpty()
        val result = exampleText()
        setScreen(shownName, bottomBar = exampleBar(result), keepPosition = keepPosition) {
            addExample(result) { settings }

            addView(useRow())
            if (preset != null) {
                val save = reportAsButton(settingsRow(
                    getString(R.string.save_as_my_own_style), getString(R.string.itself_stays_as_it_was, shownName), icon = R.drawable.ic_sym_edit_note,
                ) { askName(leaving = false) })
                addView(save)
                onRefresh { save.isVisible = draft != null }
                addView(note(getString(R.string.change_anything_below_to_make)))
            }

            addView(sectionHeader(getString(R.string.word_changes)))
            addView(choiceRow(
                getString(R.string.how_much_the_words_may), Wording.entries.map { it to getString(it.label) },
                current = { settings.wording }, onPick = { change(settings.copy(wording = it)) },
                descriptions = Wording.entries.map { getString(it.description) },
            ))

            addView(sectionHeader(getString(R.string.speech)))
            addView(switch(getString(R.string.remove_filler_words), getString(R.string.um_uh_hmm_huh_like), { it.removeFillers }) { s, on -> s.copy(removeFillers = on) })
            addView(switch(
                getString(R.string.drop_restarted_phrases), getString(R.string.i_need_i_know_we),
                { it.dropRestarts },
            ) { s, on -> s.copy(dropRestarts = on) })
            addView(switch(
                getString(R.string.keep_only_the_correction), getString(R.string.tuesday_i_mean_wednesday_becomes),
                { it.keepCorrections },
            ) { s, on -> s.copy(keepCorrections = on) })

            addView(sectionHeader(getString(R.string.punctuation_and_layout)))
            addView(switch(
                getString(R.string.fix_punctuation_and_capitalization), getString(R.string.counts_for_keep_my_words),
                { it.punctuation },
            ) { s, on -> s.copy(punctuation = on) })
            addView(switch(getString(R.string.end_questions_with_a_question), "", { it.questionMarks }) { s, on -> s.copy(questionMarks = on) })
            addView(switch(
                getString(R.string.spoken_punctuation), getString(R.string.hello_comma_world_becomes_hello),
                { it.spokenPunctuation },
            ) { s, on -> s.copy(spokenPunctuation = on) })
            addView(switch(getString(R.string.make_lists), getString(R.string.three_or_more_items_go), { it.formatLists }) { s, on -> s.copy(formatLists = on) })

            addView(sectionHeader(getString(R.string.special)))
            addView(switch(
                getString(R.string.technical_terms), getString(R.string.names_of_programs_spoken_symbols),
                { it.technical },
            ) { s, on -> s.copy(technical = on) })
            addView(note(getString(R.string.misheard_words_and_missing_letters)))

            if (preset == null) {
                addView(sectionHeader(getString(R.string.this_style)))
                addView(reportAsButton(settingsRow(getString(R.string.rename), "", icon = R.drawable.ic_sym_edit_note) { askName(leaving = false) }))
                addView(reportAsButton(settingsRow(getString(R.string.delete), "", icon = R.drawable.ic_sym_delete) { confirmDelete() }))
            }
        }
        // First build is before resume; [onResume] refreshes then. A rebuild while resumed fills the new rows.
        if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) refresh()
    }

    private fun useRow() = MaterialRadioButton(this).let { radio ->
        radio.isClickable = false
        radio.isFocusable = false
        settingsRow(getString(R.string.use_this_style), getString(R.string.for_every_app_without_a), radio) {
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
        val field = textField(getString(R.string.name), placeholder = getString(R.string.work_emails)) {
            isSingleLine = true
            setText(preset?.let { CleanupPrompts.uniqueName(getString(R.string.my_style, getString(it.title)), CleanupPrompts.load(prefs()).custom) } ?: shownName)
        }
        val builder = MaterialAlertDialogBuilder(this)
            .setTitle(if (changed != null) getString(R.string.save_as_my_own_style_question) else getString(R.string.rename_style))
            .setView(dialogContent(field))
            .setPositiveButton(getString(R.string.save), null)
            .setNegativeButton(getString(R.string.cancel), null)
        if (changed != null) builder.setMessage(getString(R.string.it_joins_your_styles_and, shownName))
        if (leaving) builder.setNeutralButton(getString(R.string.discard)) { _, _ ->
            draft = null
            finish()
        }
        val dialog = builder.create()
        dialog.setOnShowListener {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val name = field.input.text.toString().trim()
                if (name.isEmpty()) {
                    toast(getString(R.string.enter_a_name))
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
            toast(getString(R.string.is_saved_and_in_use, name))
        } else own()?.let { CleanupPrompts.upsert(prefs(), it.copy(name = name)) }
    }

    private fun confirmDelete() {
        showDialog(MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.delete_question, shownName))
            .setMessage(getString(R.string.if_it_is_in_use))
            .setPositiveButton(getString(R.string.delete)) { _, _ ->
                CleanupPrompts.delete(prefs(), id)
                finish()
            }
            .setNegativeButton(getString(R.string.cancel), null)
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
