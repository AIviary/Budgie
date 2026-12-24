package io.github.oorgalorg.budgie

import android.content.DialogInterface
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.text.InputType
import android.util.Log
import android.widget.LinearLayout
import androidx.core.content.edit
import androidx.core.os.bundleOf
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
    /** Icons read once per package while this screen lives; a missing app has none. */
    private val icons = mutableMapOf<String, Drawable>()
    private val iconsTried = mutableSetOf<String>()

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
            addView(reportAsButton(settingsRow("Add app", "Pick an installed app, or type a package name") { addApp() }))
            val forgetAll = settingsRow("Forget all apps", "", icon = R.drawable.ic_sym_delete) { confirmForgetAll() }
            addView(forgetAll)
            onRefresh {
                val apps = rows()
                none.text = when {
                    !HotBar.remembersByApp(prefs()) -> "Nothing above is set to \"${Remember.BY_APP.label}\", so apps don't matter."
                    apps.isEmpty() -> "None yet. Add an app, or pick something on the hot bar while you type in an app."
                    else -> "Tap an app to set its style, tone and language, or to make it forget."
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
        for ((app, picks) in apps) {
            val row = settingsRow(nameOf(app), picks) { editApp(app) }
            row.showAppIcon(icons[app])
            list.addView(reportAsButton(row))
        }
        val unread = apps.map { it.first }.filter { it !in names || it !in iconsTried }
        if (unread.isNotEmpty()) readNames(unread)
    }

    /** Reading a name or icon opens the app's resources, so it runs on a background thread. */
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
            val readIcons = apps.associateWith { loadAppIcon(packages, it) }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                names += read
                for ((app, icon) in readIcons) {
                    iconsTried += app
                    if (icon != null) icons[app] = icon
                }
                // Rebuilt with the names, in their order.
                shown = null
                refresh()
            }
        }
    }

    override fun reopenDialog(tag: String, args: Bundle) = when (tag) {
        DialogTags.HOT_BAR_ADD -> addApp()
        DialogTags.HOT_BAR_PICK -> pickInstalled()
        DialogTags.HOT_BAR_TYPE -> typePackage()
        DialogTags.HOT_BAR_APP -> editApp(args.getString(DialogTags.ARG_ID).orEmpty())
        else -> super.reopenDialog(tag, args)
    }

    private fun addApp() {
        val choices = arrayOf("Pick an installed app", "Type a package name")
        showDialog(MaterialAlertDialogBuilder(this)
            .setTitle("Add app")
            .setItems(choices) { _, which -> if (which == 0) pickInstalled() else typePackage() }
            .setNegativeButton("Cancel", null)
            .create(), DialogTags.HOT_BAR_ADD)
    }

    /** Same launcher list as Button & insertion → Apps; this screen does not change that list. */
    private fun pickInstalled() {
        val packages = applicationContext.packageManager
        val stored = HotBar.apps(prefs()).keys
        thread(name = "Budgie:app-names") {
            val entries = try {
                val launchers = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
                packages.queryIntentActivities(launchers, 0).map {
                    val app = it.activityInfo.packageName
                    app to it.activityInfo.applicationInfo.loadLabel(packages).toString()
                }.distinctBy { it.first }
                    .filter { it.first !in stored }
                    .sortedWith(compareBy(String.CASE_INSENSITIVE_ORDER) { it.second })
            } catch (e: Exception) {
                Log.w("Budgie", "Reading the installed apps failed", e)
                emptyList()
            }
            runOnUiThread {
                if (isDestroyed) return@runOnUiThread
                names += entries
                if (entries.isEmpty()) {
                    toast("No other installed app to add.")
                    return@runOnUiThread
                }
                showDialog(MaterialAlertDialogBuilder(this)
                    .setTitle("Pick an installed app")
                    .setItems(entries.map { it.second }.toTypedArray()) { _, which ->
                        takeApp(entries[which].first)
                    }
                    .setNegativeButton("Cancel", null)
                    .create(), DialogTags.HOT_BAR_PICK)
            }
        }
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
