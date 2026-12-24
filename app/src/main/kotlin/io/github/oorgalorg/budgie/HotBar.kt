package io.github.oorgalorg.budgie

import android.content.SharedPreferences
import androidx.core.content.edit
import org.json.JSONException
import org.json.JSONObject

/** What becomes of a style, tone or language picked on the hot bar. */
internal enum class Remember(val stored: String, val label: String, val short: String) {
    BY_APP("app", "Separately for each app", "each app"),
    EVERYWHERE("everywhere", "For all apps", "all apps"),
    ONCE("once", "No, only for one dictation", "one dictation");

    companion object {
        /** What an unknown value reads as, too. */
        fun of(stored: String): Remember = entries.firstOrNull { it.stored == stored } ?: BY_APP
    }
}

/**
 * What was picked in one app; null for what never was. [style] is a [StyleOption.id], [language] a
 * code, or "" once the user went back to the text as spoken.
 */
internal data class AppPicks(val style: String? = null, val tone: Tone? = null, val language: String? = null)

/** What a dictation uses unless something else is picked; null [language]: as spoken. */
internal data class InUse(val style: String, val tone: Tone, val language: String?)

/**
 * The memory of the hot bar (the Perch, [Perch]): a pick there is used again, in that app, in every
 * app or not at all, as set for each of style, tone and language (docs/specs/11-perch.md, "What is
 * remembered"). For all apps, it is the style and tone of the settings themselves. Main thread, except
 * reads.
 */
internal object HotBar {
    fun styleMode(prefs: SharedPreferences): Remember = Remember.of(prefs[Prefs.REMEMBER_STYLE])
    fun toneMode(prefs: SharedPreferences): Remember = Remember.of(prefs[Prefs.REMEMBER_TONE])
    fun languageMode(prefs: SharedPreferences): Remember = Remember.of(prefs[Prefs.REMEMBER_LANGUAGE])

    /** Whether the app a dictation goes to matters at all. */
    fun remembersByApp(prefs: SharedPreferences): Boolean =
        Remember.BY_APP in listOf(styleMode(prefs), toneMode(prefs), languageMode(prefs))

    /** The prefs behind [remembersByApp]. */
    val MODE_KEYS: Set<String> = setOf(Prefs.REMEMBER_STYLE.key, Prefs.REMEMBER_TONE.key, Prefs.REMEMBER_LANGUAGE.key)

    /** By package name. */
    fun apps(prefs: SharedPreferences): Map<String, AppPicks> = parse(prefs[Prefs.HOT_BAR_APPS])

    /**
     * What a dictation into [app] (null: not known) starts with. A remembered prompt that was
     * deleted, or a language that isn't offered any more, counts as not remembered.
     */
    fun inUse(prefs: SharedPreferences, app: String?): InUse {
        val picks = app?.let { apps(prefs)[it] }
        val style = picks?.style?.takeIf { styleMode(prefs) == Remember.BY_APP && exists(prefs, it) }
        val tone = picks?.tone?.takeIf { toneMode(prefs) == Remember.BY_APP }
        val language = when (languageMode(prefs)) {
            Remember.BY_APP -> picks?.language
            Remember.EVERYWHERE -> prefs[Prefs.HOT_BAR_LANGUAGE]
            Remember.ONCE -> null
        }
        return InUse(
            style ?: CleanupPrompts.selectedId(prefs), tone ?: CleanupPrompts.tone(prefs),
            language?.takeIf { it in Translation.offered(prefs) },
        )
    }

    private fun exists(prefs: SharedPreferences, style: String) = when (style) {
        in CleanupStyle.entries.map { it.id } -> true
        CleanupPrompts.CUSTOM_ID -> CleanupPrompts.customSettings(prefs) != null
        else -> CleanupPrompts.load(prefs).custom.any { it.id == style }
    }

