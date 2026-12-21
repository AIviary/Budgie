package io.github.oorgalorg.budgie

import android.widget.LinearLayout
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Export and Import rows shared by Vocabulary and Cleanup prompts.
 * Manual import asks Merge or Replace. Replace warns before it overwrites.
 */
class PromptVocabularyActions(
    private val activity: SettingsScreen,
    private val onListsChanged: () -> Unit,
) {
    private fun toast(msg: String) = activity.toastPublic(msg)
    private fun showDialog(dialog: androidx.appcompat.app.AlertDialog) = activity.showDialogPublic(dialog)

    private val createFile = activity.registerForActivityResult(
        ActivityResultContracts.CreateDocument(PromptVocabularyFile.MIME_TYPE),
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val bytes = PromptVocabularySync.exportBytes(activity.prefsPublic())
        if (bytes == null) {
            toast("Open Cleanup prompts first. The saved prompt list cannot be read in full.")
            return@registerForActivityResult
        }
        if (!PromptVocabularySync.writeUri(activity.contentResolver, uri, bytes)) {
            toast("Could not write the file.")
            return@registerForActivityResult
        }
        PromptVocabularySync.afterExport(activity.prefsPublic(), bytes)
        toast("Exported prompts and vocabulary.")
    }

    private val openFile = activity.registerForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val bytes = PromptVocabularySync.readUri(activity.contentResolver, uri)
        if (bytes == null) {
            toast("Could not read the file.")
            return@registerForActivityResult
        }
        when (val parsed = PromptVocabularyFile.parseBytes(bytes)) {
            is PromptVocabularyParse.Reject -> toast(parsed.reason)
            is PromptVocabularyParse.Ok -> askMergeOrReplace(parsed.payload, bytes)
        }
    }

    fun addRows(page: LinearLayout) {
        val folderSet = PromptVocabularySync.folderUri(activity.prefsPublic()) != null
        page.addView(activity.sectionHeaderPublic("File"))
        page.addView(
            activity.settingsRowPublic(
                "Export prompts and vocabulary",
                if (folderSet) "Write ${PromptVocabularyFile.FILE_NAME} into the remembered folder."
                else "Save one JSON file. API keys and other settings stay out.",
                icon = R.drawable.ic_sym_download,
            ) { startExport() },
        )
        if (folderSet) {
            page.addView(
                activity.settingsRowPublic(
                    "Save a copy",
                    "Pick a folder and a file name.",
                    icon = R.drawable.ic_sym_download,
                ) { startCreateDocument() },
            )
        }
        page.addView(
            activity.settingsRowPublic(
                "Import prompts and vocabulary",
                if (folderSet) "Read ${PromptVocabularyFile.FILE_NAME} from the remembered folder, then choose Merge or Replace."
                else "Open a JSON file, then choose Merge or Replace.",
                icon = R.drawable.ic_sym_edit_note,
            ) { startImport() },
        )
        page.addView(
            activity.settingsRowPublic(
                "Import from a file",
                "Open a JSON file, including a Syncthing conflict copy.",
                icon = R.drawable.ic_sym_edit_note,
            ) { openFile.launch(arrayOf(PromptVocabularyFile.MIME_TYPE, "text/plain", "*/*")) },
        )
        page.addView(
            activity.navRowPublic(
                "Folder",
                folderSubtitle(),
                PromptVocabularyFolderActivity::class.java,
                R.drawable.ic_sym_link,
            ),
        )
        page.addView(
            activity.notePublic(
                "The file holds vocabulary, custom prompts, and the selected prompt. " +
                    "It does not hold API keys or other settings. Treat the file as private as those lists."
            ),
        )
    }

    private fun folderSubtitle(): String {
        val prefs = activity.prefsPublic()
        return when {
            PromptVocabularySync.folderUri(prefs) == null ->
                "Remember a folder. Automatic sync stays off until you turn it on."
            PromptVocabularySync.folderSyncOn(prefs) ->
                "Automatic sync is on. A new file replaces the lists on this phone."
            else ->
                "Folder remembered. Automatic sync is off. Export and Import use that folder by hand."
        }
    }

    private fun startExport() {
        if (PromptVocabularyFile.snapshot(activity.prefsPublic()) == null) {
            toast("Open Cleanup prompts first. The saved prompt list cannot be read in full.")
            return
        }
        if (PromptVocabularySync.folderUri(activity.prefsPublic()) != null) {
            val error = PromptVocabularySync.exportToRememberedFolder(activity)
            toast(error ?: "Exported prompts and vocabulary.")
            return
        }
        startCreateDocument()
    }

    private fun startCreateDocument() {
        if (PromptVocabularyFile.snapshot(activity.prefsPublic()) == null) {
            toast("Open Cleanup prompts first. The saved prompt list cannot be read in full.")
            return
        }
        createFile.launch(PromptVocabularyFile.FILE_NAME)
    }

    private fun startImport() {
        if (PromptVocabularySync.folderUri(activity.prefsPublic()) != null) {
            val bytes = PromptVocabularySync.readRememberedFile(activity)
            if (bytes == null) {
                toast("That folder has no ${PromptVocabularyFile.FILE_NAME} file.")
                return
            }
            when (val parsed = PromptVocabularyFile.parseBytes(bytes)) {
                is PromptVocabularyParse.Reject -> toast(parsed.reason)
                is PromptVocabularyParse.Ok -> askMergeOrReplace(parsed.payload, bytes)
            }
            return
        }
        openFile.launch(arrayOf(PromptVocabularyFile.MIME_TYPE, "text/plain", "*/*"))
    }

    private fun askMergeOrReplace(payload: PromptVocabularyPayload, bytes: ByteArray) {
        val words = PromptVocabularyFile.vocabularyWordCount(payload.vocabulary)
        val prompts = payload.prompts.size
        val selected = PromptVocabularyFile.selectedName(payload)
        val wordWord = if (words == 1) "word" else "words"
        val promptWord = if (prompts == 1) "prompt" else "prompts"
        showDialog(
            MaterialAlertDialogBuilder(activity)
                .setTitle("Import prompts and vocabulary")
                .setMessage(
                    "This file has $prompts custom $promptWord, $words vocabulary $wordWord, " +
                        "and selects $selected.\n\n" +
                        "Merge keeps the lists on this phone and adds new rows from the file. " +
                        "The selected prompt stays this phone's choice.\n\n" +
                        "Replace writes the file lists over the lists on this phone."
                )
                .setPositiveButton("Merge") { _, _ -> finishImport(payload, bytes, merge = true) }
                .setNeutralButton("Replace") { _, _ -> confirmReplace(payload, bytes) }
                .setNegativeButton("Cancel", null)
                .create(),
        )
    }

    private fun confirmReplace(payload: PromptVocabularyPayload, bytes: ByteArray) {
        showDialog(
            MaterialAlertDialogBuilder(activity)
                .setTitle("Replace prompts and vocabulary?")
                .setMessage("The prompts and vocabulary on this phone will be overwritten.")
                .setPositiveButton("Replace") { _, _ -> finishImport(payload, bytes, merge = false) }
                .setNegativeButton("Cancel", null)
                .create(),
        )
    }

    private fun finishImport(payload: PromptVocabularyPayload, bytes: ByteArray, merge: Boolean) {
        val error = PromptVocabularySync.applyImport(activity.prefsPublic(), payload, merge)
        if (error != null) {
            toast(error)
            return
        }
        PromptVocabularySync.afterExport(activity.prefsPublic(), bytes)
        PromptVocabularySync.afterLocalEdit(activity)
        onListsChanged()
        toast(if (merge) "Merged prompts and vocabulary." else "Replaced prompts and vocabulary.")
    }
}
