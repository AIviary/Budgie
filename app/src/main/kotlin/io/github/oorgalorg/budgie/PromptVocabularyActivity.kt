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
            return@registerForActivityResult toast(getString(R.string.this_folder_cant_be_used))
        }
        checkSync()
        refresh()
    }

    override fun buildScreen(savedInstanceState: Bundle?) {
        setScreen(getString(R.string.backup_and_sync)) {
            addView(note(
                getString(R.string.moves_your_vocabulary_your_cleanup)
            ))
            addView(sectionHeader(getString(R.string.file)))
            addView(reportAsButton(settingsRow(getString(R.string.export_file), getString(R.string.save_both_lists_to_a), icon = R.drawable.ic_sym_download) {
                launch { createFile.launch(PromptVocabularyFile.NAME) }
            }))
            addView(reportAsButton(settingsRow(getString(R.string.import_file), getString(R.string.add_a_files_lists_to), icon = R.drawable.ic_sym_edit_note) {
                // Many file managers report a .json file as something else.
                launch { openFile.launch(arrayOf("*/*")) }
            }))

            addView(sectionHeader(getString(R.string.folder)))
            val folderRow = reportAsButton(settingsRow(getString(R.string.folder), "", icon = R.drawable.ic_sym_link) {
                launch { pickFolder.launch(SharedFolder.of(this@PromptVocabularyActivity)?.tree) }
            })
            addView(folderRow)
            val sync = toggleRow(
                getString(R.string.keep_in_sync), "", R.drawable.ic_sym_dns,
                get = { prefs()[Prefs.PROMPT_FILE_SYNC] },
                set = { on -> prefs().edit { put(Prefs.PROMPT_FILE_SYNC, on) } },
            )
            addView(sync)
            val save = reportAsButton(settingsRow(getString(R.string.save_to_the_folder), getString(R.string.replaces_the_file_there), icon = R.drawable.ic_sym_download) {
                val folder = SharedFolder.of(this@PromptVocabularyActivity) ?: return@settingsRow
                export({ folder.save(it) }, ::checkSync)
            })
            addView(save)
            val load = reportAsButton(settingsRow(getString(R.string.load_from_the_folder), getString(R.string.add_its_lists_to_yours), icon = R.drawable.ic_sym_edit_note) {
                val folder = SharedFolder.of(this@PromptVocabularyActivity) ?: return@settingsRow
                import(folder.tree)
            })
            addView(load)
            val forget = reportAsButton(settingsRow(getString(R.string.forget_the_folder), getString(R.string.the_file_stays_where_it), icon = R.drawable.ic_sym_close) {
                SharedFolder.pick(this@PromptVocabularyActivity, null)
                refresh()
            })
            addView(forget)
            addView(note(
                getString(R.string.pick_a_folder_that_something)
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
        val running = sync?.watching == true
        return when {
            !on -> getString(R.string.edits_here_go_to_the)
            // Until the voice input method is registered, this is the accessibility service.
            !running -> getString(R.string.waiting_budgies_accessibility_service_is)
            else -> sync.problem?.let(::text) ?: getString(R.string.on)
        }
    }

    private fun showFolderName(folder: SharedFolder?, into: TextView) {
        into.text = if (folder == null) getString(R.string.pick_a_folder_for_the) else SharedFolder.nameOf(DocumentsContract.getTreeDocumentId(folder.tree)) ?: getString(R.string.the_picked_folder)
    }

    /** A phone without a file picker app has nothing that opens. */
    private fun launch(open: () -> Unit) = try {
        open()
    } catch (_: ActivityNotFoundException) {
        toast(getString(R.string.this_phone_has_no_file))
    }

    private fun export(write: (PromptVocabularyLists) -> Unit, saved: () -> Unit = {}) {
        val lists = PromptVocabularyFile.fromPhone(prefs())
            ?: return toast(getString(R.string.the_saved_prompts_cant_be))
        inBackground({ write(lists) }) { done ->
            toast(if (done != null) getString(R.string.saved) else getString(R.string.the_file_couldnt_be_saved))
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
                null -> toast(getString(R.string.the_file_couldnt_be_read))
                PromptVocabularyContent.Empty -> toast(if (folder != null) getString(R.string.the_folder_has_no_file) else getString(R.string.this_file_is_empty))
                is PromptVocabularyContent.Unreadable -> toast(text(content.reason))
                is PromptVocabularyContent.Lists -> askHow(content.lists, source)
            }
        }
    }

    private fun askHow(lists: PromptVocabularyLists, source: Uri) {
        showDialog(MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.import_file))
            .setMessage(
                listOf(PromptVocabularyFile.describe(lists), UiText(R.string.merge_or_replace)).joined("\n\n").let(::text)
            )
            .setPositiveButton(getString(R.string.merge)) { _, _ ->
                // The phone's lists as they are now, not as they were when the file was read.
                val phone = PromptVocabularyFile.fromPhone(prefs())
                    ?: return@setPositiveButton toast(getString(R.string.the_saved_prompts_cant_be))
                finishImport(PromptVocabularyFile.merge(phone, lists), getString(R.string.merged))
            }
            .setNeutralButton(getString(R.string.replace)) { _, _ -> confirmReplace(lists) }
            .setNegativeButton(getString(R.string.cancel), null)
            .create(), DialogTags.IMPORT, bundleOf(DialogTags.ARG_URI to source.toString()))
    }

    private fun confirmReplace(lists: PromptVocabularyLists) {
        showDialog(MaterialAlertDialogBuilder(this)
            .setTitle(getString(R.string.replace_your_lists))
            .setMessage(getString(R.string.your_vocabulary_your_saved_prompts))
            .setPositiveButton(getString(R.string.replace)) { _, _ -> finishImport(lists, getString(R.string.replaced)) }
            .setNegativeButton(getString(R.string.cancel), null)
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