    /** The style and tone remembered for [app] as a pick, or null where they are the settings' own. */
    fun startPick(prefs: SharedPreferences, app: String?): PerchPick? {
        val inUse = inUse(prefs, app)
        val otherStyle = inUse.style != CleanupPrompts.selectedId(prefs)
        val otherTone = inUse.tone != CleanupPrompts.tone(prefs)
        if (!otherStyle && !otherTone) return null
        val option = CleanupPrompts.options(prefs, inUse.style, inUse.tone).firstOrNull { it.selected } ?: return null
        val tone = inUse.tone.takeIf { otherTone && option.settings != null }
        // Another tone alone changes nothing for a style that has none.
        return PerchPick(PerchStyle.Cleanup(option), tone = tone).takeIf { otherStyle || tone != null }
    }

    /** [pick] with the tone it leaves to what [app] remembers, so the label beside the button names it too. */
    fun withTone(prefs: SharedPreferences, app: String?, pick: PerchPick): PerchPick {
        if (pick.tone != null || (pick.style as? PerchStyle.Cleanup)?.option?.settings == null) return pick
        return pick.copy(tone = inUse(prefs, app).tone.takeIf { it != CleanupPrompts.tone(prefs) })
    }

    /** Remembers the style and tone of [pick], picked while [app] had the input. */
    fun rememberPick(prefs: SharedPreferences, app: String?, pick: PerchPick) {
        val option = (pick.style as? PerchStyle.Cleanup)?.option ?: return
        // A pick names its style also when only the tone is new.
        val newStyle = option.id.takeIf { it != inUse(prefs, app).style }
        if (newStyle != null) when (styleMode(prefs)) {
            Remember.BY_APP -> change(prefs, app) { it.copy(style = newStyle) }
            Remember.EVERYWHERE -> CleanupPrompts.selectId(prefs, newStyle)
            Remember.ONCE -> Unit
        }
        val newTone = pick.tone ?: return
        when (toneMode(prefs)) {
            Remember.BY_APP -> change(prefs, app) { it.copy(tone = newTone) }
            Remember.EVERYWHERE -> CleanupPrompts.selectTone(prefs, newTone)
            Remember.ONCE -> Unit
        }
    }

    /** Remembers the picked language, null for the text as spoken. */
    fun rememberLanguage(prefs: SharedPreferences, app: String?, code: String?) {
        when (languageMode(prefs)) {
            Remember.BY_APP -> change(prefs, app) { it.copy(language = code.orEmpty()) }
            Remember.EVERYWHERE -> prefs.edit { put(Prefs.HOT_BAR_LANGUAGE, code) }
            Remember.ONCE -> Unit
        }
    }

    /** An unknown app can't be remembered: the pick counts for that dictation. */
    private fun change(prefs: SharedPreferences, app: String?, by: (AppPicks) -> AppPicks) {
        if (app.isNullOrEmpty()) return
        val apps = apps(prefs)
        val before = apps[app] ?: AppPicks()
        val after = by(before)
        if (after != before) store(prefs, apps + (app to after))
    }

    fun forget(prefs: SharedPreferences, app: String) = store(prefs, apps(prefs) - app)

    fun forgetAll(prefs: SharedPreferences) = store(prefs, emptyMap())

    /**
     * Style, tone and language with no app of its own: the settings, and the language used in
     * every app when that is how language is remembered. A newly added app starts with these.
     */
    fun currentPicks(prefs: SharedPreferences): AppPicks {
        val now = inUse(prefs, null)
        return AppPicks(now.style, now.tone, now.language)
    }

    /**
     * A typed or picked package name, trimmed. Null when it is empty, has spaces, or is not a
     * dotted Android name.
     */
    fun packageName(typed: String): String? {
        val name = typed.trim()
        return name.takeIf { PACKAGE.matches(it) }
    }

    /**
     * Adds [app] with [currentPicks] if that package is not stored yet. False when the name is
     * not a package, or the app is already stored.
     */
    fun add(prefs: SharedPreferences, app: String): Boolean {
        val name = packageName(app) ?: return false
        val apps = apps(prefs)
        if (name in apps) return false
        store(prefs, apps + (name to currentPicks(prefs)))
        return true
    }

