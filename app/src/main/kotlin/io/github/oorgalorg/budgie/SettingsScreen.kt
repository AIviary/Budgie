package io.github.oorgalorg.budgie

import android.Manifest
import android.content.SharedPreferences
import android.graphics.drawable.Drawable
import android.os.Build
import android.os.Bundle
import android.view.View
import android.widget.LinearLayout
import android.widget.TextView
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.app.ActivityCompat
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

/**
 * Base of the settings screens (docs/specs/06-settings-and-prefs.md, "Settings screens: the
 * shared base"). PR 6 (tests prep): every body that is `TODO("PR 6")` is the implementer's, with
 * the lifecycle overrides the description lists (edge-to-edge before `super.onCreate`, then
 * [buildScreen]; refresh on resume; dismiss dialogs and tree listeners on destroy; save and reopen
 * the tagged dialog). Kept as they were: [addBackgroundSteps] (PR 8's), [askAboutCustomKey]
 * (PR 2's) and [requestLocalNetworkFor] (with its request code now named).
 */
abstract class SettingsScreen protected constructor() : AppCompatActivity() {

    /** False on the main screen, the app's root. */
    protected open val showsBackArrow: Boolean get() = true

    override fun onCreate(savedInstanceState: Bundle?): Unit = TODO("PR 6")

    /** Called last by [onCreate]: a screen builds its page here. */
    protected open fun buildScreen(savedInstanceState: Bundle?) {}

    override fun onResume(): Unit = TODO("PR 6")

    override fun onDestroy(): Unit = TODO("PR 6")

    override fun onSaveInstanceState(outState: Bundle): Unit = TODO("PR 6")

    override fun onPostCreate(savedInstanceState: Bundle?): Unit = TODO("PR 6")

    // --- Dialogs ---

    protected fun showDialog(
        dialog: AlertDialog, tag: String? = null, args: Bundle? = null, vararg drafts: TextView,
    ): AlertDialog = TODO("PR 6")

    protected open fun reopenDialog(tag: String, args: Bundle): Unit = TODO("PR 6")

    // --- Page ---

    protected fun setScreen(
        title: String, bottomBar: View? = null, keepPosition: Boolean = false, content: LinearLayout.() -> Unit,
    ): Unit = TODO("PR 6")

    open fun refresh(): Unit = TODO("PR 6")

    protected fun onRefresh(update: () -> Unit): Unit = TODO("PR 6")

    // Rows: each returns the row; the caller adds it.

    protected fun settingsRow(
        title: String, subtitle: String, widget: View? = null, icon: Int? = null, onClick: (() -> Unit)? = null,
    ): LinearLayout = TODO("PR 6")

    protected fun LinearLayout.subtitle(): TextView = TODO("PR 6")

    protected fun LinearLayout.textColumn(): LinearLayout = TODO("PR 6")

    protected fun toggleRow(
        title: String, subtitle: String, icon: Int? = null, get: () -> Boolean, set: (Boolean) -> Unit,
    ): LinearLayout = TODO("PR 6")

    protected fun switchRow(title: String, subtitle: String,
        pref: BooleanPref, icon: Int? = null, onChange: (Boolean) -> Unit = {},
    ): LinearLayout = TODO("PR 6")

    protected fun <T> choiceRow(title: String,
        options: List<Pair<T, String>>, icon: Int? = null, current: () -> T, onPick: (T) -> Unit,
        unknownLabel: String = "",
    ): LinearLayout = TODO("PR 6")

    /** [choiceRow] bound to [pref]: reads it for the subtitle and writes a pick. */
    protected fun <T> choiceRow(title: String, options: List<Pair<T, String>>, icon: Int?, pref: Pref<T>): LinearLayout =
        TODO("PR 6")

    protected fun navRow(title: String, subtitle: String, screen: Class<out SettingsScreen>, icon: Int? = null): LinearLayout =
        TODO("PR 6")

    /** The row reports itself to accessibility as a switch or a radio button, checked or not. */
    protected fun markCheckable(row: View, kind: CheckableKind, checked: Boolean): Unit = TODO("PR 6")

    // --- Cloud rows ---

    protected fun providerRow(task: CloudTask, title: String): LinearLayout = TODO("PR 6")

    protected fun modelRow(task: CloudTask, title: String): LinearLayout = TODO("PR 6")

    protected fun pickModel(task: CloudTask, title: String): Unit = TODO("PR 6")

    protected fun forgettingStaleThinkingLevel(task: CloudTask, change: () -> Unit): Unit = TODO("PR 6")

    protected fun geminiThinkingRow(): LinearLayout = TODO("PR 6")

