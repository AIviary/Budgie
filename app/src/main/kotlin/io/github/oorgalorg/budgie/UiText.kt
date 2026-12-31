package io.github.oorgalorg.budgie

import android.content.Context
import androidx.annotation.PluralsRes
import androidx.annotation.StringRes
import java.util.Locale

/** Text that pure code gives a screen to show: resolved with [text], in the app's language. */
sealed interface UiText {
    /** Shown as it is: a name, or what a server said. */
    data class Raw(val text: String) : UiText

    /** An argument can be a [UiText] too. */
    data class Res(@StringRes val id: Int, val args: List<Any>) : UiText
    data class Plural(@PluralsRes val id: Int, val count: Int) : UiText

    /** Whole sentences, lines or names, never parts of one sentence. */
    data class Joined(val parts: List<UiText>, val separator: String) : UiText

    /** A language's name, from Android; [code] is one of [Prefs.LANGUAGES]. */
    data class Language(val code: String) : UiText
}

@Suppress("FunctionName") // Reads as the constructor of the usual case.
fun UiText(@StringRes id: Int, vararg args: Any): UiText = UiText.Res(id, args.toList())

internal fun List<UiText>.joined(separator: String): UiText = UiText.Joined(this, separator)

internal fun Context.text(text: UiText): String = when (text) {
    is UiText.Raw -> text.text
    is UiText.Res ->
        if (text.args.isEmpty()) getString(text.id)
        else getString(text.id, *text.args.map { if (it is UiText) text(it) else it }.toTypedArray())
    is UiText.Plural -> resources.getQuantityString(text.id, text.count, text.count)
    is UiText.Joined -> text.parts.joinToString(text.separator) { text(it) }
    is UiText.Language -> if (text.code.isEmpty()) getString(R.string.detect_automatically) else languageName(text.code, Locale.forLanguageTag(getString(R.string.app_language)))
}

/** Android's name for the language in [shownIn], or the English one where Android has none. */
private fun languageName(code: String, shownIn: Locale): String {
    val english = Translation.languageName(code)
    if (shownIn.language == "en") return english
    return Locale.forLanguageTag(code).getDisplayLanguage(shownIn).takeUnless { it.isEmpty() || it == code } ?: english
}
