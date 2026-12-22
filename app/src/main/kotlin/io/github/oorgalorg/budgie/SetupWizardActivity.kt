package io.github.oorgalorg.budgie

import android.os.Bundle

/**
 * The first-run setup assistant: six steps, then AI cleanup and Keep running as optional pages
 * reached from the last one (docs/specs/07-main-screen-and-setup.md, D1 (b)).
 */
class SetupWizardActivity :
    SettingsScreen() {
    override fun buildScreen(savedInstanceState: Bundle?): Unit = TODO("PR 7")

    companion object Extras {
        /** The intent extra with the name of the step to start at; read only without saved state. */
        const val EXTRA_STEP: String = "setup_step"
    }
}
