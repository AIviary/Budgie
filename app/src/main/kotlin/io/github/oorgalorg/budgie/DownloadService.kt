package io.github.oorgalorg.budgie

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.widget.Toast

// docs/specs/04-models-and-downloads.md, "Starting a download" and "The service".

/** What the one download notification shows. */
internal data class DownloadNotification(val title: String, val percent: Int, val indeterminate: Boolean)

/** How [DownloadService.start] went. */
enum class StartResult { STARTED, ALREADY_RUNNING, NO_SPACE, REFUSED }

/** One notification for all running downloads, or null when none runs. */
internal fun summarizeDownloads(
    active: Map<String, DownloadState>,
    catalog: List<Model> = MODEL_CATALOG,
): DownloadNotification? {
    if (active.isEmpty()) return null
    val single = active.entries.singleOrNull()
    if (single != null) {
        val name = catalog.firstOrNull { it.archive == single.key }?.name ?: single.key
        val state = single.value
        return if (state is DownloadState.Downloading) DownloadNotification("Downloading $name", wholePercent(state.progress), false)
        else DownloadNotification("Installing $name", 0, true)
    }
    if (active.values.none { it is DownloadState.Downloading }) return DownloadNotification("Installing ${active.size} models", 0, true)
    // One that is already installing has all its bytes.
    val percents = active.values.map { if (it is DownloadState.Downloading) wholePercent(it.progress) else 100 }
    return DownloadNotification("Downloading ${active.size} models", percents.sum() / percents.size, false)
}

/** Keeps the process alive while downloads run; [ModelDownloader] does the work. */
class DownloadService : Service() {

