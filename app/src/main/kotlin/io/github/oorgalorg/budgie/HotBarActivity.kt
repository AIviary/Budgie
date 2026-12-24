package io.github.oorgalorg.budgie

import android.content.DialogInterface
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.text.InputType
import android.util.Log
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlin.concurrent.thread

/** "Hot bar": what becomes of the style, tone and language picked there, and the apps that remember some ([HotBar]). */
internal class HotBarActivity : SettingsScreen() {

    private var query = ""
    private var listed: Set<String> = emptySet()
    private lateinit var list: LinearLayout
    private lateinit var status: View
    private lateinit var noMatch: View
    private lateinit var none: TextView
    private lateinit var forgetAll: View
    /** One row per app, rebuilt when the remembered apps change; the filter only hides and shows them. */
    private var rows: List<Pair<AppEntry, LinearLayout>> = emptyList()
    /** Icons read once when the list opens; a missing app has none. */
    private var icons: Map<String, Drawable> = emptyMap()
    /** Launcher apps read once when the list opens. */
    private var installed: List<AppEntry>? = null
    private var shown: Set<String>? = null
    private val names = mutableMapOf<String, String>()

    // A dictation in another window, or into this screen, can add an app.
    override val listPrefs = setOf(Prefs.HOT_BAR_APPS.key)

    override fun rebuildIfStale() = refresh()

