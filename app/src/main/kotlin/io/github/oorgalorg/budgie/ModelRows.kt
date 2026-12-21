package io.github.oorgalorg.budgie

import android.view.View
import android.widget.CompoundButton
import android.widget.TextView
import com.google.android.material.button.MaterialButton
import com.google.android.material.progressindicator.LinearProgressIndicator

// PR 4 (docs/specs/04-models-and-downloads.md, "The model row: built here, viewed in PR 7"):
// written from the description. Only the interface is left here; bodies are TODO("PR 4").

/** [LIST]: the main screen's model list. [SETUP]: the setup assistant's model step. */
enum class RowStyle { LIST, SETUP }

/** Everything a model row depends on. [selected] is `model_name`, [pending] the pending selection. */
data class ModelRowInput(
    val model: Model,
    val installed: Boolean,
    val download: DownloadState?,
    val lastError: String?,
    val paused: Float?,
    val selected: String?,
    val pending: String?,
    val deleting: Boolean,
    val style: RowStyle,
)

/** The row's second line; the binder turns it into text. */
sealed interface RowSubtitle {
    /** "Downloading: N%" (the `download_progress` string). */
    data class Progress(val percent: Int) : RowSubtitle

    /** "Installing…" (the `installing` string). */
    data object Installing : RowSubtitle

    /** The last error, in the theme's error color. */
    data class Failed(val message: String) : RowSubtitle

    /** "Paused at N%. Tap to continue." */
    data class Paused(val percent: Int) : RowSubtitle

    data class Info(val text: String) : RowSubtitle
}

sealed interface RowProgress {
    data object Hidden : RowProgress
    data object Indeterminate : RowProgress
    data class Percent(val value: Int) : RowProgress
}

enum class RowButton { NONE, DOWNLOAD, CANCEL }

enum class RowDelete { NONE, INSTALLED, PARTIAL }

enum class RowTap { NONE, SELECT, PICK, DOWNLOAD }

data class ModelRowState(
    val visible: Boolean,
    val radioVisible: Boolean,
    val checked: Boolean,
    val progress: RowProgress,
    val subtitle: RowSubtitle,
    val button: RowButton,
    val buttonDescription: String?,
    val delete: RowDelete,
    val deleteDescription: String?,
    val tap: RowTap,
)

/** What a model row shows and what a tap does (the table in the description). Pure. */
fun modelRowState(input: ModelRowInput): ModelRowState = TODO("PR 4")

/**
 * Keeps a screen's model rows up to date and carries out their taps. Android-facing, not
 * unit-tested. This shape is a proposal from the tests' preparation: the implementation may
 * change it, and MainActivity and SetupWizardActivity then use it.
 */
internal class ModelRowBinder(
    private val screen: SettingsScreen,
    private val style: RowStyle,
    /** The host is deleting this model (MainActivity's `deleting`). */
    private val isDeleting: (Model) -> Boolean = { false },
    /** Delete `INSTALLED`: the host's confirm dialog. */
    private val confirmDelete: (Model) -> Unit = {},
) {
    /** The parts of one row the host built; the button parts only where the style has them. */
    class Views(
        val row: View,
        val subtitle: TextView,
        val progress: LinearProgressIndicator,
        val radio: CompoundButton? = null,
        val action: MaterialButton? = null,
        val delete: MaterialButton? = null,
    )

    fun bind(model: Model, views: Views): Unit = TODO("PR 4")

    /** Recompute one row (the host's refresh calls this for each). */
    fun update(model: Model): Unit = TODO("PR 4")

    /** Start listening to download events (the host's onResume). */
    fun resume(): Unit = TODO("PR 4")

    /** Stop listening (the host's onPause). */
    fun pause(): Unit = TODO("PR 4")
}
