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

/** "App by app": where the button shows ([AppFilter]), and the style, tone and language an app has of its own ([HotBar]). */
internal class AppsActivity : SettingsScreen() {

    private var query = ""
    private var listed: Set<String> = emptySet()
    private lateinit var list: LinearLayout
    private lateinit var status: View
    private lateinit var noMatch: View
    private lateinit var none: TextView
    private lateinit var forgetAll: View
    /** One row per shown app, rebuilt when the saved set or the search changes. */
    private var rows: List<Pair<AppEntry, LinearLayout>> = emptyList()
    /** Icons read once per package while this screen lives; a missing app has none. */
    private val icons = mutableMapOf<String, Drawable>()
    private val iconsTried = mutableSetOf<String>()
    /** Launcher apps read once when the list opens, for names and for Add app. */
    private var installed: List<AppEntry>? = null
    private var shown: Set<String>? = null
    private val names = mutableMapOf<String, String>()

    // A dictation in another window, or into this screen, can add an app.
    override val listPrefs = AppFilter.KEYS + Prefs.HOT_BAR_APPS.key

    override fun rebuildIfStale() {
        if (lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) refresh()
    }

    override fun buildScreen(savedInstanceState: Bundle?) {
        setScreen(getString(R.string.app_by_app)) {
            val modes = listOf(
                Prefs.APPS_HIDE to getString(R.string.hide_it_in_the_apps),
                Prefs.APPS_SHOW_ONLY to getString(R.string.show_it_only_in_the),
            )
            addView(choiceRow(getString(R.string.floating_button), modes, R.drawable.ic_sym_touch_app, Prefs.APP_LIST_MODE))
            val listNote = note("")
            onRefresh { listNote.text = AppFilter.from(prefs()).summary().let(::text) }
            addView(listNote)
            addView(note(
                getString(R.string.this_doesnt_turn_off_keyboard)
            ))

            addView(sectionHeader(getString(R.string.apps)))
            val everywhere = note(
                getString(R.string.what_you_set_to_be)
            )
            onRefresh {
                everywhere.isVisible = listOf(HotBar.styleMode(prefs()), HotBar.toneMode(prefs()), HotBar.languageMode(prefs()))
                    .any { it == Remember.EVERYWHERE }
            }
            addView(everywhere)
            none = note("")
            addView(none)
            val field = textField(getString(R.string.search_all_apps), placeholder = getString(R.string.search_all_apps)) {
                isSingleLine = true
                doAfterTextChanged {
                    query = it?.toString().orEmpty().trim()
                    shown = null
                    showListed()
                }
            }
            addView(field, LinearLayout.LayoutParams(LP_MATCH, LP_WRAP).apply {
                setMargins(dp(16), dp(8), dp(16), dp(8))
            })
            status = note(getString(R.string.loading_the_apps)).also { addView(it) }
            list = vertical(0).also { addView(it) }
            noMatch = note(getString(R.string.no_apps_match_this_filter)).also { addView(it) }
            noMatch.isVisible = false
            addView(reportAsButton(settingsRow(getString(R.string.add_app), getString(R.string.pick_an_installed_app_or)) { addApp() }))
            forgetAll = settingsRow(getString(R.string.forget_all_apps), "", icon = R.drawable.ic_sym_delete) { confirmForgetAll() }
            addView(forgetAll)
            onRefresh {
                listed = appsWithSettings()
                none.text = when {
                    listed.isEmpty() -> getString(R.string.no_app_has_settings_of)
                    else -> getString(R.string.tap_an_app_to_change)
                }
                forgetAll.isVisible = listed.size > 1
                showListed()
            }
        }
        loadApps()
    }

    /** Reading a few hundred app names takes a moment, so it runs on a background thread. */
    private fun loadApps() {
        val packages = applicationContext.packageManager
        val stored = appsWithSettings()
        thread(name = "Budgie:app-names") {
            val loaded = try {
                val launchers = loadLauncherApps(packages)
                val entries = hotBarVisibleApps(launchers, stored, query)
                // Only the apps shown; a search reads the icons of what it shows.
                val icons = entries.mapNotNull { entry -> loadAppIcon(packages, entry.app)?.let { entry.app to it } }.toMap()
                Triple(launchers, entries, icons)
            } catch (e: Exception) {
                Log.w("Budgie", "Reading the installed apps failed", e)
                null
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                icons.clear()
                iconsTried.clear()
                icons += loaded?.third.orEmpty()
                iconsTried += (loaded?.second ?: emptyList()).map { it.app }
                installed = loaded?.first ?: emptyList()
                names += (loaded?.second ?: configuredApps(emptyList(), stored)).associate { it.app to it.label }
                status.isVisible = false
                shown = null
                showListed()
            }
        }
    }

