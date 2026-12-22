package io.github.oorgalorg.budgie

import android.os.Bundle

/**
 * The main settings screen: the status card, the next steps, transcription, AI cleanup, the
 * phone settings and the links to the other screens; it also runs the entry rules that start the
 * setup assistant (docs/specs/07-main-screen-and-setup.md).
 */
class MainActivity :
    SettingsScreen() {
    override fun buildScreen(savedInstanceState: Bundle?): Unit = TODO("PR 7")
}
