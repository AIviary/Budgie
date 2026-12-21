package io.github.oorgalorg.budgie

import android.app.Application
import android.content.Context
import android.view.ContextThemeWrapper
import io.github.oorgalorg.budgie.Prefs.seedInstallThreads
import com.google.android.material.R as MR
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.MaterialColors

/** Applies the wallpaper colors (Material You) to every screen where the phone offers them. */
class BudgieApp : Application() {
    override fun onCreate() {
        super.onCreate()
        DynamicColors.applyToActivitiesIfAvailable(this)
        // Restore allowed settings before the empty-prefs check of a fresh install.
        SettingsBackup.applyRestoredIfLiveEmpty(this)
        // First seed: it tells a fresh install by its empty prefs, and migratePrefs below writes some.
        val prefs = Prefs.of(this)
        prefs.seedInstallThreads()
        CleanupPrompts.migratePrefs(prefs)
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
    val chip: Int, val onChip: Int,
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
                chip = c(MR.attr.colorSecondaryContainer), onChip = c(MR.attr.colorOnSecondaryContainer),
            )
        }
    }
}
