package io.github.oorgalorg.budgie

import android.app.Activity
import android.content.Context

/**
 * The Android side of [KeepRunning] (docs/specs/08-phone-makers.md): the maker from `Build`, each
 * step's status, and opening a step's screens through [startFirst]. Checked on a phone, not on the
 * JVM. PR 8 (tests prep): every body is the implementer's.
 */
object KeepRunningScreens {

    /** This phone's table entry, detected once per process from `Build.MANUFACTURER` and `Build.BRAND`. */
    fun current(): MakerEntry = TODO("PR 8")

    /** Never throws: a failed read is [StepStatus.UNKNOWN]. */
    fun status(context: Context, step: KeepRunningStep): StepStatus = TODO("PR 8")

    /** Tries [KeepRunning.candidates] in order, each with `FLAG_ACTIVITY_NEW_TASK`; a toast if none opens. */
    fun open(activity: Activity, step: KeepRunningStep): Unit = TODO("PR 8")
}
