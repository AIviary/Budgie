package io.github.oorgalorg.budgie

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.edit
import androidx.core.view.isVisible
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/** "Speech to text": on the phone or in the cloud, the spoken language, and the model for each. */
internal class SpeechSettingsActivity : StatusScreen() {

    override val modelRows = ModelRowBinder(
        this, RowStyle.LIST, isDeleting = { it.archive in Deletes.running }, confirmDelete = { confirmDelete(it) },
    )

    override fun buildScreen(savedInstanceState: Bundle?) {
        setScreen(getString(R.string.speech_to_text)) {
            addView(toggleRow(
                getString(R.string.use_cloud_transcription), getString(R.string.off_your_speech_stays_on),
                R.drawable.ic_sym_cloud, get = { !prefs()[Prefs.USE_LOCAL] },
            ) { cloud -> prefs().edit { put(Prefs.USE_LOCAL, !cloud) } })
            addView(choiceRow(getString(R.string.your_language), spokenLanguages(), R.drawable.ic_sym_language, Prefs.LANGUAGE))
            addView(note(getString(R.string.your_language_note)))

            val cloudOnly = vertical(0)
            cloudOnly.addView(sectionHeader(getString(R.string.setup_mode_cloud)))
            cloudOnly.addView(providerRow(CloudTask.TRANSCRIPTION, getString(R.string.service)))
            cloudOnly.addView(modelRow(CloudTask.TRANSCRIPTION, getString(R.string.transcription_model)))
            cloudOnly.addView(reportAsButton(navRow(getString(R.string.ai_services), ApiKeysActivity::class.java, R.drawable.ic_sym_key) { text(servicesSummary(prefs())) }))
            addView(cloudOnly)

            val localOnly = vertical(0)
            localOnly.addView(sectionHeader(getString(R.string.models_on_this_phone)))
            for (model in MODEL_CATALOG) localOnly.addView(modelRowView(modelRows, model))
            addView(localOnly)
            onRefresh {
                val local = prefs()[Prefs.USE_LOCAL]
                cloudOnly.isVisible = !local
                localOnly.isVisible = local
            }
        }
        // On every creation, a rotation too: a prune cut short would leave paused rows unshown.
        modelRows.pruneThenRefresh()
    }

    override fun onResume() {
        ensureModelSelected()
        Deletes.onEnded = deleteEnded
        super.onResume()
    }

    override fun onPause() {
        if (Deletes.onEnded === deleteEnded) Deletes.onEnded = null
        super.onPause()
    }

    private fun confirmDelete(model: Model) {
        val question = MaterialAlertDialogBuilder(this).apply {
            setTitle(getString(R.string.delete_question, model.name))
            setMessage(getString(R.string.frees_about_mb_you_can, model.sizeMb))
            setPositiveButton(getString(R.string.delete)) { _, _ -> deleteModel(model) }
            setNegativeButton(getString(R.string.cancel)) { _, _ -> }
        }
        showDialog(question.create())
    }

    /**
     * Deletes off the main thread, where the checks that read the disk run too. Back on it, the
     * selection moves off a deleted model even when the screen closed meanwhile: the service
     * must not keep a deleted model selected.
     */
    private fun deleteModel(model: Model) {
        if (!Deletes.running.add(model.archive)) return
        refresh()
        val app = applicationContext
        Thread({
            val outcome = try {
                val removed = ModelDownloader.delete(app, model)
                DeleteOutcome(removed, ModelDownloader.isInstalled(app, model), LocalTranscriber.availableModels(app))
            } catch (t: Throwable) {
                // Uncaught on this thread it would end the process.
                Log.w(TAG, "Deleting ${model.archive} failed", t)
                null
            }
            Deletes.main.post { Deletes.ended(app, model, outcome) }
        }, "Budgie:delete").start()
    }

    /** The resumed screen's hand-off for [Deletes.ended]. */
    private val deleteEnded: (Model, Boolean) -> Unit = { model, removed ->
        if (!removed) toast(getString(R.string.couldnt_delete, model.name))
        refresh()
    }

    /** [stillInstalled] and [installed] are read on the delete thread. */
    private class DeleteOutcome(val removed: Boolean, val stillInstalled: Boolean, val installed: List<String>)

    /**
     * Deletes outlive the screen that started them (a rotation, a closed screen): the set of
     * running ones is process-wide, so a new screen keeps their rows' taps off, and whichever
     * screen is resumed when one ends refreshes. Main thread only.
     */
    private object Deletes {
        val running = HashSet<String>()
        val main = Handler(Looper.getMainLooper())

        /** Set by the resumed screen, cleared when it pauses. */
        var onEnded: ((Model, Boolean) -> Unit)? = null

        fun ended(app: Context, model: Model, outcome: DeleteOutcome?) {
            running.remove(model.archive)
            val prefs = Prefs.of(app)
            // A failed delete leaves the model installed, and selected.
            if (outcome != null && !outcome.stillInstalled && prefs[Prefs.MODEL_NAME] == model.archive) {
                val next = modelToSelect("", outcome.installed, ModelDownloader.activeDownloads().keys, MODEL_CATALOG.map { it.archive })
                // One edit, so the service reacts once.
                prefs.edit { if (next == null) remove(Prefs.MODEL_NAME) else put(Prefs.MODEL_NAME, next) }
            }
            onEnded?.invoke(model, outcome?.removed == true)
        }
    }

    private companion object {
        const val TAG = "Budgie"
    }
}