    /** Replaces what [app] stores. Empty picks forget the app. A bad name is left alone. */
    fun put(prefs: SharedPreferences, app: String, picks: AppPicks) {
        val name = packageName(app) ?: return
        if (picks == AppPicks()) forget(prefs, name) else store(prefs, apps(prefs) + (name to picks))
    }

    /**
     * What the settings screen shows for [app]: stored fields, with a missing or gone style
     * filled from what a dictation there uses now.
     */
    fun editPicks(prefs: SharedPreferences, app: String): AppPicks {
        val stored = apps(prefs)[app]
        val now = inUse(prefs, app)
        return AppPicks(
            style = stored?.style?.takeIf { exists(prefs, it) } ?: now.style,
            tone = stored?.tone ?: now.tone,
            language = stored?.language ?: now.language,
        )
    }

    private fun store(prefs: SharedPreferences, apps: Map<String, AppPicks>) =
        prefs.edit { put(Prefs.HOT_BAR_APPS, format(apps)) }

    /** "Everyday · Casual · Spanish", from what is remembered by app now; empty when none of it is used. */
    fun describe(prefs: SharedPreferences, picks: AppPicks): String {
        val style = picks.style?.takeIf { styleMode(prefs) == Remember.BY_APP }
            ?.let { id -> CleanupPrompts.options(prefs).firstOrNull { it.id == id }?.title }
        val tone = picks.tone?.takeIf { toneMode(prefs) == Remember.BY_APP }?.label
        val language = picks.language?.takeIf { languageMode(prefs) == Remember.BY_APP }
            ?.let { if (it.isEmpty()) Perch.title(PerchLanguage.Original) else Translation.languageName(it) }
        return listOfNotNull(style, tone, language).joinToString(" · ")
    }

    /** One line for the row that opens the screen. */
    fun summary(prefs: SharedPreferences): String {
        val kinds = listOf("Style" to styleMode(prefs), "tone" to toneMode(prefs), "language" to languageMode(prefs))
        if (kinds.map { it.second }.distinct().size > 1) return kinds.joinToString(" · ") { (kind, how) -> "$kind: ${how.short}" }
        return when (kinds.first().second) {
            Remember.BY_APP -> "Remembers your picks for each app"
            Remember.EVERYWHERE -> "Uses your last picks in every app"
            Remember.ONCE -> "Picks count for one dictation"
        }
    }

    /** Anything unreadable is left out, so a damaged entry costs only itself. */
    fun parse(stored: String?): Map<String, AppPicks> {
        if (stored.isNullOrBlank()) return emptyMap()
        val json = try { JSONObject(stored) } catch (_: JSONException) { return emptyMap() }
        return buildMap {
            for (app in json.keys()) {
                val entry = json.optJSONObject(app) ?: continue
                val tone = entry.stringOrNull(TONE)?.let { stored -> Tone.entries.firstOrNull { it.stored == stored } }
                val picks = AppPicks(entry.stringOrNull(STYLE), tone, entry.stringOrNull(LANGUAGE))
                if (picks != AppPicks()) put(app, picks)
            }
        }
    }

    /** Null, which removes the pref, for no apps. */
    fun format(apps: Map<String, AppPicks>): String? {
        if (apps.isEmpty()) return null
        val json = JSONObject()
        for ((app, picks) in apps) {
            val entry = JSONObject()
            picks.style?.let { entry.put(STYLE, it) }
            picks.tone?.let { entry.put(TONE, it.stored) }
            picks.language?.let { entry.put(LANGUAGE, it) }
            json.put(app, entry)
        }
        return json.toString()
    }

    private const val STYLE = "style"
    private const val TONE = "tone"
    private const val LANGUAGE = "language"
    /** One letter or underscore, then more dotted segments: an Android package name. */
    private val PACKAGE = Regex("^[A-Za-z][A-Za-z0-9_]*(\\.[A-Za-z][A-Za-z0-9_]*)+$")
}
