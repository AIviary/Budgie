package io.github.oorgalorg.budgie

import android.os.Bundle
import android.widget.TextView
import com.google.android.material.R as MR

/** "Help and about": the setup assistant again, updates, the privacy policy, a problem report, and the project page. */
internal class HelpActivity : SettingsScreen() {

    override fun buildScreen(savedInstanceState: Bundle?) {
        val installed = UpdateCheck.installed(this)
        setScreen("Help and about") {
            addView(reportAsButton(navRow(
                "Run setup again", "Walk through the setup assistant", SetupWizardActivity::class.java, R.drawable.ic_sym_rocket_launch,
            )))
            if (Store.PLAY) {
                addView(reportAsButton(settingsRow(
                    "Updates", "Opens Budgie in the Play Store", icon = R.drawable.ic_sym_download,
                ) { openUrl(PLAY_URL) }))
            } else {
                val updates = reportAsButton(valueRow(
                    "Updates", R.drawable.ic_sym_download, { UpdateCheck.rowSubtitle(UpdateCheck.currentOffer(prefs(), installed)) },
                ) { openUrl(UpdateCheck.openUrl(UpdateCheck.currentOffer(prefs(), installed))) })
                val title = updates.textColumn().getChildAt(0) as TextView
                onRefresh {
                    val offered = UpdateCheck.currentOffer(prefs(), installed) != null
                    val highlight = androidx.appcompat.R.attr.colorPrimary
                    title.setTextColor(attrColor(if (offered) highlight else MR.attr.colorOnSurface))
                    updates.subtitle().setTextColor(attrColor(if (offered) highlight else MR.attr.colorOnSurfaceVariant))
                }
                addView(updates)
                addView(switchRow(
                    "Include beta releases", "Also offer GitHub pre-releases", Prefs.INCLUDE_BETA_RELEASES, R.drawable.ic_sym_download,
                ))
            }
            addView(reportAsButton(settingsRow(
                "Privacy policy", "What Budgie keeps on your phone and what it sends", icon = R.drawable.ic_sym_lock,
            ) { openUrl(PRIVACY_URL) }))
            addView(reportAsButton(settingsRow(
                "Report a problem", "Tell us about wrong or harmful AI cleanup output", icon = R.drawable.ic_sym_edit_note,
            ) { openUrl(REPORT_URL) }))
            addView(reportAsButton(settingsRow(
                "About", "Budgie ${installed.versionName} · started from Phone Whisper and evilknivel's fork",
                icon = R.drawable.ic_sym_info,
            ) { openUrl(REPO_URL) }))
        }
    }

    internal companion object {
        const val REPO_URL = "https://github.com/AIviary/Budgie"
        const val PRIVACY_URL = "https://aiviary.github.io/Budgie/PRIVACY.html"
        const val REPORT_URL = "$REPO_URL/issues/new?template=ai_output.md"
        const val PLAY_URL = "https://play.google.com/store/apps/details?id=io.github.oorgalorg.budgie"
    }
}