    /** Rebuilds the rows when the saved apps or the search change. */
    private fun showListed() {
        val ready = installed ?: return
        // Parsed once per pass, not once per row.
        val filter = AppFilter.from(prefs())
        val picks = HotBar.apps(prefs())
        if (listed == shown) {
            for ((entry, row) in rows) {
                val detail = subtitle(entry, filter, picks[entry.app])
                row.subtitle().text = detail
                row.subtitle().isVisible = detail.isNotEmpty()
            }
            applyFilter()
            return
        }
        shown = listed
        list.removeAllViews()
        val entries = hotBarVisibleApps(ready, listed, query)
        names += entries.associate { it.app to it.label }
        rows = entries.map { it to appRow(it, filter, picks[it.app]) }
        for ((_, row) in rows) list.addView(row)
        applyFilter()
        val unread = entries.map { it.app }.filter { it !in iconsTried }
        // Marked now: the next keystroke of a search doesn't read them a second time.
        iconsTried += unread
        if (unread.isNotEmpty()) readIcons(unread)
    }

    private fun readIcons(apps: List<String>) {
        val packages = applicationContext.packageManager
        thread(name = "Budgie:app-names") {
            val read = apps.associateWith { loadAppIcon(packages, it) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                for ((app, icon) in read) {
                    if (icon == null) continue
                    icons[app] = icon
                    // On the row already shown: a rebuild would move the rows under the finger and TalkBack's focus.
                    rows.firstOrNull { it.first.app == app }?.second?.showAppIcon(icon)
                }
            }
        }
    }

    private fun appRow(entry: AppEntry, filter: AppFilter, picks: AppPicks?): LinearLayout =
        settingsRow(entry.label, subtitle(entry, filter, picks)) {
            editApp(entry.app)
        }.also { it.showAppIcon(icons[entry.app]) }

    private fun subtitle(entry: AppEntry, filter: AppFilter, picks: AppPicks?): String {
        val button = when {
            !filter.allows(entry.app) -> getString(R.string.button_hidden)
            filter.onlyListed && entry.app in filter.apps -> getString(R.string.button_shown)
            else -> null
        }
        val described = picks?.let { text(HotBar.describe(prefs(), it)) }.orEmpty()
        return when {
            described.isNotEmpty() -> described
            !entry.installed -> getString(R.string.not_installed)
            button == null -> getString(R.string.same_as_everywhere)
            else -> ""
        }.let { rest -> listOfNotNull(button, rest.ifEmpty { null }).joinToString(" · ") }
    }

    private fun applyFilter() {
        noMatch.isVisible = query.isNotEmpty() && rows.isEmpty()
        none.isVisible = query.isEmpty()
    }

    private fun appsWithSettings() = AppFilter.from(prefs()).apps + HotBar.apps(prefs()).keys

    private fun nameOf(app: String) = names[app] ?: app

    override fun reopenDialog(tag: String, args: Bundle) = when (tag) {
        DialogTags.HOT_BAR_ADD -> addApp()
        DialogTags.HOT_BAR_PICK -> pickInstalled()
        DialogTags.HOT_BAR_TYPE -> typePackage()
        DialogTags.HOT_BAR_APP -> editApp(args.getString(DialogTags.ARG_ID).orEmpty())
        else -> super.reopenDialog(tag, args)
    }

