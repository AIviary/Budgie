package com.evilknivel.phonewhisper

import android.app.Application
import android.content.Context
import android.view.ContextThemeWrapper
import com.google.android.material.R as MR
import com.google.android.material.color.DynamicColors
import com.google.android.material.color.MaterialColors

/** Applies the wallpaper colors (Material You) to every screen where the phone offers them. */
class BudgieApp : Application() {
    override fun onCreate() {
        super.onCreate()
        DynamicColors.applyToActivitiesIfAvailable(this)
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
    val busy: Int, val onBusy: Int, val spinner: Int,
    val bubble: Int, val onBubble: Int,
    val chip: Int, val onChip: Int,
) {
    companion object {
        private fun themed(context: Context): Context =
            DynamicColors.wrapContextIfAvailable(ContextThemeWrapper(context, R.style.Theme_PhoneWhisper))

        /** A Material context whose circular progress indicator is the Expressive wavy one. */
        fun spinnerContext(context: Context): Context =
            ContextThemeWrapper(themed(context), R.style.ThemeOverlay_Budgie_WavySpinner)

        fun from(context: Context): OverlayColors {
            val themed = themed(context)
            fun c(attr: Int) = MaterialColors.getColor(themed, attr, 0xFF000000.toInt())
            return OverlayColors(
                button = c(androidx.appcompat.R.attr.colorPrimary), onButton = c(MR.attr.colorOnPrimary),
                busy = c(MR.attr.colorPrimaryContainer), onBusy = c(MR.attr.colorOnPrimaryContainer),
                spinner = c(androidx.appcompat.R.attr.colorPrimary),
                bubble = c(MR.attr.colorSurfaceInverse), onBubble = c(MR.attr.colorOnSurfaceInverse),
                chip = c(MR.attr.colorSecondaryContainer), onChip = c(MR.attr.colorOnSecondaryContainer),
            )
        }
    }
}
