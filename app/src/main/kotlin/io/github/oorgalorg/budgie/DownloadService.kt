package io.github.oorgalorg.budgie

import android.app.Service
import android.content.Context
import android.content.Intent
import android.os.IBinder

// PR 4 (docs/specs/04-models-and-downloads.md, "Starting a download" and "The service"): written
// from the description. Only the interface is left here; bodies are TODO("PR 4").

/** What the one download notification shows. */
internal data class DownloadNotification(val title: String, val percent: Int, val indeterminate: Boolean)

/** How [DownloadService.start] went. */
enum class StartResult { STARTED, ALREADY_RUNNING, NO_SPACE, REFUSED }

/** One notification for all running downloads, or null when none runs. */
internal fun summarizeDownloads(
    active: Map<String, DownloadState>,
    catalog: List<Model> = MODEL_CATALOG,
): DownloadNotification? = TODO("PR 4")

/** A refused startForeground: refuseStart for this start's [model] only. Running downloads stay. */
internal fun cancelRefusedForegroundStart(model: Model?): Unit = TODO("PR 4")

/** Keeps the process alive while downloads run; [ModelDownloader] does the work. */
public class DownloadService : Service() {

    companion object Starter {
        /** The only way a screen starts a download (main thread). */
        fun start(ctx: Context, model: Model, select: Boolean): StartResult = TODO("PR 4")
    }

    override fun onBind(intent: Intent?): IBinder? = TODO("PR 4")

    override fun onCreate(): Unit = TODO("PR 4")

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int = TODO("PR 4")

    override fun onTimeout(startId: Int, fgsType: Int): Unit = TODO("PR 4")

    override fun onDestroy(): Unit = TODO("PR 4")
}