    override fun buildScreen(savedInstanceState: Bundle?) {
        setScreen("Hot bar") {
            addView(note(
                "The hot bar opens when you hold the button. Budgie can remember what you pick on it. " +
                    "Remembered picks apply when you hold the button, and to every dictation if AI cleanup is set to Always."
            ))
            addView(sectionHeader("Remember my last pick"))
            addView(modeRow("Style", R.drawable.ic_sym_auto_awesome, Prefs.REMEMBER_STYLE))
            addView(modeRow("Tone", R.drawable.ic_sym_edit_note, Prefs.REMEMBER_TONE))
            addView(modeRow("Language", R.drawable.ic_sym_translate, Prefs.REMEMBER_LANGUAGE))
            addView(note(
                "With \"${Remember.EVERYWHERE.label}\", a style or tone you pick also becomes the one on the Style and tone " +
                    "screen. As spoken always counts for one dictation."
            ))
            val everywhere = settingsRow("Language in use", "", icon = R.drawable.ic_sym_language) { stopTranslating() }
            val language = everywhere.subtitle()
            addView(everywhere)
            onRefresh {
                val code = prefs()[Prefs.HOT_BAR_LANGUAGE].takeIf { HotBar.languageMode(prefs()) == Remember.EVERYWHERE }
                everywhere.isVisible = code != null
                val text = "${Translation.languageName(code.orEmpty())}, in every app. Tap to stop translating."
                language.text = text
                language.isVisible = true
            }

            addView(sectionHeader("Apps"))
            none = note("")
            addView(none)
            val field = textField("Filter", placeholder = "Messages") {
                isSingleLine = true
                doAfterTextChanged {
                    query = it?.toString().orEmpty().trim()
                    applyFilter()
                }
            }
            addView(field, LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                setMargins(dp(16), dp(8), dp(16), dp(8))
            })
            status = note("Loading the apps…").also { addView(it) }
            list = vertical(0).also { addView(it) }
            noMatch = note("No apps match this filter.").also { addView(it) }
            noMatch.isVisible = false
            addView(reportAsButton(settingsRow("Type a package name", "For an app that has no launcher icon") { typePackage() }))
            forgetAll = settingsRow("Forget all apps", "", icon = R.drawable.ic_sym_delete) { confirmForgetAll() }
            addView(forgetAll)
            onRefresh {
                listed = HotBar.apps(prefs()).keys
                none.text = when {
                    !HotBar.remembersByApp(prefs()) -> "Nothing above is set to \"${Remember.BY_APP.label}\", so apps don't matter."
                    listed.isEmpty() -> "None yet. Tap an app, type a package name, or pick something on the hot bar while you type in an app."
                    else -> "Tap an app to set its style, tone and language, or to make it forget."
                }
                forgetAll.isVisible = listed.size > 1
                showListed()
            }
        }
        loadApps()
    }

    private fun modeRow(title: String, icon: Int, pref: StringPref) = choiceRow(
        title, Remember.entries.map { it to it.label }, icon,
        current = { Remember.of(prefs()[pref]) }, onPick = { how -> prefs().edit { put(pref, how.stored) } },
    )

    /** Reading a few hundred app names takes a moment, so it runs on a background thread. */
    private fun loadApps() {
        val packages = applicationContext.packageManager
        val stored = HotBar.apps(prefs()).keys
        thread(name = "Budgie:app-names") {
            val loaded = try {
                val entries = appEntries(loadLauncherApps(packages), stored)
                entries to entries.mapNotNull { entry -> loadAppIcon(packages, entry.app)?.let { entry.app to it } }.toMap()
            } catch (e: Exception) {
                Log.w("Budgie", "Reading the installed apps failed", e)
                null
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                icons = loaded?.second.orEmpty()
                val entries = loaded?.first ?: appEntries(emptyList(), stored)
                installed = entries.filter { it.installed }
                names += entries.associate { it.app to it.label }
                status.isVisible = false
                shown = null
                showListed()
                applyFilter()
            }
        }
    }

    /** Rebuilds the rows when the remembered apps change, so those apps stay first. */
    private fun showListed() {
        val ready = installed ?: return
        if (listed == shown) {
            for ((entry, row) in rows) {
                val detail = subtitle(entry)
                row.subtitle().text = detail
                row.subtitle().isVisible = detail.isNotEmpty()
            }
            applyFilter()
            return
        }
        shown = listed
        list.removeAllViews()
        val entries = appEntries(ready, listed)
        names += entries.associate { it.app to it.label }
        rows = entries.map { it to appRow(it) }
        for ((_, row) in rows) list.addView(row)
        refresh()
        applyFilter()
    }

    private fun appRow(entry: AppEntry): LinearLayout = settingsRow(entry.label, subtitle(entry)) {
        takeApp(entry.app)
    }.also { it.showAppIcon(icons[entry.app]) }

    private fun subtitle(entry: AppEntry): String {
        val picks = HotBar.apps(prefs())[entry.app]
        val described = picks?.let { HotBar.describe(prefs(), it) }.orEmpty()
        return when {
            described.isNotEmpty() -> described
            !entry.installed -> "Not installed"
            picks != null -> "Tap to set its style, tone and language"
            else -> ""
        }
    }

    private fun applyFilter() {
        for ((entry, row) in rows) {
            row.isVisible = entry.label.contains(query, ignoreCase = true) || entry.app.contains(query, ignoreCase = true)
        }
        noMatch.isVisible = rows.isNotEmpty() && rows.none { it.second.isVisible }
    }

    private fun nameOf(app: String) = names[app] ?: app

    override fun reopenDialog(tag: String, args: Bundle) = when (tag) {
        DialogTags.HOT_BAR_TYPE -> typePackage()
        DialogTags.HOT_BAR_APP -> editApp(args.getString(DialogTags.ARG_ID).orEmpty())
        else -> super.reopenDialog(tag, args)
    }

    private fun typePackage() {
        val field = textField("Package name", placeholder = "org.example.chat") {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            isSingleLine = true
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("Type a package name")
            .setMessage("The name Android uses for the app, such as org.example.chat.")
            .setView(dialogContent(field))
            .setPositiveButton("Add", null)
            .setNegativeButton("Cancel", null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val name = HotBar.packageName(field.input.text.toString())
                if (name == null) {
                    toast("Enter a package name, such as org.example.chat.")
                    return@setOnClickListener
                }
                dialog.dismiss()
                takeApp(name)
            }
        }
        showDialog(dialog, DialogTags.HOT_BAR_TYPE, null, field.input)
    }

    /** Adds [app] with the current style, tone and language, or opens it if it is already stored. */
    private fun takeApp(app: String) {
        if (app in HotBar.apps(prefs())) {
            editApp(app)
            return
        }
        if (!HotBar.add(prefs(), app)) {
            toast("Could not add that app.")
            return
        }
        refresh()
        editApp(app)
    }

    private fun editApp(app: String) {
        if (HotBar.packageName(app) == null) return
        if (app !in HotBar.apps(prefs())) return
        val picks = HotBar.editPicks(prefs(), app)
        val styles = CleanupPrompts.options(prefs(), picks.style.orEmpty(), picks.tone ?: CleanupPrompts.tone(prefs()))
        val styleId = picks.style ?: CleanupPrompts.selectedId(prefs())
        val style = styles.firstOrNull { it.id == styleId }
        val takesTone = style?.settings != null
        val offered = Translation.offered(prefs())
        val language = picks.language.orEmpty()
        val languages = buildList {
            add("" to Perch.title(PerchLanguage.Original))
            offered.forEach { add(it to Translation.languageName(it)) }
            if (language.isNotEmpty() && language !in offered) add(language to Translation.languageName(language))
        }
        val body = vertical(0)
        val editor = MaterialAlertDialogBuilder(this)
            .setTitle(nameOf(app))
            .setView(dialogContent(body))
            .setNeutralButton("Forget") { _, _ -> confirmForget(app) }
            .setPositiveButton("Done", null)
            .create()
        fun pick(title: String, labels: List<String>, checked: Int, save: (Int) -> Unit) {
            chooseOne(title, labels, checked) { index ->
                editor.dismiss()
                save(index)
                editApp(app)
            }
        }
        body.addView(settingsRow("Style", style?.title.orEmpty()) {
            pick("Style", styles.map { it.title }, styles.indexOfFirst { it.id == styleId }) { index ->
                HotBar.put(prefs(), app, HotBar.editPicks(prefs(), app).copy(style = styles[index].id))
            }
        })
        if (takesTone) {
            val tone = picks.tone ?: CleanupPrompts.tone(prefs())
            body.addView(settingsRow("Tone", tone.label) {
                pick("Tone", Tone.entries.map { it.label }, Tone.entries.indexOf(tone)) { index ->
                    HotBar.put(prefs(), app, HotBar.editPicks(prefs(), app).copy(tone = Tone.entries[index]))
                }
            })
        }
        body.addView(settingsRow("Language", languages.firstOrNull { it.first == language }?.second.orEmpty()) {
            pick("Language", languages.map { it.second }, languages.indexOfFirst { it.first == language }) { index ->
                HotBar.put(prefs(), app, HotBar.editPicks(prefs(), app).copy(language = languages[index].first))
            }
        })
        showDialog(editor, DialogTags.HOT_BAR_APP, bundleOf(DialogTags.ARG_ID to app))
    }

    private fun confirmForget(app: String) = confirm(
        "Forget the picks in ${nameOf(app)}?", "Dictations there use your settings again, until you pick something there.",
    ) { HotBar.forget(prefs(), app) }

    private fun confirmForgetAll() = confirm(
        "Forget all apps?", "Dictations in every app use your settings again, until you pick something there.",
    ) { HotBar.forgetAll(prefs()) }

    private fun stopTranslating() {
        prefs().edit { put(Prefs.HOT_BAR_LANGUAGE, null) }
        refresh()
    }

    private fun confirm(title: String, message: String, forget: () -> Unit) {
        showDialog(MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton("Forget") { _, _ ->
                forget()
                refresh()
            }
            .setNegativeButton("Cancel", null)
            .create())
    }
}
