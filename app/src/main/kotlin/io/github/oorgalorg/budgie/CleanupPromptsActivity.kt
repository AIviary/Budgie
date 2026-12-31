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
        for (style in styles) stylesBox.addView(styleRow(style.id, style.name, text(style.settings!!.summary())))
        promptsBox.removeAllViews()
        if (prompts.isEmpty()) {
            promptsBox.addView(note(getString(R.string.no_saved_prompts_yet_add)))
        } else {
            for (prompt in prompts) promptsBox.addView(customRow(prompt))
        }
        listUpdates = refreshersFrom(from)
    }

    private fun showScreen(keepPosition: Boolean = false) {
        shownPrompts = CleanupPrompts.customJson(prefs())
        setScreen(getString(R.string.cleanup), keepPosition = keepPosition) {
            addView(choiceRow(
                getString(R.string.clean_up_with_ai), Prefs.CLEANUP_CHOICES.map { (mode, name) -> mode to getString(name) }, R.drawable.ic_sym_auto_awesome,
                current = { prefs().cleanupMode() }, onPick = { mode -> prefs().edit { put(Prefs.CLEANUP_MODE, mode) } },
                // An unknown stored mode acts as Hold.
                unknownLabel = getString(R.string.only_when_i_hold_the),
            ))
            val modeNote = note("")
            onRefresh {
                // Not inlined: a template written straight into setText draws Lint's SetTextI18n warnings.
                val explained = getString(R.string.a_language_model_fixes_punctuation, text(Prefs.cleanupHint(prefs().cleanupMode())))
                modeNote.text = explained
            }
            addView(modeNote)
            addView(note(getString(CleanupPrompts.DISCLAIMER)))
            addView(sectionHeader(getString(R.string.style_how_much_changes)))
            addView(note(
                getString(R.string.style_is_how_much_budgie)
            ))
            val byApp = note(
                getString(R.string.an_app_where_you_picked)
            )
            addView(byApp)
            onRefresh {
                byApp.isVisible = HotBar.apps(prefs()).values.any { it.style != null || it.tone != null }
            }

            for (style in CleanupStyle.entries) {
                addView(styleRow(style.id, getString(style.title), getString(style.subtitle)))
            }
            stylesBox = vertical(0)
            addView(stylesBox)
            addView(reportAsButton(settingsRow(
                getString(R.string.new_style), getString(R.string.start_from_one_of_these), icon = R.drawable.ic_sym_tune,
            ) { newStyle() }))
            // Always there: Compact may be in use only in some apps.
            addView(choiceRow(
                getString(R.string.compact_length), Wording.COMPACT.map { it to getString(it.label) },
                R.drawable.ic_sym_content_cut,
                current = { CleanupPrompts.compactLength(prefs()) }, onPick = { CleanupPrompts.setCompactLength(prefs(), it) },
                descriptions = Wording.COMPACT.map { getString(it.compactDescription) },
                message = getString(R.string.used_when_compact_is_the),
            ))
            addView(note(getString(R.string.used_when_compact_is_the)))

            addView(sectionHeader(getString(R.string.tone_how_it_sounds)))
            val tones = Tone.entries.map { toneRow(it) }
            tones.forEach(::addView)
            val noTone = note("")
            addView(noTone)
            onRefresh {
                val takesTone = CleanupPrompts.takesTone(prefs())
                tones.forEach { it.isVisible = takesTone }
                noTone.isVisible = !takesTone
                noTone.text = if (savedPromptSelected) getString(R.string.a_saved_prompt_is_sent)
                    else getString(R.string.only_corrects_errors_so_it, getString(CleanupStyle.QUICK_FIX.title))
            }

            addView(sectionHeader(getString(R.string.your_prompts)))
            promptsBox = vertical(0)
            addView(promptsBox)
            addView(settingsRow(getString(R.string.add_prompt), getString(R.string.name_it_and_write_the), icon = R.drawable.ic_sym_edit_note) {
                editPrompt(null)
            })
            addView(sectionHeader(getString(R.string.for_every_style)))
            val extra = extraRow()
            addView(extra)
            addView(sectionHeader(getString(R.string.done_by)))
            addView(providerRow(CloudTask.POST_PROCESSING, getString(R.string.service)))
            addView(modelRow(CloudTask.POST_PROCESSING, getString(R.string.cleanup_and_translation_model)))
            addView(geminiThinkingRow())
            addView(navRow(getString(R.string.ai_services), ApiKeysActivity::class.java, R.drawable.ic_sym_key) { text(servicesSummary(prefs())) })
            addView(note(getString(R.string.translation_uses_the_same_service)))
            addView(note(getString(R.string.the_text_of_a_cleaned)))
            addView(navRow(
                getString(R.string.backup_and_sync), getString(R.string.move_your_styles_prompts_and),
                PromptVocabularyActivity::class.java, R.drawable.ic_sym_link,
            ))
        }
        fillLists()
        // First build is before resume; [onResume] refreshes then.
        if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) refresh()
    }

    private fun extraRow(): LinearLayout {
        val row = settingsRow(getString(R.string.extra_instructions), "", icon = R.drawable.ic_sym_edit_note) {
            editExtraInstructions()
        }
        val subtitle = row.subtitle()
        onRefresh {
            val text = prefs()[Prefs.CLEANUP_EXTRA_INSTRUCTIONS]?.trim().orEmpty()
            subtitle.text = if (text.isEmpty()) getString(R.string.none_empty_adds_nothing) else CleanupPrompts.preview(text)
            subtitle.visibility = View.VISIBLE
        }
        return row
    }

    private fun editExtraInstructions() {
        val field = textField(getString(R.string.extra_instructions)) {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 4
            gravity = Gravity.TOP or Gravity.START
            setText(prefs()[Prefs.CLEANUP_EXTRA_INSTRUCTIONS].orEmpty())
        }
        showDialog(MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.extra_instructions))
            .setMessage(getString(R.string.these_lines_are_added_after))
            .setView(dialogContent(field))
            .setPositiveButton(getString(R.string.save)) { _, _ ->
                val text = field.input.text.toString().trim()
                prefs().edit { put(Prefs.CLEANUP_EXTRA_INSTRUCTIONS, text.ifEmpty { null }) }
                refresh()
            }
            .setNegativeButton(getString(R.string.cancel), null)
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
            contentDescription = getString(R.string.use_named, title)
            setOnClickListener {
                CleanupPrompts.selectId(prefs(), id)
                refresh()
            }
        }
        onRefresh { radio.isChecked = selectedId == id }
        val trailing = LinearLayout(this).apply {
            gravity = Gravity.END or Gravity.CENTER_VERTICAL
            addView(iconButton(R.drawable.ic_sym_info, getString(R.string.view_named, title)) { showStyle(id) })
            addView(radio)
        }
        return reportAsButton(settingsRow(title, subtitle, trailing) { startActivity(CleanupStyleActivity.intent(this, id)) })
    }

    /** Copies a style, which is then in use, and opens the copy. */
    private fun newStyle() {
        val styles = CleanupPrompts.options(prefs()).filter { option -> saved.none { it.id == option.id && it.settings == null } }
        chooseOne(getString(R.string.start_from), styles.map { text(it.title) }, checked = -1) { index ->
            val from = styles[index].id
            val preset = CleanupStyle.entries.firstOrNull { it.id == from }
            val own = saved.firstOrNull { it.id == from }
            val name = CleanupPrompts.uniqueName(
                if (preset != null) getString(R.string.my_style, getString(preset.title)) else getString(R.string.copy_of_style, text(styles[index].title)), saved,
            )
            val settings = preset?.let { CleanupPrompts.preset(prefs(), it) } ?: own?.settings ?: return@chooseOne
            val copy = CleanupPrompts.ownStyle(name, settings)
            CleanupPrompts.upsert(prefs(), copy)
            startActivity(CleanupStyleActivity.intent(this, copy.id))
        }
    }

    private fun toneRow(tone: Tone): LinearLayout =
        selectableRow({ CleanupPrompts.tone(prefs()) == tone }, getString(tone.label), getString(tone.subtitle)) { CleanupPrompts.selectTone(prefs(), tone) }

    /** A saved prompt, previewed by its first non-blank line: edit and delete buttons, and a radio. */
    private fun customRow(prompt: SavedCleanupPrompt): View {
        val preview = CleanupPrompts.preview(prompt.text)
        val edit = iconButton(R.drawable.ic_sym_edit_note, getString(R.string.edit_named, prompt.name)) { editPrompt(prompt) }
        val delete = iconButton(R.drawable.ic_sym_delete, getString(R.string.delete_named, prompt.name)) { confirmDelete(prompt) }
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
        val style = CleanupPrompts.options(prefs()).firstOrNull { it.id == id } ?: return
        val title = text(style.title)
        val body = promptTextView().apply {
            setPadding(0, 0, 0, 0)
            text = style.text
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
            .setPositiveButton(getString(R.string.copy_to_your_prompts)) { _, _ -> copyStyle(title, style.text) }
            .setNegativeButton(getString(R.string.voice_screen_close), null)
            .create(), DialogTags.BUILTIN, bundleOf(DialogTags.ARG_ID to id))
    }

    private fun copyStyle(title: String, text: String) {
        val name = CleanupPrompts.uniqueName(getString(R.string.copy_of_style, title), CleanupPrompts.load(prefs()).custom)
        editPrompt(existing = null, name = name, text = text)
    }

    private fun editPrompt(existing: SavedCleanupPrompt?, name: String = "", text: String = "") {
        val startName = existing?.name ?: name
        val startText = existing?.text ?: text
        val nameField = textField(getString(R.string.name), placeholder = getString(R.string.meeting_notes)) {
            isSingleLine = true
            setText(startName)
        }
        val promptField = textField(getString(R.string.prompt)) {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_MULTI_LINE
            minLines = 4
            gravity = Gravity.TOP or Gravity.START
            setText(startText)
        }
        val builtIn = CleanupPrompts.settings(prefs())
        val insertStyle = MaterialButton(this)
        val insertLabel = getString(R.string.insert_the_style, if (savedPromptSelected) builtIn.style()?.title?.let(::getString).orEmpty() else text(CleanupPrompts.selectedName(prefs())))
        insertStyle.text = insertLabel
        insertStyle.setOnClickListener { promptField.input.setText(CleanupComposer.compose(builtIn)) }
        val adding = existing == null
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(if (adding) getString(R.string.add_prompt) else getString(R.string.edit_prompt))
            .setView(dialogContent(nameField, promptField, insertStyle))
            .setPositiveButton(getString(R.string.save), null)
            .setNegativeButton(getString(R.string.cancel), null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val savedName = nameField.input.text.toString().trim()
                val savedText = promptField.input.text.toString().trim()
                when {
                    savedName.isEmpty() -> toast(getString(R.string.enter_a_name))
                    savedText.isEmpty() -> toast(getString(R.string.enter_a_prompt))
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
            .setTitle(getString(R.string.delete_question, prompt.name))
            .setMessage(getString(R.string.this_prompt_is_removed_from))
            .setPositiveButton(getString(R.string.delete)) { _, _ ->
                CleanupPrompts.delete(prefs(), prompt.id)
                showLists()
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .create())
    }

    private companion object {
        const val BUILTIN_MAX_HEIGHT_DP = 360
    }
}
