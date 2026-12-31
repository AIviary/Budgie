package io.github.oorgalorg.budgie

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import android.view.View
import android.widget.CompoundButton
import android.widget.TextView
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import androidx.core.text.buildSpannedString
import androidx.core.text.color
import com.google.android.material.R as MR
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.progressindicator.LinearProgressIndicator
import java.util.Locale

// docs/specs/04-models-and-downloads.md, "The model row: built here, viewed in PR 7".

/** [LIST]: the Speech to text screen's model list. [SETUP]: the setup assistant's model step. */
enum class RowStyle { LIST, SETUP }

/** Everything a model row depends on. [selected] is `model_name`, [pending] the pending selection. */
internal data class ModelRowInput(
    val model: Model,
    val installed: Boolean,
    val download: DownloadState?,
    val lastError: UiText?,
    val paused: Float?,
    val selected: String?,
    val pending: String?,
    val deleting: Boolean,
    val style: RowStyle,
    val memory: PhoneMemory,
    /** The dictation language, or the phone's while it is detected. */
    val language: String,
    /** Why the assistant suggests the model, and what speaks against it. */
    val suggested: Suggested? = null,
)

/** The row's second line; the binder turns it into text. */
sealed interface RowSubtitle {
    /** "Downloading: N%" (the `download_progress` string). */
    data class Progress(val percent: Int) : RowSubtitle

    /** "Installing…" (the `installing` string). */
    data object Installing : RowSubtitle

    /** The last error, in the theme's error color. */
    data class Failed(val message: UiText) : RowSubtitle

    /** "Paused at N%. Tap to continue." */
    data class Paused(val percent: Int) : RowSubtitle

    /** One line each: [reason], [issues] in the theme's error color, then [lines]. */
    data class Info(val lines: List<UiText>, val reason: UiText? = null, val issues: List<UiText> = emptyList()) : RowSubtitle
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
    val buttonDescription: UiText?,
    val delete: RowDelete,
    val deleteDescription: UiText?,
    val tap: RowTap,
)

/** What a model row shows and what a tap does (the table in the description). Pure. */
internal fun modelRowState(input: ModelRowInput): ModelRowState {
    val model = input.model
    val list = input.style == RowStyle.LIST
    val download = input.download
    val running = download is DownloadState.Downloading || download is DownloadState.Extracting
    val subtitle = when {
        download is DownloadState.Downloading -> RowSubtitle.Progress(wholePercent(download.progress))
        download is DownloadState.Extracting -> RowSubtitle.Installing
        // An installed model never shows an error of an earlier attempt.
        !input.installed && input.lastError != null -> RowSubtitle.Failed(input.lastError)
        !input.installed && input.paused != null -> RowSubtitle.Paused(wholePercent(input.paused))
        else -> RowSubtitle.Info(
            lines = listOf(
                UiText(model.accuracy.text),
                languagesText(model, input.language),
                fitText(model, input.memory),
                if (input.installed) UiText(R.string.model_installed, model.sizeMb) else UiText(R.string.download_size, model.sizeMb),
                // An issue in red already says it.
            ) - input.suggested?.issues.orEmpty().toSet(),
            reason = input.suggested?.reason,
            issues = input.suggested?.issues.orEmpty(),
        )
    }
    val button = when {
        running -> RowButton.CANCEL
        input.installed || model.legacy -> RowButton.NONE
        else -> RowButton.DOWNLOAD
    }
    val delete = when {
        !list || running || input.deleting -> RowDelete.NONE
        input.installed -> RowDelete.INSTALLED
        input.paused != null -> RowDelete.PARTIAL
        else -> RowDelete.NONE
    }
    return ModelRowState(
        visible = if (list) input.installed || !model.legacy else !model.legacy,
        radioVisible = !list || input.installed,
        checked = if (list) input.installed && input.selected == model.archive
        else (input.pending ?: input.selected) == model.archive,
        progress = when (download) {
            is DownloadState.Downloading -> RowProgress.Percent(wholePercent(download.progress))
            DownloadState.Extracting -> RowProgress.Indeterminate
            else -> RowProgress.Hidden
        },
        subtitle = subtitle,
        button = button,
        buttonDescription = when (button) {
            RowButton.DOWNLOAD -> UiText(R.string.download_named, model.name)
            RowButton.CANCEL -> UiText(R.string.cancel_download_of, model.name)
            RowButton.NONE -> null
        },
        delete = delete,
        deleteDescription = when (delete) {
            RowDelete.INSTALLED -> UiText(R.string.delete_named, model.name)
            RowDelete.PARTIAL -> UiText(R.string.delete_the_paused_download_of, model.name)
            RowDelete.NONE -> null
        },
        tap = when {
            input.deleting -> RowTap.NONE
            input.installed -> RowTap.SELECT
            running -> RowTap.PICK
            model.legacy -> RowTap.NONE
            else -> RowTap.DOWNLOAD
        },
    )
}

