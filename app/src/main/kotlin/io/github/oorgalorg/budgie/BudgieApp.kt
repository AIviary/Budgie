package io.github.oorgalorg.budgie

import android.app.Application
import android.content.Context
import android.content.SharedPreferences
import android.view.ContextThemeWrapper
import com.google.android.material.R as MR
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.MaterialColors

/** Applies the wallpaper colors (Material You) to every screen where the phone offers them. */
class BudgieApp : Application() {
    override fun onCreate() {
        super.onCreate()
        DynamicColors.applyToActivitiesIfAvailable(this)
        // Seeds a fresh install, then runs the upgrades. A restore from backup comes after this
        // (SettingsBackupAgent) and overwrites what applies.
        val prefs = Prefs.of(this)
        Prefs.startUp(prefs, Runtime.getRuntime().availableProcessors())
        // Ask for a backup once per start too, so an install that never changes a setting after
        // the update still gets one. Android skips the upload when nothing changed.
        prefs.registerOnSharedPreferenceChangeListener(backupListener)
        SettingsBackup.requestBackup(this)
        // The 7 days of unfinished downloads are checked here and when the settings open.
        Thread({
            try {
                ModelDownloader.pruneInstalled(this)
            } catch (t: Throwable) {
                android.util.Log.w("BudgieApp", "Cleaning up model folders failed", t)
            }
        }, "Budgie:prune").start()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (shouldTrimModels(level)) DictationRuntime.owner?.onMemoryPressure("memory trim $level", isSevereTrim(level))
    }

    @Suppress("OVERRIDE_DEPRECATION", "DEPRECATION")
    override fun onLowMemory() {
        super.onLowMemory()
        DictationRuntime.owner?.onMemoryPressure("low memory", severe = true)
    }

    // A field: SharedPreferences holds its listeners weakly.
    private val backupListener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
        if (SettingsBackup.affectsBackup(key)) SettingsBackup.requestBackup(this)
    }
}

/**
 * The floating button's colors, from the same theme as the settings: wallpaper colors where the
 * phone has them, Budgie's navy and yellow otherwise, light or dark with the system. The service
 * reads them again when the configuration changes (dark mode, a new wallpaper). Recording, AI
 * cleanup and errors keep their fixed colors, because the colors carry the meaning.
 */
data class OverlayColors(
    val button: Int, val onButton: Int,
    val busy: Int, val onBusy: Int,
    val bubble: Int, val onBubble: Int,
) {
    companion object {
        private fun themed(context: Context): Context =
            DynamicColors.wrapContextIfAvailable(ContextThemeWrapper(context, R.style.Theme_PhoneWhisper))

        fun from(context: Context): OverlayColors {
            val themed = themed(context)
            fun c(attr: Int) = MaterialColors.getColor(themed, attr, 0xFF000000.toInt())
            return OverlayColors(
                button = c(androidx.appcompat.R.attr.colorPrimary), onButton = c(MR.attr.colorOnPrimary),
                busy = c(MR.attr.colorPrimaryContainer), onBusy = c(MR.attr.colorOnPrimaryContainer),
                bubble = c(MR.attr.colorSurfaceInverse), onBubble = c(MR.attr.colorOnSurfaceInverse),
            )
        }
    }
}
