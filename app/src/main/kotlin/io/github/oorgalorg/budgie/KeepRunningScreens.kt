package io.github.oorgalorg.budgie

import android.app.Activity
import android.app.AppOpsManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.util.Log
import androidx.core.net.toUri
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The Android side of [KeepRunning] (docs/specs/08-phone-makers.md): the maker from `Build`, each
 * step's status, and opening a step's screens through [startFirst]. Checked on a phone, not on the
 * JVM.
 */
object KeepRunningScreens {

    private const val TAG = "Budgie"

    /** Xiaomi's own app op for Autostart; not in AOSP. */
    private const val OP_XIAOMI_AUTOSTART = 10008

    private val maker: MakerEntry by lazy {
        // Platform types: a ROM could leave either one null.
        val manufacturer: String? = Build.MANUFACTURER
        val brand: String? = Build.BRAND
        KeepRunning.entry(KeepRunning.detect(manufacturer.orEmpty(), brand.orEmpty()))
    }

    /** Only the first failed Autostart read is logged; it would fail the same way on every refresh. */
    private val autostartFailureLogged = AtomicBoolean(false)

    /** This phone's table entry, detected once per process from `Build.MANUFACTURER` and `Build.BRAND`. */
    fun current(): MakerEntry = maker

    /** Never throws: a failed read is [StepStatus.UNKNOWN]. One binder or reflective call at most. */
    fun status(context: Context, step: KeepRunningStep): StepStatus = try {
        KeepRunning.status(
            step.status,
            allowlisted = { readAllowlisted(context) },
            autostartMode = { readXiaomiAutostart(context) },
        )
    } catch (_: Exception) {
        StepStatus.UNKNOWN
    }

    /** Tries [KeepRunning.candidates] in order, each with `FLAG_ACTIVITY_NEW_TASK`; a toast if none opens. */
    fun open(activity: Activity, step: KeepRunningStep) {
        val intents = KeepRunning.candidates(step, activity.packageName).map(::intentFor)
        activity.startFirst(intents, KeepRunning.OPEN_FAILED)
    }

    // A new task keeps the maker's screen out of Budgie's task, which the recents-lock note relies on.
    private fun intentFor(target: OpenTarget): Intent {
        val intent = when (target) {
            is OpenTarget.Screen -> Intent().setClassName(target.packageName, target.className).also { screen ->
                for ((key, value) in target.extras) screen.putExtra(key, value)
            }
            is OpenTarget.Action -> Intent(target.action).also { action ->
                target.data?.let { action.data = it.toUri() }
            }
        }
        return intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }

    private fun readAllowlisted(context: Context): Boolean? =
        context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName)

    /**
     * The hidden `checkOpNoThrow(op, uid, package)`, looked up once per process; null when the
     * lookup failed (no such method, or a hidden-API refusal), which is then logged once.
     */
    private val checkOp: Method? by lazy {
        try {
            val primitiveInt = Integer.TYPE
            AppOpsManager::class.java.getMethod("checkOpNoThrow", primitiveInt, primitiveInt, String::class.java)
        } catch (e: Exception) {
            noteAutostartFailure(e.javaClass.simpleName)
            null
        }
    }

    /** Xiaomi's Autostart mode. Hidden API, so anything going wrong is a failed read (null). */
    private fun readXiaomiAutostart(context: Context): Int? {
        val method = checkOp ?: return null
        val appOps = context.getSystemService(AppOpsManager::class.java)
            ?: return noteAutostartFailure("no AppOpsManager")
        val result = try {
            val ownUid = Process.myUid()
            method.invoke(appOps, OP_XIAOMI_AUTOSTART, ownUid, context.packageName)
        } catch (e: Exception) {
            val cause = (e as? InvocationTargetException)?.targetException ?: e
            return noteAutostartFailure(cause.javaClass.simpleName)
        }
        return result as? Int ?: noteAutostartFailure("not an Int: ${result?.javaClass?.simpleName}")
    }

    private fun noteAutostartFailure(why: String): Int? {
        if (autostartFailureLogged.compareAndSet(false, true)) Log.w(TAG, "Can't read Xiaomi Autostart: $why")
        return null
    }
}
