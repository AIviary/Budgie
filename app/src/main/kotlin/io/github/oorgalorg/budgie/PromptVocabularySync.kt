package io.github.oorgalorg.budgie

import android.content.Context
import android.database.ContentObserver
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.util.Log
import androidx.annotation.MainThread
import androidx.annotation.WorkerThread
import androidx.core.content.edit
import io.github.oorgalorg.budgie.PromptVocabularyFile.SyncStep

/**
 * "Keep in sync": keeps the vocabulary and the cleanup prompts the same as the file in the picked
 * folder. The shared dictation owner runs it. It runs when the accessibility service is on, or
 * when keyboard voice typing is on, and stops only when both are off. Until the voice input
 * method is registered, that is the same as the accessibility service only. Without the switch
 * there is no thread and no watch. With it, the storage provider reports changes in the folder and
 * the prefs report changes here; nothing polls, and a check at each recording start catches a
 * report the provider missed. Every check does the same thing: compare both sides
 * ([PromptVocabularyFile.syncStep]) and take one step.
 */
@MainThread
internal class PromptVocabularySync(private val context: Context) {
    private val main = Handler(Looper.getMainLooper())
    private var watch: Watch? = null

    /** True while the folder watch thread runs. */
    val watching: Boolean get() = watch != null

    /** What stopped the last check, for the settings screen; null when it went through. */
    var problem: String? = null
        private set(value) {
            if (field == value) return
            field = value
            DictationRuntime.onSyncProblemChanged?.invoke()
        }

    /** Starts, moves or stops the watch to match the prefs. */
    fun update() {
        val folder = if (Prefs.of(context)[Prefs.PROMPT_FILE_SYNC]) SharedFolder.of(context) else null
        if (folder?.tree == watch?.folder?.tree) return
        stop()
        watch = folder?.let(::Watch)
    }

    /** A pref changed (null: all were cleared). */
    fun onPrefChanged(key: String?) {
        if (key == null || key in SWITCH_KEYS) update()
        if (key == null || key in LIST_KEYS) check()
    }

    /** Looks at both sides soon. The settings and each recording call it too, for a provider that missed a change. */
    fun check() {
        watch?.request()
    }

    fun stop() {
        watch?.close()
        watch = null
        problem = null
    }

    private inner class Watch(val folder: SharedFolder) {
        private val thread = HandlerThread("Budgie:prompt-sync").apply { start() }
        private val handler = Handler(thread.looper)
        private val runCheck = Runnable(::checkNow)
        private val observer = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean) = request()
        }
        @Volatile private var closed = false
        /** Worker thread only. Kept open: providers report changes only while someone has the list. */
        private var listing: SharedFolder.Listing? = null

        init {
            handler.post(runCheck)
        }

        /** Once per burst: a folder that keeps changing is read at most every [DELAY_MS]. */
        fun request() {
            if (!closed && !handler.hasCallbacks(runCheck)) handler.postDelayed(runCheck, DELAY_MS)
        }

        fun close() {
            closed = true
            handler.removeCallbacks(runCheck)
            handler.post {
                listing?.close()
                listing = null
            }
            thread.quitSafely()
        }

        @WorkerThread
        private fun checkNow() {
            if (closed) return
            val result = try {
                compare()
            } catch (e: SecurityException) {
                // The class only: the message can name the folder.
                Log.w(TAG, "Prompt sync has no access: ${e.javaClass.simpleName}")
                "Budgie can't open the folder any more. Pick it again."
            } catch (t: Throwable) {
                Log.w(TAG, "Prompt sync failed: ${t.javaClass.simpleName}")
                "The file in the folder can't be read or written."
            }
            onMain { problem = result }
        }

        /** Returns what is in the way, or null. */
        @WorkerThread
        private fun compare(): String? {
            // The new list is open before the old one closes, so the provider keeps watching.
            val current = folder.list(observer)
            listing?.close()
            listing = current
            // The list reports when it is complete.
            if (current.loading) return "The folder is still loading"
            val prefs = Prefs.of(context)
            val phone = PromptVocabularyFile.fromPhone(prefs)
                ?: return "The saved prompts on this phone can't be read in full. Open Cleanup first."
            val content = current.file?.let { SharedFolder.read(context.contentResolver, it) } ?: PromptVocabularyContent.Empty
            val file = when (content) {
                is PromptVocabularyContent.Lists -> content
                PromptVocabularyContent.Empty -> null
                // Perhaps from a newer Budgie, or half copied: it stays as it is.
                is PromptVocabularyContent.Unreadable -> return content.reason
            }
            when (val step = PromptVocabularyFile.syncStep(prefs[Prefs.PROMPT_FILE_SYNCED_HASH], phone, file)) {
                SyncStep.InSync -> remember(PromptVocabularyFile.hash(phone))
                SyncStep.Wait -> Unit
                is SyncStep.WriteFile -> {
                    if (closed) return null
                    folder.save(phone, current, step.history)
                    remember(PromptVocabularyFile.hash(phone))
                }
                is SyncStep.LoadFile -> storeUnlessChanged(phone, step.lists, seen = step.lists)
                is SyncStep.Merge -> storeUnlessChanged(phone, step.lists, seen = file?.lists ?: phone)
            }
            return null
        }

        private fun remember(hash: String) = onMain {
            val prefs = Prefs.of(context)
            if (prefs[Prefs.PROMPT_FILE_SYNCED_HASH] != hash) prefs.edit { put(Prefs.PROMPT_FILE_SYNCED_HASH, hash) }
        }

        /**
         * The screens edit the lists on the main thread, so they are replaced there too, and only
         * if they are still what was compared; otherwise the next check compares again.
         */
        private fun storeUnlessChanged(compared: PromptVocabularyLists, lists: PromptVocabularyLists, seen: PromptVocabularyLists) = onMain {
            val prefs = Prefs.of(context)
            if (PromptVocabularyFile.fromPhone(prefs) == compared) {
                PromptVocabularyFile.store(prefs, lists, syncedHash = PromptVocabularyFile.hash(seen))
            }
            // After a merge that added nothing no list pref changes, but the file still has to be written.
            request()
        }

        private fun onMain(action: () -> Unit) {
            main.post { if (!closed) action() }
        }
    }

    companion object {
        private const val TAG = "Budgie"
        private const val DELAY_MS = 1_500L
        private val LIST_KEYS = setOf(
            Prefs.VOCABULARY.key, Prefs.CUSTOM_CLEANUP_PROMPTS.key, Prefs.SELECTED_CLEANUP_PROMPT.key,
            Prefs.CLEANUP_EXTRA_INSTRUCTIONS.key,
            Prefs.SIMPLE_REWRITE_LEVEL.key, Prefs.SIMPLE_FIX_RECOGNITION.key, Prefs.SIMPLE_QUESTION_MARKS.key,
            Prefs.SIMPLE_DROP_RESTARTS.key, Prefs.SIMPLE_KEEP_CORRECTIONS.key, Prefs.SIMPLE_REMOVE_FILLERS.key,
            Prefs.SIMPLE_FORMAT_LISTS.key, Prefs.SIMPLE_SPOKEN_PUNCTUATION.key, Prefs.CLEANUP_TONE.key,
            Prefs.CLEANUP_TECHNICAL.key, Prefs.CLEANUP_CUSTOM_STYLE.key, Prefs.COMPACT_LENGTH.key,
        )
        private val SWITCH_KEYS = setOf(Prefs.PROMPT_FILE_FOLDER.key, Prefs.PROMPT_FILE_SYNC.key)
    }
}