    // --- Kept: PR 8 rewrites it ---

    /**
     * The settings this phone's maker needs so the service survives "clear all" and battery
     * saving (see [BackgroundSettings]), numbered, with a ✓ where the state can be read.
     */
    protected fun LinearLayout.addBackgroundSteps() {
        val vendor = BackgroundSettings.vendor()
        BackgroundSettings.steps(vendor, packageName).forEachIndexed { i, step ->
            val row = settingsRow("${i + 1}. ${step.title}", "") { BackgroundSettings.open(this@SettingsScreen, step) }
            val sub = row.subtitle()
            onRefresh {
                sub.visibility = View.VISIBLE
                sub.text = if (step.status(this@SettingsScreen) == BackgroundSettings.Status.DONE) "Done" else step.howTo
            }
            addView(row)
        }
        if (BackgroundSettings.hasRecentsLock(vendor)) {
            addView(note(
                "Also lock Budgie in the recent apps: open this screen, open the recent apps, then " +
                    "long-press (or swipe down on) Budgie and tap the lock. \"Clear all\" then leaves it running."
            ))
        }
        addView(note("Settings for ${vendor.label}. If a screen doesn't open, Budgie's app info opens instead."))
    }

    // --- Views and helpers ---

    protected fun note(text: String): TextView = TODO("PR 6")

    protected fun sectionHeader(title: String): TextView = TODO("PR 6")

    protected fun textField(
        label: String, placeholder: String? = null, field: TextInputEditText.() -> Unit = {},
    ): TextInputLayout = TODO("PR 6")

    protected val TextInputLayout.input: TextInputEditText get() = TODO("PR 6")

    protected fun dialogContent(vararg views: View): LinearLayout = TODO("PR 6")

    protected fun rounded(color: Int, radiusDp: Int): Drawable = TODO("PR 6")

    protected fun vertical(padH: Int, padV: Int = padH): LinearLayout = TODO("PR 6")

    protected fun dp(n: Int): Int = TODO("PR 6")

    protected fun hasPerm(p: String): Boolean = TODO("PR 6")

    protected fun attrColor(attr: Int): Int = TODO("PR 6")

    protected fun prefs(): SharedPreferences = TODO("PR 6")

    protected fun toast(msg: String): Unit = TODO("PR 6")

    // --- Kept: PR 2's and Budgie's ---

    /**
     * Asks before the custom key goes to another server ([customKeyNeedsConfirmation] decides
     * when): [decided] gets true for "Remove key", false for "Keep key". Back or a tap outside
     * calls nothing, so nothing is saved. No tag: a recreated screen shows the address again,
     * not this question.
     */
    protected fun askAboutCustomKey(oldAddress: String, newAddress: String, decided: (removeKey: Boolean) -> Unit) {
        val oldHost = customAddressHost(oldAddress).orEmpty()
        val newHost = customAddressHost(newAddress)
        val keepIf = if (newHost == null) "you'll use it with this server again" else "$newHost should receive it"
        showDialog(MaterialAlertDialogBuilder(this)
            .setTitle("Remove the saved API key?")
            .setMessage("The custom server key was saved for $oldHost. Keep it only if $keepIf.")
            .setPositiveButton("Remove key") { _, _ -> decided(true) }
            .setNegativeButton("Keep key") { _, _ -> decided(false) }
            .create())
    }

    /**
     * Android 17 blocks connections into the local network without `ACCESS_LOCAL_NETWORK`. Asked
     * for when a custom server address that looks local is saved, not before anyone needs it.
     */
    protected fun requestLocalNetworkFor(rawAddress: String) {
        if (Build.VERSION.SDK_INT < 37 || !looksLikeLocalNetwork(normalizeBaseUrl(rawAddress))) return
        if (hasPerm(Manifest.permission.ACCESS_LOCAL_NETWORK)) return
        ActivityCompat.requestPermissions(this, arrayOf(Manifest.permission.ACCESS_LOCAL_NETWORK), REQUEST_LOCAL_NETWORK)
    }

    companion object Layout {
        const val LP_MATCH: Int = LinearLayout.LayoutParams.MATCH_PARENT
        const val LP_WRAP: Int = LinearLayout.LayoutParams.WRAP_CONTENT

        /** Permission request codes: the same values as before, now named (review §7, Minor). */
        const val REQUEST_MIC_ON_LAUNCH: Int = 1
        const val REQUEST_NOTIFICATIONS: Int = 2
        const val REQUEST_LOCAL_NETWORK: Int = 3
        const val REQUEST_MIC_ROW: Int = 4
    }
}
