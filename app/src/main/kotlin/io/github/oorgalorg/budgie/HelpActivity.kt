package io.github.oorgalorg.budgie

import android.content.ActivityNotFoundException
import android.content.Intent
import android.os.Bundle
import android.widget.TextView
import androidx.core.net.toUri
import com.google.android.material.R as MR

/** "Help and about": the setup assistant again, updates, and the project page. */
internal class HelpActivity : SettingsScreen() {

    override fun buildScreen(savedInstanceState: Bundle?) {
        val installed = UpdateCheck.installed(this)
        setScreen("Help and about") {
            addView(reportAsButton(navRow(
                "Run setup again", "Walk through the setup assistant", SetupWizardActivity::class.java, R.drawable.ic_sym_rocket_launch,
            )))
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
            addView(reportAsButton(settingsRow(
                "About", "Budgie ${installed.versionName} · started from Phone Whisper and evilknivel's fork",
                icon = R.drawable.ic_sym_info,
            ) { openUrl(REPO_URL) }))
        }
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, url.toUri()))
        } catch (_: ActivityNotFoundException) {
            toast("No browser installed")
        }
    }

    private companion object {
        const val REPO_URL = "https://github.com/Oorgalorg/Budgie"
    }
}
