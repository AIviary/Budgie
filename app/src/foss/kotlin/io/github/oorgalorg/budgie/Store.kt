package io.github.oorgalorg.budgie

import android.content.Context
import androidx.activity.ComponentActivity

/** GitHub and F-Droid builds: updates come from the GitHub Releases check in [UpdateCheck]. */
internal object Store {
    const val PLAY = false

    /** Dictations are kept only by the `lab` flavor. */
    @Suppress("UNUSED_PARAMETER")
    fun archive(context: Context): DictationArchive? = null
    val row: StoreRow? = null

    /** foss has no Play In-App Updates. */
    @Suppress("UNUSED_PARAMETER")
    fun attachInAppUpdates(activity: ComponentActivity) = Unit
}
