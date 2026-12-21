package io.github.oorgalorg.budgie

import android.app.Activity
import android.content.Context
import androidx.appcompat.app.AlertDialog

/**
 * The prominent disclosure Google Play requires before Budgie sends the user to turn its
 * accessibility service on (docs/specs/06-settings-and-prefs.md). PR 6 (tests prep): every body
 * is the implementer's; [TEXT] is D2 (a)'s text, pinned by AccessibilityDisclosureTest.
 */
internal object AccessibilityDisclosure {
    val TEXT: String get() = TODO("PR 6")

    fun hasConsent(context: Context): Boolean = TODO("PR 6")

    fun giveConsent(context: Context): Unit = TODO("PR 6")

    /** For PR 7's "I agree" box. */
    fun revokeConsent(context: Context): Unit = TODO("PR 6")

    /** [show] is required: a settings screen passes `{ showDialog(it, DialogTags.DISCLOSURE) }`. */
    fun open(activity: Activity, show: (AlertDialog) -> Unit): Unit = TODO("PR 6")

    fun openSettings(activity: Activity): Unit = TODO("PR 6")

    fun openAppInfo(activity: Activity): Unit = TODO("PR 6")
}
