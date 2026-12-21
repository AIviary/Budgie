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
        refresh()
    }

    private fun showScreen(keepPosition: Boolean = false) {
        setScreen("Folder", keepPosition = keepPosition) {
            addView(note(
                "Pick a folder such as Documents/Budgie. Budgie remembers it."
            ))
            val folderRow = settingsRow(
                "Folder",
                PromptVocabularySync.folderLabel(this@PromptVocabularyFolderActivity),
                icon = R.drawable.ic_sym_link,
            ) {
                pickFolder.launch(PromptVocabularySync.folderUri(prefs()))
            }
            val folderSub = folderRow.subtitle()
            onRefresh {
                folderSub.visibility = View.VISIBLE
                folderSub.text = PromptVocabularySync.folderLabel(this@PromptVocabularyFolderActivity)
            }
            addView(folderRow)
            addView(note(
                "With automatic sync off, Export saves the file here. Import reads it when you ask."
            ))
            addView(toggleRow(
                "Automatic sync",
                "A new file replaces the lists on this phone. A change on this phone is saved to the file.",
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
                "Automatic sync works only while the accessibility service is on. " +
                    "Turn that service off to stop it."
            ))
        }
        refresh()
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
                .setMessage("A new file will replace the lists on this phone.")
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
