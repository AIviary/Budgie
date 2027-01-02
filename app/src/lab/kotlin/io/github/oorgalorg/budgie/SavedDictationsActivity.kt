package io.github.oorgalorg.budgie

import android.content.ActivityNotFoundException
import android.net.Uri
import android.os.Bundle
import android.text.format.Formatter
import android.util.Log
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.view.isVisible
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import java.io.IOException
import java.time.LocalDate

/** Budgie Lab's saved dictations: how many, export, and delete all. */
internal class SavedDictationsActivity : SettingsScreen() {

    private val files by lazy { LabArchive.files(this) }
    private lateinit var summary: TextView

    private val createZip = registerForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) export(uri)
    }

    override fun buildScreen(savedInstanceState: Bundle?) {
        setScreen(getString(R.string.lab_saved_dictations)) {
            addView(note(getString(R.string.lab_note)))
            val count = settingsRow(getString(R.string.lab_saved_dictations), getString(R.string.lab_reading), icon = R.drawable.ic_sym_mic)
            summary = count.subtitle().also { it.isVisible = true }
            addView(count)
            addView(reportAsButton(settingsRow(getString(R.string.lab_export), getString(R.string.lab_export_detail), icon = R.drawable.ic_sym_download) {
                try {
                    createZip.launch("budgie-lab-${LocalDate.now()}.zip")
                } catch (_: ActivityNotFoundException) {
                    toast(getString(R.string.this_phone_has_no_file))
                }
            }))
            addView(reportAsButton(settingsRow(getString(R.string.lab_delete_all), getString(R.string.lab_delete_detail), icon = R.drawable.ic_sym_close) {
                confirmDelete()
            }))
            onRefresh(::showSummary)
        }
    }

    private fun showSummary() = inBackground({ files.summary() }) { now ->
        if (now != null) summary.text = resources.getQuantityString(
            R.plurals.lab_summary, now.count, now.count, Formatter.formatShortFileSize(this, now.bytes),
        )
    }

    private fun export(to: Uri) {
        toast(getString(R.string.lab_exporting))
        val resolver = applicationContext.contentResolver
        inBackground({
            val out = resolver.openOutputStream(to, "wt") ?: throw IOException("The file can't be written")
            out.use(files::export)
        }) { done ->
            toast(getString(if (done != null) R.string.lab_exported else R.string.lab_export_failed))
        }
    }

    private fun confirmDelete() {
        showDialog(MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.lab_delete_question))
            .setMessage(getString(R.string.lab_delete_warning))
            .setPositiveButton(getString(R.string.lab_delete_all)) { _, _ ->
                inBackground({ files.clear() }) { done ->
                    if (done == null) toast(getString(R.string.lab_delete_failed))
                    showSummary()
                }
            }
            .setNegativeButton(getString(R.string.cancel), null)
            .create())
    }

    /** In turn with the saves. [done] gets null when [work] failed. */
    private fun <T : Any> inBackground(work: () -> T, done: (T?) -> Unit) {
        LabArchive.worker.execute {
            val result = try {
                work()
            } catch (e: Exception) {
                Log.w("Budgie", "Saved dictations: ${e.javaClass.simpleName}")
                null
            }
            runOnUiThread { if (!isDestroyed) done(result) }
        }
    }
}
