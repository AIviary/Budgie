package io.github.oorgalorg.budgie

import android.content.ActivityNotFoundException
import android.net.Uri
import android.os.Bundle
import android.provider.DocumentsContract
import android.util.Log
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.edit
import androidx.core.os.bundleOf
import androidx.core.view.isVisible
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import kotlin.concurrent.thread

/**
 * "Backup and sync", reached from the main screen, Vocabulary and Cleanup: both lists in one
 * file ([PromptVocabularyFile]), by hand or kept in sync through a folder ([PromptVocabularySync]).
 */
internal class PromptVocabularyActivity : SettingsScreen() {

    private val createFile = registerForActivityResult(ActivityResultContracts.CreateDocument(PromptVocabularyFile.MIME_TYPE)) { uri ->
        if (uri != null) export({ SharedFolder.write(contentResolver, uri, it) })
    }
    private val openFile = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) import(uri)
    }
    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@registerForActivityResult
        try {
            SharedFolder.pick(this, uri)
        } catch (e: SecurityException) {
            Log.w("Budgie", "No lasting access to the picked folder: ${e.javaClass.simpleName}")
            return@registerForActivityResult toast("This folder can't be used. Pick another one.")
        }
        checkSync()
        refresh()
    }

    override fun buildScreen(savedInstanceState: Bundle?) {
        setScreen("Backup and sync") {
            addView(note(
                "Moves your vocabulary, your cleanup prompts, and your cleanup style to another phone, in one file. It holds no API " +
                    "keys. The file includes extra instructions. Android's backup already includes both lists, extra instructions, and the cleanup style."
            ))
            addView(sectionHeader("File"))
            addView(reportAsButton(settingsRow("Export", "Save both lists to a file", icon = R.drawable.ic_sym_download) {
                launch { createFile.launch(PromptVocabularyFile.NAME) }
            }))
            addView(reportAsButton(settingsRow("Import", "Add a file's lists to yours, or replace yours", icon = R.drawable.ic_sym_edit_note) {
                // Many file managers report a .json file as something else.
                launch { openFile.launch(arrayOf("*/*")) }
            }))

            addView(sectionHeader("Folder"))
            val folderRow = reportAsButton(settingsRow("Folder", "", icon = R.drawable.ic_sym_link) {
                launch { pickFolder.launch(SharedFolder.of(this@PromptVocabularyActivity)?.tree) }
            })
            addView(folderRow)
            val sync = toggleRow(
                "Keep in sync", "", R.drawable.ic_sym_dns,
                get = { prefs()[Prefs.PROMPT_FILE_SYNC] },
                set = { on -> prefs().edit { put(Prefs.PROMPT_FILE_SYNC, on) } },
            )
            addView(sync)
            val save = reportAsButton(settingsRow("Save to the folder", "Replaces the file there", icon = R.drawable.ic_sym_download) {
                val folder = SharedFolder.of(this@PromptVocabularyActivity) ?: return@settingsRow
                export({ folder.save(it) }, ::checkSync)
            })
            addView(save)
            val load = reportAsButton(settingsRow("Load from the folder", "Add its lists to yours, or replace yours", icon = R.drawable.ic_sym_edit_note) {
                val folder = SharedFolder.of(this@PromptVocabularyActivity) ?: return@settingsRow
                import(folder.tree)
            })
            addView(load)
            val forget = reportAsButton(settingsRow("Forget the folder", "The file stays where it is", icon = R.drawable.ic_sym_close) {
                SharedFolder.pick(this@PromptVocabularyActivity, null)
                refresh()
            })
            addView(forget)
            addView(note(
                "Pick a folder that something else copies between your phones, such as Syncthing. While it is " +
                    "kept in sync, an edit on one phone reaches the other; if both changed, the lists are " +
                    "merged. It runs only while Budgie's accessibility service is on."
            ))

            savedInstanceState?.getString(DialogTags.ARG_URI)?.let { import(Uri.parse(it)) }

            val folderName = folderRow.subtitle().also { it.isVisible = true }
            val syncState = sync.subtitle().also { it.isVisible = true }
            onRefresh {
                val folder = SharedFolder.of(this@PromptVocabularyActivity)
                val syncing = prefs()[Prefs.PROMPT_FILE_SYNC]
                showFolderName(folder, folderName)
                syncState.text = syncStatus(syncing)
                sync.isVisible = folder != null
                forget.isVisible = folder != null
                // Kept in sync, both would only repeat what happens anyway.
                load.isVisible = folder != null && !syncing
                // Shown for a problem too: saving over a damaged file repairs it.
                save.isVisible = folder != null && (!syncing || DictationRuntime.promptSync?.problem != null)
            }
        }
    }

    /** The import whose file is being read; a rotation meanwhile starts it again. */
    private var importing: Uri? = null

    override fun onSaveInstanceState(state: Bundle) {
        super.onSaveInstanceState(state)
        importing?.let { state.putString(DialogTags.ARG_URI, it.toString()) }
    }

    override fun onResume() {
        super.onResume()
        DictationRuntime.onSyncProblemChanged = ::refresh
        checkSync()
    }

    override fun onPause() {
        DictationRuntime.onSyncProblemChanged = null
        super.onPause()
    }

    private fun checkSync() {
        DictationRuntime.promptSync?.check()
    }

    private fun syncStatus(on: Boolean): String {
        val sync = DictationRuntime.promptSync
        val running = DictationRuntime.owner != null
        return when {
            !on -> "Edits here go to the file in the folder, and its edits come here"
            // Until the voice input method is registered, this is the accessibility service.
            !running -> "Waiting: Budgie's accessibility service is off"
            else -> sync?.problem ?: "On"
        }
    }

    private fun showFolderName(folder: SharedFolder?, into: TextView) {
        into.text = if (folder == null) "Pick a folder for the file" else SharedFolder.nameOf(DocumentsContract.getTreeDocumentId(folder.tree))
    }

    /** A phone without a file picker app has nothing that opens. */
    private fun launch(open: () -> Unit) = try {
        open()
    } catch (_: ActivityNotFoundException) {
        toast("This phone has no file picker")
    }

    private fun export(write: (PromptVocabularyLists) -> Unit, saved: () -> Unit = {}) {
        val lists = PromptVocabularyFile.fromPhone(prefs())
            ?: return toast("The saved prompts can't be read in full. Open Cleanup first.")
        inBackground({ write(lists) }) { done ->
            toast(if (done != null) "Saved" else "The file couldn't be saved")
            if (done != null) saved()
        }
    }

    /** [source]: a file, or the picked folder. */
    private fun import(source: Uri) {
        val folder = SharedFolder.of(this)?.takeIf { it.tree == source }
        importing = source
        inBackground({ folder?.load() ?: SharedFolder.read(contentResolver, source) }) { content ->
            importing = null
            when (content) {
                null -> toast("The file couldn't be read")
                PromptVocabularyContent.Empty -> toast(if (folder != null) "The folder has no file yet" else "This file is empty")
                is PromptVocabularyContent.Unreadable -> toast(content.reason)
                is PromptVocabularyContent.Lists -> askHow(content.lists, source)
            }
        }
    }

    private fun askHow(lists: PromptVocabularyLists, source: Uri) {
        showDialog(MaterialAlertDialogBuilder(this)
            .setTitle("Import")
            .setMessage(
                PromptVocabularyFile.describe(lists) +
                    "\n\nMerge keeps your lists and adds what is new. A prompt that differs is added as a second one. Replace deletes your lists and takes the file's."
            )
            .setPositiveButton("Merge") { _, _ ->
                // The phone's lists as they are now, not as they were when the file was read.
                val phone = PromptVocabularyFile.fromPhone(prefs())
                    ?: return@setPositiveButton toast("The saved prompts can't be read in full. Open Cleanup first.")
                finishImport(PromptVocabularyFile.merge(phone, lists), "Merged")
            }
            .setNeutralButton("Replace") { _, _ -> confirmReplace(lists) }
            .setNegativeButton("Cancel", null)
            .create(), DialogTags.IMPORT, bundleOf(DialogTags.ARG_URI to source.toString()))
    }

    private fun confirmReplace(lists: PromptVocabularyLists) {
        showDialog(MaterialAlertDialogBuilder(this)
            .setTitle("Replace your lists?")
            .setMessage("Your vocabulary, your saved prompts, your extra instructions, and your cleanup style on this phone are deleted.")
            .setPositiveButton("Replace") { _, _ -> finishImport(lists, "Replaced") }
            .setNegativeButton("Cancel", null)
            .create())
    }

    private fun finishImport(lists: PromptVocabularyLists, message: String) {
        PromptVocabularyFile.store(prefs(), lists)
        toast(message)
    }

    /** The file is read again: it can be too large for the saved state. */
    override fun reopenDialog(tag: String, args: Bundle) {
        if (tag == DialogTags.IMPORT) import(Uri.parse(args.getString(DialogTags.ARG_URI) ?: return))
        else super.reopenDialog(tag, args)
    }

    /** Files belong to other apps, which may answer slowly: never on the main thread. Null: it failed. */
    private fun <T : Any> inBackground(work: () -> T, done: (T?) -> Unit) {
        thread(name = "Budgie:prompt-file") {
            val result = try {
                work()
            } catch (e: Exception) {
                Log.w("Budgie", "Prompts and vocabulary file: ${e.javaClass.simpleName}")
                null
            }
            runOnUiThread { if (!isDestroyed) done(result) }
        }
    }
}