/**
 * Keeps a screen's model rows up to date and carries out their taps. Android-facing, not
 * unit-tested. Main thread only. A progress event touches only its own row's bar and subtitle.
 */
internal class ModelRowBinder(
    private val screen: SettingsScreen,
    /** Read by the row view too: only [RowStyle.LIST] has a delete button. */
    val style: RowStyle,
    /** The host is deleting this model (`SpeechSettingsActivity.Deletes`). */
    private val isDeleting: (Model) -> Boolean = { false },
    /** Delete `INSTALLED`: the host's confirm dialog. */
    private val confirmDelete: (Model) -> Unit = {},
    /** Tap `SELECT`: the host's own selection, if it has one. */
    private val select: ((Model) -> Unit)? = null,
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

    private class Bound(val model: Model, val views: Views, val suggested: Suggested?) {
        var shown: ModelRowState? = null
    }

    private val rows = LinkedHashMap<String, Bound>()
    private var listening = false
    private val listener: (Model, DownloadState) -> Unit = { model, state -> onEvent(model, state) }

    fun bind(model: Model, views: Views, suggested: Suggested? = null) {
        rows[model.archive] = Bound(model, views, suggested)
        views.row.setOnClickListener { onTap(model) }
        views.action?.setOnClickListener {
            when (rows[model.archive]?.shown?.button) {
                RowButton.CANCEL -> ModelDownloader.cancel(model)
                RowButton.DOWNLOAD -> onTap(model)
                else -> Unit
            }
        }
        views.delete?.setOnClickListener {
            when (rows[model.archive]?.shown?.delete) {
                RowDelete.INSTALLED -> confirmDelete(model)
                RowDelete.PARTIAL -> discard(model)
                else -> Unit
            }
        }
        update(model)
    }

    /** Recompute one row (the host's refresh calls this for each). */
    fun update(model: Model) {
        val bound = rows[model.archive] ?: return
        val prefs = Prefs.of(screen)
        val state = modelRowState(ModelRowInput(
            model = model,
            installed = ModelDownloader.isInstalled(screen, model),
            download = ModelDownloader.state(model),
            lastError = ModelDownloader.lastError(model),
            paused = ModelDownloader.pausedProgress(model),
            selected = prefs[Prefs.MODEL_NAME],
            pending = ModelDownloader.pendingSelection(),
            deleting = isDeleting(model),
            style = style,
            memory = screen.phoneMemory(),
            language = prefs[Prefs.LANGUAGE].ifEmpty { dictationLanguage(Locale.getDefault()) },
            suggested = bound.suggested,
        ))
        show(bound, state)
    }

    /**
     * Cleans up model folders off the main thread, then refreshes the screen: the cleanup is what
     * finds paused downloads from an earlier run, and the rows were drawn before it finished.
     */
    fun pruneThenRefresh() {
        val app = screen.applicationContext
        Thread({
            try {
                ModelDownloader.pruneInstalled(app)
            } catch (t: Throwable) {
                // Uncaught on this thread it would end the process; the screen still refreshes.
                Log.w(TAG, "Cleaning up model folders failed", t)
            }
            screen.runOnUiThread { if (!screen.isDestroyed) screen.refresh() }
        }, "Budgie:prune").start()
    }

    /** Start listening to download events (the host's onResume). */
    fun resume() {
        if (listening) return
        listening = true
        ModelDownloader.addListener(listener)
    }

    /** Stop listening (the host's onPause). */
    fun pause() {
        if (!listening) return
        listening = false
        ModelDownloader.removeListener(listener)
    }

    private fun onEvent(model: Model, state: DownloadState) {
        val bound = rows[model.archive] ?: return
        val shown = bound.shown
        if (state is DownloadState.Downloading && shown != null && shown.progress is RowProgress.Percent) {
            // Progress of a row that already shows a download: its bar and subtitle, nothing else.
            val percent = wholePercent(state.progress)
            val progress = RowProgress.Percent(percent)
            val subtitle = RowSubtitle.Progress(percent)
            if (progress != shown.progress) bound.views.progress.setProgressCompat(percent, true)
            if (subtitle != shown.subtitle) setSubtitle(bound.views.subtitle, subtitle)
            bound.shown = shown.copy(progress = progress, subtitle = subtitle)
            return
        }
        val ended = state == DownloadState.Done || state is DownloadState.Error || state == DownloadState.Cancelled
        if (!ended) {
            update(model)
            return
        }
        // An end can move the selection or the pending one, which other rows' radios show.
        // The rest of the screen is refreshed by the screen itself (StatusScreen.downloadEnded).
        rows.values.forEach { update(it.model) }
    }

    private fun onTap(model: Model) {
        when (rows[model.archive]?.shown?.tap) {
            RowTap.SELECT -> {
                val own = select
                if (own != null) own(model) else selectHere(model)
            }
            RowTap.PICK -> {
                ModelDownloader.selectWhenDone(model)
                screen.refresh()
            }
            RowTap.DOWNLOAD -> {
                askForNotifications()
                DownloadService.start(screen, model, select = true)
                screen.refresh()
            }
            else -> Unit
        }
    }

    private fun selectHere(model: Model) {
        // Picked by hand: a download that finishes later doesn't take the selection away.
        ModelDownloader.clearPendingSelection()
        val prefs = Prefs.of(screen)
        // The service reloads a loaded model by itself; an unloaded one loads at the next dictation.
        if (prefs[Prefs.MODEL_NAME] != model.archive) prefs.edit { put(Prefs.MODEL_NAME, model.archive) }
        screen.refresh()
    }

    /** The progress notification needs the permission on Android 13+; the download runs without it. */
    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val permission = Manifest.permission.POST_NOTIFICATIONS
        if (ContextCompat.checkSelfPermission(screen, permission) == PackageManager.PERMISSION_GRANTED) return
        ActivityCompat.requestPermissions(screen, arrayOf(permission), SettingsScreen.REQUEST_NOTIFICATIONS)
    }

    /** Throws the paused download away, off the main thread: it can be hundreds of MB. */
    private fun discard(model: Model) {
        val app = screen.applicationContext
        Thread({
            try {
                ModelDownloader.discardPartial(app, model)
            } catch (t: Throwable) {
                // As for the cleanup: uncaught here it would end the process.
                Log.w(TAG, "Discarding the paused download failed", t)
            }
            screen.runOnUiThread { if (!screen.isDestroyed) screen.refresh() }
        }, "Budgie:discard").start()
    }

    private fun show(bound: Bound, state: ModelRowState) {
        val views = bound.views
        views.row.visibility = if (state.visible) View.VISIBLE else View.GONE
        views.radio?.let {
            it.visibility = if (state.radioVisible) View.VISIBLE else View.GONE
            it.isChecked = state.checked
        }
        when (val p = state.progress) {
            RowProgress.Hidden -> views.progress.visibility = View.GONE
            RowProgress.Indeterminate -> views.progress.apply {
                if (!isIndeterminate) { visibility = View.GONE; isIndeterminate = true }
                visibility = View.VISIBLE
            }
            is RowProgress.Percent -> views.progress.apply {
                if (isIndeterminate) { visibility = View.GONE; isIndeterminate = false }
                visibility = View.VISIBLE
                setProgressCompat(p.value, bound.shown?.progress is RowProgress.Percent)
            }
        }
        setSubtitle(views.subtitle, state.subtitle)
        views.action?.let { button ->
            button.visibility = if (state.button == RowButton.NONE) View.GONE else View.VISIBLE
            when (state.button) {
                RowButton.DOWNLOAD -> button.setIconResource(R.drawable.ic_sym_download)
                RowButton.CANCEL -> button.setIconResource(R.drawable.ic_sym_close)
                RowButton.NONE -> Unit
            }
            button.contentDescription = state.buttonDescription?.let(screen::text)
        }
        views.delete?.let {
            it.visibility = if (state.delete == RowDelete.NONE) View.GONE else View.VISIBLE
            it.contentDescription = state.deleteDescription?.let(screen::text)
        }
        bound.shown = state
    }

    private fun setSubtitle(view: TextView, subtitle: RowSubtitle) {
        view.visibility = View.VISIBLE
        val error = MaterialColors.getColor(view, androidx.appcompat.R.attr.colorError)
        view.text = when (subtitle) {
            is RowSubtitle.Progress -> screen.getString(R.string.download_progress, subtitle.percent)
            RowSubtitle.Installing -> screen.getString(R.string.installing)
            is RowSubtitle.Failed -> screen.text(subtitle.message)
            is RowSubtitle.Paused -> screen.getString(R.string.paused_at_tap_to_continue, subtitle.percent)
            is RowSubtitle.Info -> buildSpannedString {
                subtitle.reason?.let { color(MaterialColors.getColor(view, MR.attr.colorOnSurface)) { appendLine(screen.text(it)) } }
                for (issue in subtitle.issues) color(error) { appendLine(screen.text(issue)) }
                append(subtitle.lines.joinToString("\n") { screen.text(it) })
            }
        }
        view.setTextColor(if (subtitle is RowSubtitle.Failed) error else MaterialColors.getColor(view, MR.attr.colorOnSurfaceVariant))
    }

    private companion object {
        const val TAG = "ModelRows"
    }
}