    companion object Starter {
        private const val TAG = "DownloadService"
        private const val CHANNEL_ID = "downloads"
        /** No other notification of Budgie uses this ID. */
        private const val NOTIFICATION_ID = 1
        private const val EXTRA_ARCHIVE = "archive"
        private const val ACTION_CANCEL = "io.github.oorgalorg.budgie.CANCEL_DOWNLOADS"

        /** The notification's tap; also keeps its PendingIntent apart from the tile's (request code 0 too). */
        const val ACTION_OPEN_FROM_DOWNLOAD: String = "io.github.oorgalorg.budgie.action.OPEN_FROM_DOWNLOAD"
        private const val WAKE_LOCK_MS = 60 * 60 * 1000L
        private const val RENEW_AFTER_MS = 60 * 1000L

        /** The only way a screen starts a download (main thread). */
        fun start(ctx: Context, model: Model, select: Boolean): StartResult {
            val app = ctx.applicationContext
            when (val prepared = ModelDownloader.prepareStart(app.filesDir, model, select) { it.usableSpace }) {
                StartResult.STARTED -> Unit
                StartResult.NO_SPACE -> {
                    ModelDownloader.lastError(model)?.let { toast(app, it) }
                    return prepared
                }
                else -> return prepared
            }
            val intent = Intent(app, DownloadService::class.java).putExtra(EXTRA_ARCHIVE, model.archive)
            try {
                app.startForegroundService(intent)
            } catch (e: Exception) {
                // Android 15+ refuses once the day's dataSync time is used up, and from the background.
                Log.w(TAG, "Service start refused for ${model.archive}: ${e.javaClass.simpleName}")
                ModelDownloader.refuseStart(model, DownloadFailure.CantStart)
                toast(app, ErrorMessages.download(DownloadFailure.CantStart, kept = true), long = true)
                return StartResult.REFUSED
            }
            return StartResult.STARTED
        }

        /** A refused start is the one message that is read long after the tap: a long toast. */
        private fun toast(ctx: Context, text: String, long: Boolean = false) =
            Toast.makeText(ctx, text, if (long) Toast.LENGTH_LONG else Toast.LENGTH_SHORT).show()
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private var lastRenewal = 0L
    private var lastStartId = 0
    private var shown: DownloadNotification? = null
    /** Set by onTimeout: the service is no longer in the foreground, so a notify would leave a notification behind. */
    private var stopping = false
    /** Models this service took on: their errors are toasted here; a refused tap was already toasted. */
    private val handled = HashSet<String>()

    private val listener: (Model, DownloadState) -> Unit = { model, state -> onDownloadEvent(model, state) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val channel = NotificationChannel(CHANNEL_ID, "Model downloads", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        ModelDownloader.addListener(listener)
        wakeLock = getSystemService(PowerManager::class.java)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Budgie:download")
            .apply { setReferenceCounted(false) }
        renewWakeLock()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        if (intent?.action == ACTION_CANCEL) {
            ModelDownloader.cancelAll()
            if (ModelDownloader.activeCount() == 0 && stopSelfResult(startId)) removeNotification()
            return START_NOT_STICKY
        }
        renewWakeLock()
        val archive = intent?.getStringExtra(EXTRA_ARCHIVE)
        val model = MODEL_CATALOG.firstOrNull { it.archive == archive }
        val summary = summarizeDownloads(ModelDownloader.activeDownloads())
            ?: DownloadNotification("Downloading ${model?.name ?: "a model"}", 0, true)
        try {
            startForeground(NOTIFICATION_ID, notification(summary), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
            shown = summary
            stopping = false
        } catch (e: Exception) {
            // Uncaught, this would end the process, and the accessibility service with it.
            Log.w(TAG, "startForeground refused: ${e.javaClass.simpleName}")
            // Only this start's reservation; running downloads stay. One that stopAll already
            // ended was told to the rows then: no second error, no second toast.
            if (model != null && ModelDownloader.refuseStart(model, DownloadFailure.CantStart)) {
                toast(this, ErrorMessages.download(DownloadFailure.CantStart, kept = true), long = true)
            }
            if (ModelDownloader.activeCount() == 0) stopSelf(startId)
            return START_NOT_STICKY
        }
        if (model != null) {
            handled += model.archive
            // Read first: a reserved model whose start fails (a cancel before the thread, a thread
            // that won't start) posts its own end event, and the listener toasts it and lets go.
            val wasReserved = ModelDownloader.state(model) != null
            if (!ModelDownloader.download(this, model)) {
                // A start whose reservation is gone (or whose model runs already) has no thread
                // of its own; with nothing else running, the notification and wake lock go now.
                if (!wasReserved) handled -= model.archive
                if (ModelDownloader.activeCount() == 0) stopIdle(startId)
            }
        } else if (ModelDownloader.activeCount() == 0 && stopSelfResult(startId)) {
            removeNotification()
        }
        // A killed download is not restarted by Android; its data stays for a tap.
        return START_NOT_STICKY
    }

    override fun onTimeout(startId: Int, fgsType: Int) {
        Log.w(TAG, "The daily dataSync time is used up")
        stopping = true
        ModelDownloader.stopAll(DownloadFailure.TimeLimit)
        removeNotification()
        stopSelf()
    }

    override fun onDestroy() {
        ModelDownloader.removeListener(listener)
        cancelNotification()
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        super.onDestroy()
    }

    /** Stops the service if [startId] is its latest start, and lets go of what it held. */
    private fun stopIdle(startId: Int) {
        if (!stopSelfResult(startId)) return
        removeNotification()
        cancelNotification()
        wakeLock?.let { if (it.isHeld) it.release() }
    }

    /** Called on the main thread for every model's events. */
    private fun onDownloadEvent(model: Model, state: DownloadState) {
        // A paused download found by the cleanup is the rows' business: nothing runs for it.
        if (state is DownloadState.Paused) return
        val ours = model.archive in handled
        when (state) {
            DownloadState.Done -> toast(this, "${model.name} ready")
            is DownloadState.Error -> if (ours) toast(this, "${model.name}: ${state.message}")
            DownloadState.Cancelled -> if (ours) toast(this, "${model.name}: download cancelled")
            else -> Unit
        }
        if (state == DownloadState.Done || state is DownloadState.Error || state == DownloadState.Cancelled) handled -= model.archive
        // Picked to be used: load it now through the shared owner, even when only keyboard
        // voice typing is on and the accessibility service is off.
        if (state == DownloadState.Done &&
            downloadShouldLoadModel(DictationRuntime.owner != null, Prefs.of(this)[Prefs.MODEL_NAME] == model.archive)
        ) {
            DictationRuntime.loadSelectedModelNow()
        }
        if (SystemClock.elapsedRealtime() - lastRenewal > RENEW_AFTER_MS) renewWakeLock()
        val summary = summarizeDownloads(ModelDownloader.activeDownloads())
        when {
            summary == null -> {
                if (stopSelfResult(lastStartId)) removeNotification()
                cancelNotification()
            }
            stopping -> Unit
            summary != shown -> {
                shown = summary
                try {
                    getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(summary))
                } catch (e: SecurityException) {
                    Log.w(TAG, "Notification not updated: ${e.message}")
                }
            }
        }
    }

    /** One hour from now; downloads that take longer renew it while progress comes in. */
    private fun renewWakeLock() {
        wakeLock?.acquire(WAKE_LOCK_MS)
        lastRenewal = SystemClock.elapsedRealtime()
    }

    private fun removeNotification() {
        stopForeground(STOP_FOREGROUND_REMOVE)
        shown = null
    }

    /** Also for a notification posted after the service left the foreground, which stopForeground doesn't touch. */
    private fun cancelNotification() {
        getSystemService(NotificationManager::class.java).cancel(NOTIFICATION_ID)
        shown = null
    }

    private fun notification(summary: DownloadNotification): Notification {
        // Back to the screen in use, never a second one on top: with the assistant open on the
        // first run, a plain start would stack a new main screen that opens another assistant.
        // The action tells MainActivity the tap returns to a running app (`entryKind`).
        val settings = Intent(this, MainActivity::class.java)
            .setAction(ACTION_OPEN_FROM_DOWNLOAD)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        val open = PendingIntent.getActivity(this, 0, settings, PendingIntent.FLAG_IMMUTABLE)
        val cancel = PendingIntent.getService(
            this, 1, Intent(this, DownloadService::class.java).setAction(ACTION_CANCEL), PendingIntent.FLAG_IMMUTABLE,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(summary.title)
            .setContentText(if (summary.indeterminate) "" else "${summary.percent}%")
            .setProgress(100, summary.percent, summary.indeterminate)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Cancel", cancel).build())
            .build()
    }
}
