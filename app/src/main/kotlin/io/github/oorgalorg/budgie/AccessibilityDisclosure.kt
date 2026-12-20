package io.github.oorgalorg.budgie

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.provider.Settings
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.edit
import androidx.core.net.toUri
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * The prominent disclosure Google Play requires before an app that isn't an accessibility tool
 * sends the user to enable its accessibility service: what the service accesses and why, and an
 * explicit agreement. The agreement is remembered; [open] shows the disclosure until then.
 */
object AccessibilityDisclosure {
    const val CONSENT_PREF = "accessibility_consent"

    const val TEXT =
        "Budgie uses Android's Accessibility Service for two things:\n\n" +
            "• to insert your dictated text into the text field that has focus, after you tap the button\n" +
            "• to know when a text field takes input or a keyboard is open, so the button can be shown " +
            "only then and never over password fields\n\n" +
            "It does nothing until you tap the button. To put your text at the cursor and check that " +
            "it went in, it reads the current text of that one field, in memory only. It never logs, " +
            "stores or sends what is in your text fields or on your screen. Your audio goes only where " +
            "you chose: nowhere in offline mode, to your chosen provider in online mode."

    fun hasConsent(activity: Activity) = Prefs.of(activity).getBoolean(CONSENT_PREF, false)

    fun giveConsent(activity: Activity) = Prefs.of(activity).edit { putBoolean(CONSENT_PREF, true) }

    /**
     * Open the system's accessibility settings, after showing the disclosure if not agreed yet.
     * A settings screen passes its `showDialog` as [show], so the dialog goes away with the screen.
     */
    fun open(activity: Activity, show: (AlertDialog) -> Unit = { it.show() }) {
        if (hasConsent(activity)) {
            openSettings(activity)
            return
        }
        MaterialAlertDialogBuilder(activity)
            .setTitle("Accessibility permission")
            .setMessage(TEXT)
            .setPositiveButton("Agree and continue") { _, _ ->
                giveConsent(activity)
                openSettings(activity)
            }
            .setNegativeButton("Not now", null)
            .create().let(show)
    }

    fun openSettings(activity: Activity) =
        start(activity, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS), "Can't open the accessibility settings on this phone")

    /**
     * App info, where "Allow restricted settings" lives (⋮ menu). Android blocks the accessibility
     * permission for apps installed from a file until that is allowed.
     */
    fun openAppInfo(activity: Activity) = start(
        activity,
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${activity.packageName}".toUri()),
        "Can't open the app info screen on this phone",
    )

    /** Some phones have no activity for a settings intent; say so instead of crashing. */
    private fun start(activity: Activity, intent: Intent, failure: String) {
        try {
            activity.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(activity, failure, Toast.LENGTH_LONG).show()
        }
    }
}
