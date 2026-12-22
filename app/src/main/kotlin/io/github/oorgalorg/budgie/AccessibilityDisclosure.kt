package io.github.oorgalorg.budgie

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.core.content.edit
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * The prominent disclosure Google Play requires before an app that isn't an accessibility tool
 * sends the user to turn its accessibility service on (docs/specs/06-settings-and-prefs.md). The
 * consent is never backed up, so a restored install shows the disclosure again.
 */
internal object AccessibilityDisclosure {
    /** The approved wording (D2): the parts are separated by one blank line. */
    val TEXT: String = listOf(
        "Budgie uses Android's accessibility service for two things:",
        listOf(
            "• to put your dictation into the text field you are typing in, after you use the button",
            "• to notice when a text field takes input or a keyboard is open, so the button can appear " +
                "only then and never over a password field",
        ).joinToString("\n"),
        "Apart from noticing text fields and the keyboard, it does nothing until you use the button. " +
            "To place your text at the cursor and check that it arrived, it reads the text of that one " +
            "field, in memory only. It never logs, saves or sends what your text fields or your screen " +
            "contain. Your recording goes only where you chose: nowhere in offline mode, to your chosen " +
            "provider in online mode. AI cleanup and translation send the text, not the recording, to " +
            "your chosen provider.",
    ).joinToString("\n\n")

    // The consent pref is read and written only here, so its meaning has one home.

    fun hasConsent(context: Context): Boolean = hasConsent(Prefs.of(context))

    /** For callers that already hold the prefs (the update receiver), and for tests. */
    fun hasConsent(prefs: SharedPreferences): Boolean = prefs[Prefs.ACCESSIBILITY_CONSENT]

    fun giveConsent(context: Context) = storeConsent(Prefs.of(context), true)

    /** Unticking the assistant's "I agree" box takes the consent back, so the disclosure shows again. */
    fun revokeConsent(context: Context) = storeConsent(Prefs.of(context), false)

    internal fun storeConsent(prefs: SharedPreferences, agreed: Boolean) {
        prefs.edit { put(Prefs.ACCESSIBILITY_CONSENT, agreed) }
    }

    /**
     * With consent, straight to the accessibility settings. Otherwise the disclosure goes to [show]:
     * a settings screen passes `{ showDialog(it, DialogTags.DISCLOSURE) }`, so the dialog closes
     * with the screen and comes back after a rotation.
     */
    fun open(activity: Activity, show: (AlertDialog) -> Unit) {
        if (hasConsent(activity)) {
            openSettings(activity)
            return
        }
        val disclosure = MaterialAlertDialogBuilder(activity).apply {
            setTitle("Accessibility permission")
            setMessage(TEXT)
            setPositiveButton("Agree and continue") { _, _ ->
                giveConsent(activity)
                openSettings(activity)
            }
            setNegativeButton("Not now") { _, _ -> }
        }.create()
        show(disclosure)
    }

    fun openSettings(activity: Activity) = launch(
        activity, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS),
        "Can't open the accessibility settings on this phone",
    )

    /**
     * This app's details screen. Android blocks the accessibility permission for apps installed
     * from a file until "Allow restricted settings" in its ⋮ menu is used.
     */
    fun openAppInfo(activity: Activity) = launch(
        activity,
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null)),
        "Can't open the app info screen on this phone",
    )

    /** Some phones lack one of these screens; a toast says so instead of a crash. */
    private fun launch(activity: Activity, intent: Intent, missing: String) {
        try {
            activity.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(activity, missing, Toast.LENGTH_LONG).show()
        }
    }
}
