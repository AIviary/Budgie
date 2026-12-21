package io.github.oorgalorg.budgie

import android.service.quicksettings.TileService

/**
 * A Quick Settings tile that opens the settings (docs/specs/06-settings-and-prefs.md).
 * PR 6 (tests prep): the implementer's; phone-checked.
 */
internal class SettingsTileService : TileService() {
    override fun onStartListening(): Unit = TODO("PR 6")

    override fun onClick(): Unit = TODO("PR 6")
}
