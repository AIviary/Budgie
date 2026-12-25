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
        setScreen("Speech to text") {
            addView(toggleRow(
                "Use cloud transcription", "Off: your speech stays on this phone. On: your recording goes to the service you pick.",
                R.drawable.ic_sym_cloud, get = { !prefs()[Prefs.USE_LOCAL] },
            ) { cloud -> prefs().edit { put(Prefs.USE_LOCAL, !cloud) } })
            addView(choiceRow("Your language", Prefs.LANGUAGES, R.drawable.ic_sym_language, Prefs.LANGUAGE))
            addView(note(LANGUAGE_NOTE))

            val cloudOnly = vertical(0)
            cloudOnly.addView(sectionHeader("In the cloud"))
            cloudOnly.addView(providerRow(CloudTask.TRANSCRIPTION, "Service"))
            cloudOnly.addView(modelRow(CloudTask.TRANSCRIPTION, "Transcription model"))
            cloudOnly.addView(reportAsButton(navRow("AI services", ApiKeysActivity::class.java, R.drawable.ic_sym_key) { servicesSummary(prefs()) }))
            addView(cloudOnly)

            val localOnly = vertical(0)
            localOnly.addView(sectionHeader("Models on this phone"))
            for (model in MODEL_CATALOG) localOnly.addView(modelRowView(modelRows, model))
            localOnly.addView(note("Parakeet 110M and Moonshine understand English only."))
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
            setTitle("Delete ${model.name}?")
            setMessage("Frees about ${model.sizeMb} MB. You can download it again later.")
            setPositiveButton("Delete") { _, _ -> deleteModel(model) }
            setNegativeButton("Cancel") { _, _ -> }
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
        if (!removed) toast("Couldn't delete ${model.name}")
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
        const val LANGUAGE_NOTE = "The language you speak. Used by Whisper and cloud transcription, and as the source when translating. Set it if short dictations come out in the wrong language. Parakeet always detects the language itself."
    }
}
