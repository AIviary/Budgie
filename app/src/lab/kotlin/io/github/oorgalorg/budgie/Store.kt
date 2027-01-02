package io.github.oorgalorg.budgie

import android.content.Context
import androidx.activity.ComponentActivity

/** Budgie Lab: a developer build that keeps every dictation for study (docs/lab.md). Never published. */
internal object Store {
    const val PLAY = false

    fun archive(context: Context): DictationArchive = LabArchive(context.applicationContext)
    val row = StoreRow(R.string.lab_saved_dictations, R.string.lab_row, SavedDictationsActivity::class.java)

    /** Lab has no Play In-App Updates. */
    @Suppress("UNUSED_PARAMETER")
    fun attachInAppUpdates(activity: ComponentActivity) = Unit
}
