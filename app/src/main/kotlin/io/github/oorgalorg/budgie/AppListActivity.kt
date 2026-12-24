package io.github.oorgalorg.budgie

import android.content.Intent
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.util.Log
import android.view.View
import android.widget.LinearLayout
import androidx.core.content.edit
import androidx.core.view.isVisible
import androidx.core.widget.doAfterTextChanged
import kotlin.concurrent.thread

/** "Apps": hides the button in the picked apps, or shows it only in them ([AppFilter]). */
internal class AppListActivity : SettingsScreen() {

    private var query = ""
    private var listed: Set<String> = emptySet()
    private lateinit var list: LinearLayout
    private lateinit var status: View
    private lateinit var noMatch: View
    /** One row per app, built once; the filter only hides and shows them. */
    private var rows: List<Pair<AppEntry, View>> = emptyList()
    /** Icons read once when the list opens; a missing app has none. */
    private var icons: Map<String, Drawable> = emptyMap()

    override fun buildScreen(savedInstanceState: Bundle?) {
        setScreen("Apps") {
            // First, so the rows below read the list as it is now.
            onRefresh { listed = AppFilter.parse(prefs()[Prefs.APP_LIST]) }
            val modes = listOf(
                Prefs.APPS_HIDE to "Hide the button in these apps",
                Prefs.APPS_SHOW_ONLY to "Show the button only in these apps",
            )
            addView(choiceRow("What the list does", modes, R.drawable.ic_sym_touch_app, Prefs.APP_LIST_MODE))
            addView(note(
                "With no app picked, the button can show everywhere. A dictation that already runs keeps the " +
                    "button until it ends. The list stays on this phone and in your Android backup."
            ))
            addView(sectionHeader("Apps"))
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
        }
        loadApps()
    }

    /** Reading a few hundred app names takes a moment, so it runs on a background thread. */
    private fun loadApps() {
        val packages = applicationContext.packageManager
        val stored = AppFilter.parse(prefs()[Prefs.APP_LIST])
        thread(name = "Budgie:app-names") {
            val loaded = try {
                val launchers = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                val installed = packages.queryIntentActivities(launchers, 0).map {
                    AppEntry(it.activityInfo.packageName, it.activityInfo.applicationInfo.loadLabel(packages).toString())
                }
                val entries = appEntries(installed, stored)
                entries to entries.mapNotNull { entry -> loadAppIcon(packages, entry.app)?.let { entry.app to it } }.toMap()
            } catch (e: Exception) {
                Log.w("Budgie", "Reading the installed apps failed", e)
                null
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                icons = loaded?.second.orEmpty()
                showApps(loaded?.first ?: appEntries(emptyList(), stored))
            }
        }
    }

    private fun showApps(entries: List<AppEntry>) {
        status.isVisible = false
        rows = entries.map { it to appRow(it) }
        for ((_, row) in rows) list.addView(row)
        refresh()
        applyFilter()
    }

    private fun appRow(entry: AppEntry): View = toggleRow(
        entry.label, if (entry.installed) "" else "Not installed",
        get = { entry.app in listed },
        set = { on ->
            val now = AppFilter.parse(prefs()[Prefs.APP_LIST])
            prefs().edit { put(Prefs.APP_LIST, AppFilter.format(if (on) now + entry.app else now - entry.app)) }
        },
    ).also { it.showAppIcon(icons[entry.app]) }

    private fun applyFilter() {
        for ((entry, row) in rows) {
            row.isVisible = entry.label.contains(query, ignoreCase = true) || entry.app.contains(query, ignoreCase = true)
        }
        noMatch.isVisible = rows.isNotEmpty() && rows.none { it.second.isVisible }
    }
}
