package io.github.oorgalorg.budgie

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.util.Log
import android.widget.Toast
import androidx.annotation.StringRes

private const val SCREENS_TAG = "Budgie"

/**
 * Opens Android keyboard settings so the user can turn keyboard voice typing on or off.
 * Tries input-method settings, then voice-input settings. A toast if none opens. Never crashes the tap.
 */
fun Activity.openKeyboardVoiceTypingSettings() {
    startFirst(
        KEYBOARD_VOICE_TYPING_SETTINGS_ACTIONS.map { Intent(it) },
        KEYBOARD_VOICE_TYPING_SETTINGS_FAILED,
    )
}

/**
 * Starts the first of [intents] that opens; `ActivityNotFoundException`, `SecurityException` and
 * any other `RuntimeException` move on to the next. If none opens, shows [failure] as a long toast
 * and returns false. Adds no flags (docs/specs/08-phone-makers.md, "startFirst").
 */
fun Activity.startFirst(intents: List<Intent>, @StringRes failure: Int): Boolean {
    for (intent in intents) {
        val target = describeTarget(intent)
        val refusal: Exception = try {
            startActivity(intent)
            Log.i(SCREENS_TAG, "Opened $target")
            return true
        } catch (missing: ActivityNotFoundException) {
            // Not on this system version.
            missing
        } catch (denied: SecurityException) {
            // Present but not exported, or guarded by a permission Budgie lacks.
            denied
        } catch (odd: RuntimeException) {
            // A maker's ROM throwing something else from a non-public screen: a tap must never crash.
            Log.w(SCREENS_TAG, "Refused $target unexpectedly: ${odd.javaClass.simpleName}")
            continue
        }
        Log.i(SCREENS_TAG, "Refused $target: ${refusal.javaClass.simpleName}")
    }
    Toast.makeText(this, failure, Toast.LENGTH_LONG).show()
    return false
}

/** `package/class` for an explicit intent, else its action; never the data. */
private fun describeTarget(intent: Intent): String =
    intent.component?.flattenToString() ?: intent.action ?: "(no target)"
