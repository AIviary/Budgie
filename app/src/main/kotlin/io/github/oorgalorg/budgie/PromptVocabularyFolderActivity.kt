package io.github.oorgalorg.budgie

import android.os.Bundle
import android.view.View
import androidx.activity.result.contract.ActivityResultContracts
import com.google.android.material.dialog.MaterialAlertDialogBuilder

/**
 * Remember a folder for [PromptVocabularyFile.FILE_NAME]. Automatic sync is off
 * by default. When it is off, Budgie holds no folder watch.
 */
class PromptVocabularyFolderActivity : SettingsScreen() {

    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri == null) return@registerForActivityResult
        if (!PromptVocabularySync.takeFolderGrant(this, uri)) {
            toast("Could not keep access to that folder.")
            return@registerForActivityResult
        }
        val syncWasOn = PromptVocabularySync.folderSyncOn(prefs())
        PromptVocabularySync.saveFolder(this, uri)
        if (syncWasOn) confirmEnable(reload = true)
        else {
            PromptVocabularySync.stopWatch()
            showScreen(keepPosition = true)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        showScreen()
    }

    override fun onResume() {
        super.onResume()
        showScreen(keepPosition = true)
    }

    private fun showScreen(keepPosition: Boolean = false) {
        setScreen("Folder", keepPosition = keepPosition) {
            addView(note(
                "Pick a subfolder such as Documents/Budgie or Download/Budgie. " +
                    "On Android 11 the picker cannot grant the storage root or the Download folder itself. " +
                    "Budgie remembers that folder. Automatic sync stays off until you turn it on."
            ))
            val folderRow = settingsRow("Folder", "", icon = R.drawable.ic_sym_link) {
                pickFolder.launch(PromptVocabularySync.folderUri(prefs()))
            }
            val folderSub = folderRow.subtitle()
            onRefresh {
                folderSub.visibility = View.VISIBLE
                folderSub.text = PromptVocabularySync.folderLabel(this@PromptVocabularyFolderActivity)
            }
            addView(folderRow)
            addView(note(
                "With automatic sync off, Export writes ${PromptVocabularyFile.FILE_NAME} into this folder. " +
                    "A sync tool such as Syncthing can copy the file. On the other phone, Import reads that file by hand. " +
                    "Budgie holds no file watch and no folder watch in that mode."
            ))
            addView(toggleRow(
                "Automatic sync",
                "Watch the folder. Each new file replaces the prompts and vocabulary on this phone. " +
                    "A local edit is written back to the file.",
                icon = R.drawable.ic_sym_download,
                get = { PromptVocabularySync.folderSyncOn(prefs()) },
                set = { on ->
                    if (on) confirmEnable(reload = false)
                    else {
                        PromptVocabularySync.setFolderSync(this@PromptVocabularyFolderActivity, false)
                    }
                },
            ))
            addView(note(
                "Automatic sync watches the folder, and it acts only when ${PromptVocabularyFile.FILE_NAME} changes. " +
                    "Syncthing conflict files and temporary files are skipped. " +
                    "The watch does not poll. It does not use a periodic worker or a new foreground service. " +
                    "The watch needs the accessibility service on while Budgie is in the background. " +
                    "If the service is off, Budgie reads the file when you open settings."
            ))
        }
    }

    private fun confirmEnable(reload: Boolean) {
        if (PromptVocabularySync.folderUri(prefs()) == null) {
            toast("Pick a folder first.")
            showScreen(keepPosition = true)
            return
        }
        showDialog(
            MaterialAlertDialogBuilder(this)
                .setTitle("Turn on automatic sync?")
                .setMessage(
                    "Each new file replaces the prompts and vocabulary on this phone. " +
                        "A local edit that is not yet written to the file can be lost when that new file arrives."
                )
                .setPositiveButton("Turn on") { _, _ ->
                    PromptVocabularySync.setFolderSync(this, true)
                    if (reload) PromptVocabularySync.startWatch(this)
                    showScreen(keepPosition = true)
                }
                .setNegativeButton("Cancel") { _, _ -> showScreen(keepPosition = true) }
                .create(),
        )
    }
}
