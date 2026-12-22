package io.github.oorgalorg.budgie

import android.os.Bundle

/**
 * "Keep running": [KeepRunning.INTRO] as a note, then the maker's steps
 * (docs/specs/08-phone-makers.md).
 */
class KeepRunningActivity : SettingsScreen() {
    override fun buildScreen(savedInstanceState: Bundle?) {
        setScreen("Keep running") {
            addView(note(KeepRunning.INTRO))
            addKeepRunningSteps()
        }
    }
}
