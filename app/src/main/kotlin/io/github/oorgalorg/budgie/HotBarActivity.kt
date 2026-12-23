package io.github.oorgalorg.budgie

import android.content.pm.PackageManager
import android.os.Bundle
import android.util.Log
import android.widget.LinearLayout
import androidx.core.content.edit
import androidx.core.view.isVisible
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlin.concurrent.thread

/** "Hot bar": what becomes of the style, tone and language picked there, and the apps that remember some ([HotBar]). */
internal class HotBarActivity : SettingsScreen() {

    private lateinit var list: LinearLayout
    /** What the list was built from, so a refresh that changes nothing keeps its rows. */
    private var shown: List<Pair<String, String>>? = null
    /** App names read so far, by package name; an app without one shows its package name. */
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
            val none = note("")
            addView(none)
            list = vertical(0).also { addView(it) }
            val forgetAll = settingsRow("Forget all apps", "", icon = R.drawable.ic_sym_delete) { confirmForgetAll() }
            addView(forgetAll)
            onRefresh {
                val apps = rows()
                none.text = when {
                    !HotBar.remembersByApp(prefs()) -> "Nothing above is set to \"${Remember.BY_APP.label}\", so apps don't matter."
                    apps.isEmpty() -> "None yet. Pick something on the hot bar while you type in an app, and the app shows up here."
                    else -> "Tap an app to make it forget. To change its picks, hold the button in that app."
                }
                forgetAll.isVisible = apps.size > 1
                showApps(apps)
            }
        }
        refresh()
    }

    private fun modeRow(title: String, icon: Int, pref: StringPref) = choiceRow(
        title, Remember.entries.map { it to it.label }, icon,
        current = { Remember.of(prefs()[pref]) }, onPick = { how -> prefs().edit { put(pref, how.stored) } },
    )

    /** Package name and what it remembers; without the apps whose picks aren't used as things are set. */
    private fun rows(): List<Pair<String, String>> = HotBar.apps(prefs())
        .map { (app, picks) -> app to HotBar.describe(prefs(), picks) }
        .filter { it.second.isNotEmpty() }
        .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { nameOf(it.first) })

    private fun nameOf(app: String) = names[app] ?: app

    private fun showApps(apps: List<Pair<String, String>>) {
        if (apps == shown) return
        shown = apps
        list.removeAllViews()
        for ((app, picks) in apps) list.addView(reportAsButton(settingsRow(nameOf(app), picks) { confirmForget(app) }))
        val unread = apps.map { it.first }.filter { it !in names }
        if (unread.isNotEmpty()) readNames(unread)
    }

    /** Reading a name opens the app's resources, so it runs on a background thread. */
    private fun readNames(apps: List<String>) {
        val packages = applicationContext.packageManager
        thread(name = "Budgie:app-names") {
            val read = apps.associateWith { app ->
                try {
                    packages.getApplicationLabel(packages.getApplicationInfo(app, 0)).toString()
                } catch (_: PackageManager.NameNotFoundException) {
                    app
                } catch (e: RuntimeException) {
                    Log.w("Budgie", "Reading an app's name failed", e)
                    app
                }
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                names += read
                // Rebuilt with the names, in their order.
                shown = null
                refresh()
            }
        }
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
