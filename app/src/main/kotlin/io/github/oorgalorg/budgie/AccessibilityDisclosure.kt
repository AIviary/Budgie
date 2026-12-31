package io.github.oorgalorg.budgie

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.Settings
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
    val TEXT: UiText = listOf(
        UiText(R.string.budgie_uses_androids_accessibility_service),
        listOf(
            UiText(R.string.to_put_your_dictation_into),
            UiText(R.string.to_notice_when_a_text),
            UiText(R.string.to_see_which_app_you),
        ).joined("\n"),
        UiText(R.string.apart_from_noticing_text_fields),
    ).joined("\n\n")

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
            setTitle(activity.getString(R.string.accessibility_permission))
            setMessage(activity.text(TEXT))
            setPositiveButton(activity.getString(R.string.agree_and_continue)) { _, _ ->
                giveConsent(activity)
                openSettings(activity)
            }
            setNegativeButton(activity.getString(R.string.not_now)) { _, _ -> }
        }.create()
        show(disclosure)
    }

    fun openSettings(activity: Activity) {
        // Back from the settings, the service may connect a moment later: "Starting" again then.
        ServiceWatch.noteSettingsOpened()
        activity.startFirst(
            listOf(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)),
            R.string.cant_open_the_accessibility_settings,
        )
    }

    /**
     * This app's details screen. Android blocks the accessibility permission for apps installed
     * from a file until "Allow restricted settings" in its ⋮ menu is used.
     */
    fun openAppInfo(activity: Activity) {
        val details = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null))
        activity.startFirst(listOf(details), R.string.cant_open_the_app_info)
    }
}