    private fun addApp() {
        val choices = arrayOf(getString(R.string.pick_an_installed_app), getString(R.string.type_a_package_name))
        showDialog(MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.add_app))
            .setItems(choices) { _, which -> if (which == 0) pickInstalled() else typePackage() }
            .setNegativeButton(getString(R.string.cancel), null)
            .create(), DialogTags.HOT_BAR_ADD)
    }

    private fun pickInstalled() {
        val packages = applicationContext.packageManager
        val stored = appsWithSettings()
        val ready = installed
        thread(name = "Budgie:app-names") {
            val entries = try {
                val launchers = ready ?: loadLauncherApps(packages)
                launchers.distinctBy { it.app }
                    .filter { it.app !in stored }
                    .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.label })
            } catch (e: Exception) {
                Log.w("Budgie", "Reading the installed apps failed", e)
                emptyList()
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                names += entries.associate { it.app to it.label }
                if (entries.isEmpty()) {
                    toast(getString(R.string.no_other_installed_app_to))
                    return@runOnUiThread
                }
                showDialog(MaterialAlertDialogBuilder(this)
                    .setTitle(getString(R.string.pick_an_installed_app))
                    .setItems(entries.map { it.label }.toTypedArray()) { _, which ->
                        editApp(entries[which].app)
                    }
                    .setNegativeButton(getString(R.string.cancel), null)
                    .create(), DialogTags.HOT_BAR_PICK)
            }
        }
    }

    private fun typePackage() {
        val field = textField(getString(R.string.package_name), placeholder = "org.example.chat") {
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS
            isSingleLine = true
        }
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.type_a_package_name))
            .setMessage(getString(R.string.the_name_android_uses_for))
            .setView(dialogContent(field))
            .setPositiveButton(getString(R.string.add), null)
            .setNegativeButton(getString(R.string.cancel), null)
            .create()
        dialog.setOnShowListener {
            dialog.getButton(DialogInterface.BUTTON_POSITIVE).setOnClickListener {
                val name = HotBar.packageName(field.input.text.toString())
                if (name == null) {
                    toast(getString(R.string.enter_a_package_name_such))
                    return@setOnClickListener
                }
                dialog.dismiss()
                editApp(name)
            }
        }
        showDialog(dialog, DialogTags.HOT_BAR_TYPE, null, field.input)
    }

    /** Nothing is stored for [app] until something is picked here; "same as everywhere" stores nothing. */
    private fun editApp(app: String) {
        if (app.isEmpty()) return
        val picks = HotBar.apps(prefs())[app] ?: AppPicks()
        val styles = CleanupPrompts.options(prefs(), picks.style.orEmpty(), picks.tone ?: CleanupPrompts.tone(prefs()))
        val style = styles.firstOrNull { it.id == (picks.style ?: CleanupPrompts.selectedId(prefs())) }
        val offered = Translation.offered(prefs())
        val languages = buildList {
            add("" to text(Perch.title(PerchLanguage.Original)))
            offered.forEach { add(it to text(UiText.Language(it))) }
            picks.language?.takeIf { it.isNotEmpty() && it !in offered }?.let { add(it to text(UiText.Language(it))) }
        }
        val body = vertical(0)
        val editor = MaterialAlertDialogBuilder(this)
            .setTitle(nameOf(app))
            .setView(dialogContent(body))
            .setNeutralButton(getString(R.string.forget)) { _, _ -> confirmForget(app) }
            .setPositiveButton(getString(R.string.done), null)
            .create()
        fun <T> pickRow(title: String, options: List<Pair<T, String>>, current: T?, save: (AppPicks, T?) -> AppPicks) {
            val choices = listOf(null to getString(R.string.same_as_everywhere)) + options
            body.addView(settingsRow(title, choices.firstOrNull { it.first == current }?.second ?: getString(R.string.same_as_everywhere)) {
                chooseOne(title, choices.map { it.second }, choices.indexOfFirst { it.first == current }) { index ->
                    editor.dismiss()
                    // Read again: the hot bar can have changed the app's picks meanwhile.
                    HotBar.put(prefs(), app, save(HotBar.apps(prefs())[app] ?: AppPicks(), choices[index].first))
                    editApp(app)
                }
            })
        }
        body.addView(settingsRow(getString(R.string.floating_button), text(AppFilter.from(prefs()).describe(app))) {
            editor.dismiss()
            prefs().edit { put(Prefs.APP_LIST, AppFilter.format(AppFilter.from(prefs()).toggled(app))) }
            refresh()
            editApp(app)
        })
        pickRow(getString(R.string.style), styles.map { it.id to text(it.title) }, picks.style) { now, id -> now.copy(style = id) }
        if (style?.settings != null) {
            pickRow(getString(R.string.tone), Tone.entries.map { it to getString(it.label) }, picks.tone) { now, tone -> now.copy(tone = tone) }
        }
        pickRow(getString(R.string.language), languages, picks.language) { now, code -> now.copy(language = code) }
        showDialog(editor, DialogTags.HOT_BAR_APP, bundleOf(DialogTags.ARG_ID to app))
    }

    private fun confirmForget(app: String) = confirm(
        getString(R.string.forget_named, nameOf(app)), getString(R.string.dictations_there_use_your_settings),
    ) {
        HotBar.forget(prefs(), app)
        prefs().edit { put(Prefs.APP_LIST, AppFilter.format(AppFilter.from(prefs()).apps - app)) }
    }

    private fun confirmForgetAll() = confirm(
        getString(R.string.forget_all_apps_question), getString(R.string.dictations_in_every_app_use),
    ) {
        HotBar.forgetAll(prefs())
        prefs().edit { put(Prefs.APP_LIST, "") }
    }

    private fun confirm(title: String, message: String, forget: () -> Unit) {
        showDialog(MaterialAlertDialogBuilder(this)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(getString(R.string.forget)) { _, _ ->
                forget()
                refresh()
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .create())
    }
}

/** The Hot bar list: only the apps that already remember a pick, by name. A gone app stays. */
internal fun configuredApps(installed: List<AppEntry>, listed: Set<String>): List<AppEntry> =
    appEntries(installed, listed).filter { it.app in listed }

/**
 * Saved-app rows with no search. A search shows every installed app whose name or package
 * matches, including apps with no saved settings, plus a saved app that is gone.
 */
internal fun hotBarVisibleApps(installed: List<AppEntry>, listed: Set<String>, query: String): List<AppEntry> {
    if (query.isEmpty()) return configuredApps(installed, listed)
    return appEntries(installed, listed).filter {
        it.label.contains(query, ignoreCase = true) || it.app.contains(query, ignoreCase = true)
    }
}
