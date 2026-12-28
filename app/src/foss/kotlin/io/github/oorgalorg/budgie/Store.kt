package io.github.oorgalorg.budgie

import androidx.activity.ComponentActivity

/** GitHub and F-Droid builds: updates come from the GitHub Releases check in [UpdateCheck]. */
internal object Store {
    const val PLAY = false

    /** foss has no Play In-App Updates. */
    @Suppress("UNUSED_PARAMETER")
    fun attachInAppUpdates(activity: ComponentActivity) = Unit
}
