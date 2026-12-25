package io.github.oorgalorg.budgie

import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.util.Log
import android.view.accessibility.AccessibilityEvent

/**
 * The app list of "App by app": the button is hidden in the listed apps, or shown only in
 * them. An empty list changes nothing, in either mode, so turning the mode first can't make the
 * button vanish everywhere.
 */
internal data class AppFilter(val onlyListed: Boolean, val apps: Set<String>) {

    /** Whether the service has to know which app is in front at all. */
    val isActive: Boolean get() = apps.isNotEmpty()

    /** An app that isn't known yet (null) counts as not listed. */
    fun allows(app: String?): Boolean = !isActive || (app in apps) == onlyListed

    /** One line for the settings row that opens the list. */
    fun summary(): String {
        if (!isActive) return "The floating button can show in every app"
        val count = if (apps.size == 1) "1 app" else "${apps.size} apps"
        return if (onlyListed) "Shown only in $count" else "Hidden in $count"
    }

    /** What the list means for [app], as its row in the app's own settings says it. */
    fun describe(app: String): String = when {
        onlyListed && !isActive -> "Shows in every app. Tap to show it only in the apps you pick."
        allows(app) -> "Shows here"
        else -> "Hidden here"
    }

    /** Puts [app] on the list, or takes it off. */
    fun toggled(app: String): Set<String> = if (app in apps) apps - app else apps + app

    companion object {
        fun from(prefs: SharedPreferences): AppFilter =
            AppFilter(prefs[Prefs.APP_LIST_MODE] == Prefs.APPS_SHOW_ONLY, parse(prefs[Prefs.APP_LIST]))

        /** Package names, one per line; blank lines are skipped. */
        fun parse(stored: String): Set<String> =
            stored.lineSequence().map(String::trim).filter(String::isNotEmpty).toSet()

        fun format(apps: Set<String>): String = apps.sorted().joinToString("\n")

        /** The prefs behind the filter: a change applies at once. */
        val KEYS: Set<String> = setOf(Prefs.APP_LIST.key, Prefs.APP_LIST_MODE.key)
    }
}

/** One row of the app list screen. */
internal data class AppEntry(val app: String, val label: String, val installed: Boolean = true)

/**
 * The rows of the app list: the listed apps first, then the others, each by name. A listed app that
 * isn't installed (a restored backup, an app since removed) stays, or it couldn't be taken off.
 */
internal fun appEntries(installed: List<AppEntry>, listed: Set<String>): List<AppEntry> {
    val known = installed.distinctBy { it.app }
    val missing = (listed - known.map { it.app }.toSet()).map { AppEntry(it, it, installed = false) }
    return (known + missing).sortedWith(compareBy<AppEntry> { it.app !in listed }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.label })
}

/** The apps that have a launcher icon. Reading their names takes a moment. */
internal fun loadLauncherApps(packages: PackageManager): List<AppEntry> {
    val launchers = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return packages.queryIntentActivities(launchers, 0).map {
        AppEntry(it.activityInfo.packageName, it.activityInfo.applicationInfo.loadLabel(packages).toString())
    }
}

/** The launcher icon, or null when the app is gone or Android refuses the read. */
internal fun loadAppIcon(packages: PackageManager, app: String): Drawable? = try {
    packages.getApplicationIcon(app)
} catch (_: PackageManager.NameNotFoundException) {
    null
} catch (e: RuntimeException) {
    Log.w("Budgie", "Reading an app's icon failed", e)
    null
}

/**
 * The accessibility events the service asks Android for. With the hooks (Android 13+, [hasHooks])
 * typing needs only window changes, for the keyboard; before, focus changes stand in for the
 * hooks. The app in front ([followsApp]) needs window changes, and window state changes for an app
 * whose window wasn't ready when it got focus. "Always" without an app list needs nothing.
 * Content changes come often, so they are asked for only while the button shows for a field that
 * can disappear unnoticed ([watchesField], [TypingSignals.mayVanish]).
 */
internal fun wantedEvents(
    onlyWhileTyping: Boolean, hasHooks: Boolean, followsApp: Boolean, watchesField: Boolean = false,
    watchesKeyboard: Boolean = false,
): Int {
    var events = 0
    if (onlyWhileTyping || followsApp || watchesKeyboard) events = events or AccessibilityEvent.TYPE_WINDOWS_CHANGED
    if (followsApp || (onlyWhileTyping && !hasHooks)) events = events or AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
    if (onlyWhileTyping && !hasHooks) events = events or AccessibilityEvent.TYPE_VIEW_FOCUSED
    if (onlyWhileTyping && watchesField) events = events or AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
    return events
}

/**
 * Whether the app in front has to be looked up. With the hooks, "only while typing" doesn't need
 * it: the field that takes input names its app. The hot bar ([remembersByApp]) only needs the app
 * the text goes to, which the hooks, or before them the focus lookup while typing, name too.
 */
internal fun followsFrontApp(
    onlyWhileTyping: Boolean, hasHooks: Boolean, filter: AppFilter, remembersByApp: Boolean = false,
): Boolean = (filter.isActive && !(onlyWhileTyping && hasHooks)) || (remembersByApp && !onlyWhileTyping && !hasHooks)

/** Whether a window event with these [changes] (0: not said) can bring or take the keyboard. */
internal fun changesKeyboard(changes: Int): Boolean =
    changes == 0 || changes and (AccessibilityEvent.WINDOWS_CHANGE_ADDED or AccessibilityEvent.WINDOWS_CHANGE_REMOVED) != 0

/** Whether it can put another app in front: the same, or the focus moved. */
internal fun changesFrontApp(changes: Int): Boolean =
    changesKeyboard(changes) || changes and AccessibilityEvent.WINDOWS_CHANGE_FOCUSED != 0
