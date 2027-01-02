package io.github.oorgalorg.budgie

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast
import java.io.File
import java.util.concurrent.ExecutorService
import java.util.concurrent.Executors
import kotlin.concurrent.thread

/** Saves dictations into the app's private files, which no backup includes. */
internal class LabArchive(private val context: Context) : DictationArchive {
    private val files = files(context)

    /** The text is taken now: a retry may change [record] before the worker gets to it. */
    override fun save(record: DictationRecord) {
        val id = record.id
        val json = record.toJson()
        val pcm = record.pcm
        inBackground { files.save(id, json, pcm) }
    }

    override fun delete(id: String) = inBackground { files.delete(id) }

    private fun inBackground(work: () -> Unit) = worker.execute {
        try {
            work()
        } catch (e: Exception) {
            // Only the kind: a message could hold dictated text.
            Log.e("Budgie", "Saving a dictation failed: ${e.javaClass.simpleName}")
            Handler(Looper.getMainLooper()).post {
                Toast.makeText(context, R.string.lab_save_failed, Toast.LENGTH_LONG).show()
            }
        }
    }

    companion object {
        /** Runs every access to the files, in order. */
        val worker: ExecutorService = Executors.newSingleThreadExecutor { task ->
            thread(start = false, isDaemon = true, name = "Budgie:lab") { task.run() }
        }

        fun files(context: Context) = DictationFiles(File(context.filesDir, "dictations"))
    }
}
