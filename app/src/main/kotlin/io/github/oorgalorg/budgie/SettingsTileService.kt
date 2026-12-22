package io.github.oorgalorg.budgie

import android.annotation.SuppressLint
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService

/** A Quick Settings tile that opens Budgie's settings from anywhere (docs/specs/06-settings-and-prefs.md). */
internal class SettingsTileService : TileService() {

    override fun onStartListening() {
        super.onStartListening()
        // A shortcut, not an on/off switch, so it never shows as active. Android may not have a tile yet.
        qsTile?.let { tile ->
            tile.state = Tile.STATE_INACTIVE
            tile.updateTile()
        }
    }

    override fun onClick() {
        super.onClick()
        // An action of its own: PendingIntents match by Intent.filterEquals, which ignores flags, so
        // without it the download notification's MainActivity intent (also request code 0) could
        // stand in for this one and drop CLEAR_TOP. MainActivity doesn't look at the action.
        val settings = Intent(this, MainActivity::class.java)
            .setAction(ACTION_OPEN_FROM_TILE)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        if (Build.VERSION.SDK_INT >= 34) {
            // The action already keeps this apart from the update notice's PendingIntent; its own
            // request code (UpdateNotice.REQUEST_CODE, not 0) is a second guard for the notice's extra.
            val pending = PendingIntent.getActivity(
                this, TILE_REQUEST_CODE, settings, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
            )
            startActivityAndCollapse(pending)
        } else {
            openBeforeAndroid14(settings)
        }
    }

    /** Before Android 14 the Intent variant is the only one; it throws only from 14 on. */
    @Suppress("DEPRECATION")
    @SuppressLint("StartActivityAndCollapseDeprecated")
    private fun openBeforeAndroid14(intent: Intent) = startActivityAndCollapse(intent)

    companion object {
        private const val TILE_REQUEST_CODE = 0
        /** Only tells the tile's PendingIntent apart from other ones that open [MainActivity]. */
        const val ACTION_OPEN_FROM_TILE: String = "io.github.oorgalorg.budgie.action.OPEN_FROM_TILE"
    }
}
