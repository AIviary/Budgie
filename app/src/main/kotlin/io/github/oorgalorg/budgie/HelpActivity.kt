package io.github.oorgalorg.budgie

import android.os.Bundle
import android.widget.TextView
import com.google.android.material.R as MR

/** "Help and about": the setup assistant again, updates, the privacy policy, a problem report, and the project page. */
internal class HelpActivity : SettingsScreen() {

    override fun buildScreen(savedInstanceState: Bundle?) {
        val installed = UpdateCheck.installed(this)
        setScreen(getString(R.string.help_and_about)) {
            addView(reportAsButton(navRow(
                getString(R.string.run_setup_again), getString(R.string.walk_through_the_setup_assistant), SetupWizardActivity::class.java, R.drawable.ic_sym_rocket_launch,
            )))
            if (Store.PLAY) {
                addView(reportAsButton(settingsRow(
                    getString(R.string.updates), getString(R.string.opens_budgie_in_the_play), icon = R.drawable.ic_sym_download,
                ) { openUrl(PLAY_URL) }))
            } else {
                val updates = reportAsButton(valueRow(
                    getString(R.string.updates), R.drawable.ic_sym_download, { text(UpdateCheck.rowSubtitle(UpdateCheck.currentOffer(prefs(), installed))) },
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
                    getString(R.string.include_beta_releases), getString(R.string.also_offer_github_pre_releases), Prefs.INCLUDE_BETA_RELEASES, R.drawable.ic_sym_download,
                ))
            }
            addView(reportAsButton(settingsRow(
                getString(R.string.privacy_policy), getString(R.string.what_budgie_keeps_on_your), icon = R.drawable.ic_sym_lock,
            ) { openUrl(PRIVACY_URL) }))
            addView(reportAsButton(settingsRow(
                getString(R.string.report_a_problem), getString(R.string.open_the_github_issues_page), icon = R.drawable.ic_sym_edit_note,
            ) { openUrl(REPORT_URL) }))
            addView(reportAsButton(settingsRow(
                getString(R.string.about), getString(R.string.about_budgie, installed.versionName),
                icon = R.drawable.ic_sym_info,
            ) { openUrl(REPO_URL) }))
        }
    }

    internal companion object {
        const val REPO_URL = "https://github.com/AIviary/Budgie"
        const val PRIVACY_URL = "https://aiviary.github.io/Budgie/PRIVACY.html"
        const val REPORT_URL = "$REPO_URL/issues"
        const val PLAY_URL = "https://play.google.com/store/apps/details?id=io.github.oorgalorg.budgie"
    }
}
