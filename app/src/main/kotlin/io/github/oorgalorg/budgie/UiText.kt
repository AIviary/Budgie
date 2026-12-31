package io.github.oorgalorg.budgie

import android.content.Context
import androidx.annotation.StringRes

/** A string resource and its arguments: what pure code gives a screen to show. */
data class UiText(@StringRes val id: Int, val args: List<Any> = emptyList()) {
    constructor(@StringRes id: Int, vararg args: Any) : this(id, args.toList())
}

internal fun Context.text(text: UiText): String = getString(text.id, *text.args.toTypedArray())
