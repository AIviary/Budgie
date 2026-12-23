package io.github.oorgalorg.budgie

import android.os.Bundle
import androidx.core.view.isVisible

/**
 * Every setting of the cleanup style in use, as its preset set it. A change that matches no preset
 * makes the style Custom; picking a preset at the top sets them all again.
 */
class CleanupAdvancedActivity : SettingsScreen() {
    /** Read once per refresh for all rows. */
    private var settings = CleanupSettings()

    override fun refresh() {
        settings = CleanupPrompts.settings(prefs())
        super.refresh()
    }

    override fun buildScreen(savedInstanceState: Bundle?) {
        settings = CleanupPrompts.settings(prefs())
        setScreen("Advanced cleanup") {
            addView(styleRow())
            addView(note(
                "A style sets everything below. Change something and it becomes your own Custom style; " +
                    "pick a style again to go back. Misheard words and missing letters are always repaired."
            ))

            addView(sectionHeader("Wording"))
            addView(choiceRow(
                "How far cleanup may go", Wording.entries.map { it to it.label },
                current = { settings.wording }, onPick = { change(settings.copy(wording = it)) },
            ))
            val tone = choiceRow(
                "Tone", Tone.entries.map { it to it.label },
                current = { settings.tone }, onPick = { change(settings.copy(tone = it)) },
            )
            addView(tone)
            val noTone = note("A tone can be picked when cleanup may polish or rewrite.")
            addView(noTone)
            onRefresh {
                tone.isVisible = settings.usesTone
                noTone.isVisible = !settings.usesTone
            }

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
            addView(switch("Fix punctuation and capitalization", "", { it.punctuation }) { s, on -> s.copy(punctuation = on) })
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
        }
        refresh()
    }

    /** The presets, and Custom while there are settings of the user's own to go back to. */
    private fun styleRow() = settingsRow("Style", "", icon = R.drawable.ic_sym_auto_awesome) {
        val custom = listOfNotNull(CleanupPrompts.CUSTOM_TITLE.takeIf { CleanupPrompts.customSettings(prefs()) != null })
        val inUse = settings.style()?.ordinal ?: CleanupStyle.entries.size
        chooseOne("Style", CleanupStyle.entries.map { it.title } + custom, inUse) { index ->
            val style = CleanupStyle.entries.getOrNull(index)
            if (style != null) CleanupPrompts.selectStyle(prefs(), style) else CleanupPrompts.selectCustom(prefs())
        }
    }.also { row ->
        val name = row.subtitle()
        onRefresh {
            name.text = settings.style()?.title ?: CleanupPrompts.CUSTOM_TITLE
            name.isVisible = true
        }
    }

    private fun switch(
        title: String, subtitle: String, get: (CleanupSettings) -> Boolean, set: (CleanupSettings, Boolean) -> CleanupSettings,
    ) = toggleRow(title, subtitle, get = { get(settings) }, set = { change(set(settings, it)) })

    /** The caller, a row, refreshes the screen. */
    private fun change(changed: CleanupSettings) = CleanupPrompts.changeSettings(prefs(), changed)
}
