package com.evilknivel.phonewhisper

import android.app.Activity
import android.content.Intent
import android.provider.Settings
import androidx.core.content.edit
import androidx.core.net.toUri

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

    /** Open the system's accessibility settings, after showing the disclosure if not agreed yet. */
    fun open(activity: Activity) {
        if (hasConsent(activity)) {
            openSettings(activity)
            return
        }
        com.google.android.material.dialog.MaterialAlertDialogBuilder(activity)
            .setTitle("Accessibility permission")
            .setMessage(TEXT)
            .setPositiveButton("Agree and continue") { _, _ ->
                giveConsent(activity)
                openSettings(activity)
            }
            .setNegativeButton("Not now", null)
            .show()
    }

    fun openSettings(activity: Activity) =
        activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))

    /**
     * App info, where "Allow restricted settings" lives (⋮ menu). Android blocks the accessibility
     * permission for apps installed from a file until that is allowed.
     */
    fun openAppInfo(activity: Activity) = activity.startActivity(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, "package:${activity.packageName}".toUri())
    )
}
