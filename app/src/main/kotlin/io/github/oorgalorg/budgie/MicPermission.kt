package io.github.oorgalorg.budgie

import android.Manifest
import android.app.Activity
import android.content.pm.PackageManager
import android.os.Bundle
import android.widget.Toast
import androidx.annotation.StringRes
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat

// When a denied microphone request leads to app info (docs/specs/07-main-screen-and-setup.md).
// The rules are pure (MicPermissionTest pins them); MicPermissionAsker, below them, is the
// Android side both screens use.

internal enum class MicAnswer { GRANTED, DENIED, BLOCKED, UNCLEAR }

/** [rationaleBefore] was noted before the request, [rationaleAfter] is read with the result. */
internal fun micAnswer(granted: Boolean, rationaleBefore: Boolean, rationaleAfter: Boolean): MicAnswer = when {
    granted -> MicAnswer.GRANTED
    rationaleAfter -> MicAnswer.DENIED
    // The rationale went away with this answer: the second denial, after which Android stops asking.
    rationaleBefore -> MicAnswer.BLOCKED
    // A dismissed prompt and a prompt Android never showed look the same.
    else -> MicAnswer.UNCLEAR
}

/**
 * What a screen remembers between requests; kept in its saved state, never in prefs. [UNCLEAR]:
 * one answer came without a visible choice. [BLOCKED]: Android won't ask any more.
 */
internal enum class MicMemory { NONE, UNCLEAR, BLOCKED }

internal enum class MicTap { NOTHING, REQUEST, OPEN_APP_INFO }

internal fun micTap(granted: Boolean, memory: MicMemory): MicTap = when {
    granted -> MicTap.NOTHING
    memory == MicMemory.BLOCKED -> MicTap.OPEN_APP_INFO
    else -> MicTap.REQUEST
}

/** [message] is a toast; null for none. */
internal data class MicOutcome(val memory: MicMemory, val openAppInfo: Boolean, @StringRes val message: Int?)

/** [fromTap]: the request came from a tap on the row, not from the screen's own request on launch. */
internal fun micResult(answer: MicAnswer, memory: MicMemory, fromTap: Boolean): MicOutcome = when (answer) {
    MicAnswer.GRANTED, MicAnswer.DENIED -> MicOutcome(MicMemory.NONE, openAppInfo = false, message = null)
    // App info doesn't open now: the user has just said no.
    MicAnswer.BLOCKED -> MicOutcome(MicMemory.BLOCKED, openAppInfo = false, message = if (fromTap) MIC_BLOCKED else null)
    MicAnswer.UNCLEAR -> when {
        // The screen's own request on launch never leads to app info.
        !fromTap -> MicOutcome(memory, openAppInfo = false, message = null)
        // No prompt twice in a row: Android isn't showing one any more.
        memory == MicMemory.UNCLEAR -> MicOutcome(MicMemory.BLOCKED, openAppInfo = true, message = MIC_IN_APP_INFO)
        // Noted as unclear; a blocked memory (whose tap opens app info without asking) stays blocked.
        else -> MicOutcome(maxOf(memory, MicMemory.UNCLEAR), openAppInfo = false, message = MIC_UNCLEAR)
    }
}

/** What a permission result is to the asker. */
internal enum class MicRequest {
    /** Not a microphone request: another part of the screen handles it. */
    OTHER,

    /** Empty results: the request was interrupted, which says nothing about the user's choice. */
    INTERRUPTED,
    FROM_TAP,
    ON_LAUNCH,
}

internal fun micRequest(requestCode: Int, resultCount: Int): MicRequest = when {
    requestCode != SettingsScreen.REQUEST_MIC_ROW && requestCode != SettingsScreen.REQUEST_MIC_ON_LAUNCH -> MicRequest.OTHER
    resultCount == 0 -> MicRequest.INTERRUPTED
    requestCode == SettingsScreen.REQUEST_MIC_ROW -> MicRequest.FROM_TAP
    else -> MicRequest.ON_LAUNCH
}

private val MIC_BLOCKED: Int = R.string.microphone_blocked_tap_again_to
private val MIC_UNCLEAR: Int = R.string.microphone_not_allowed_tap_again
private val MIC_IN_APP_INFO: Int = R.string.allow_the_microphone_under_permissions

/**
 * A screen's microphone requests: notes the rationale before each one, remembers what the answers
 * said (in the screen's saved state, never in prefs) and acts on them with [micResult]. The
 * screen passes [request] (its `requestMicrophone`) and forwards its permission results to [onResult].
 */
internal class MicPermissionAsker(private val activity: Activity, private val request: (Int) -> Unit) {
    var memory: MicMemory = MicMemory.NONE
        private set

    /** Noted before each request; the answer is read against it. */
    private var rationaleBefore = false

    val granted: Boolean
        get() = ContextCompat.checkSelfPermission(activity, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    /** The screen can be recreated under the permission dialog, so the noted rationale is kept too. */
    fun restore(saved: Bundle?) {
        if (saved == null) return
        memory = MicMemory.entries.firstOrNull { it.name == saved.getString(KEY_MEMORY) } ?: MicMemory.NONE
        rationaleBefore = saved.getBoolean(KEY_RATIONALE)
    }

    fun save(into: Bundle) {
        into.putString(KEY_MEMORY, memory.name)
        into.putBoolean(KEY_RATIONALE, rationaleBefore)
    }

    /** A tap on a microphone row. */
    fun tap() {
        when (micTap(granted, memory)) {
            MicTap.NOTHING -> Unit
            MicTap.OPEN_APP_INFO -> openAppInfo(MIC_IN_APP_INFO)
            MicTap.REQUEST -> ask(SettingsScreen.REQUEST_MIC_ROW)
        }
    }

    /** The main screen's own request when it opens; its answer never leads to app info. */
    fun askOnLaunch() = ask(SettingsScreen.REQUEST_MIC_ON_LAUNCH)

    private fun ask(code: Int) {
        rationaleBefore = rationaleNow()
        request(code)
    }

    /** True when [requestCode] was a microphone request; the screen refreshes then. */
    fun onResult(requestCode: Int, results: IntArray): Boolean {
        val fromTap = when (micRequest(requestCode, results.size)) {
            MicRequest.OTHER -> return false
            MicRequest.INTERRUPTED -> return true
            MicRequest.FROM_TAP -> true
            MicRequest.ON_LAUNCH -> false
        }
        val answer = micAnswer(results[0] == PackageManager.PERMISSION_GRANTED, rationaleBefore, rationaleNow())
        val outcome = micResult(answer, memory, fromTap)
        memory = outcome.memory
        if (outcome.openAppInfo) openAppInfo(outcome.message)
        else outcome.message?.let { Toast.makeText(activity, it, Toast.LENGTH_LONG).show() }
        return true
    }

    private fun rationaleNow(): Boolean =
        ActivityCompat.shouldShowRequestPermissionRationale(activity, Manifest.permission.RECORD_AUDIO)

    private fun openAppInfo(message: Int?) {
        message?.let { Toast.makeText(activity, it, Toast.LENGTH_LONG).show() }
        AccessibilityDisclosure.openAppInfo(activity)
    }

    private companion object Keys {
        const val KEY_MEMORY = "mic_memory"
        const val KEY_RATIONALE = "mic_rationale_before"
    }
}
