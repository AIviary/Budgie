package io.github.oorgalorg.budgie

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import android.widget.Toast
import io.github.oorgalorg.budgie.Prefs.modelName

internal data class DownloadNotification(val title: String, val percent: Int, val indeterminate: Boolean)

/**
 * A refused foreground start drops only [model]'s unstarted reservation.
 * Downloads that were already running stay.
 */
internal fun cancelRefusedForegroundStart(model: Model?) {
    model?.let { ModelDownloader.cancelReservation(it) }
}

internal fun summarizeDownloads(
    active: Map<String, DownloadState>,
    catalog: List<Model> = MODEL_CATALOG,
): DownloadNotification? {
    if (active.isEmpty()) return null
    if (active.size == 1) {
        val (archive, state) = active.entries.first()
        val name = catalog.firstOrNull { it.archive == archive }?.name ?: archive
        return when (state) {
            is DownloadState.Downloading -> DownloadNotification("Downloading $name", (state.progress * 100).toInt().coerceIn(0, 100), false)
            is DownloadState.Extracting -> DownloadNotification("Installing $name", 0, true)
            else -> null
        }
    }
    if (active.values.all { it is DownloadState.Extracting }) {
        return DownloadNotification("Installing ${active.size} models", 0, true)
    }
    val totalPercent = active.values.sumOf {
        when (it) {
            is DownloadState.Downloading -> (it.progress * 100).toInt().coerceIn(0, 100)
            is DownloadState.Extracting -> 100
            else -> 0
        }
    }
    return DownloadNotification("Downloading ${active.size} models", totalPercent / active.size, false)
}

/**
 * Runs model downloads as a foreground service, so a several-hundred-MB download keeps going when
 * the screen turns off or the user leaves the app. The work itself is done by [ModelDownloader];
 * this service only keeps the process alive, holds a wake lock and shows progress.
 */
class DownloadService : Service() {

    companion object {
        private const val TAG = "DownloadService"
        private const val CHANNEL_ID = "downloads"
        private const val NOTIFICATION_ID = 1
        private const val EXTRA_ARCHIVE = "archive"
        private const val ACTION_CANCEL = "io.github.oorgalorg.budgie.CANCEL_DOWNLOADS"
        private const val WAKE_LOCK_MS = 60 * 60 * 1000L
        /** Renew the wake lock at most this often while progress comes in. */
        private const val WAKE_LOCK_RENEW_MS = 60 * 1000L

        private const val CANT_START = "Downloads can't start right now. Try again later."

        /**
         * Start downloading [model]. Returns false only if it is already downloading. When Android
         * refuses to start the service, this shows a message itself and returns true: the callers
         * have nothing more to say.
         */
        fun start(ctx: Context, model: Model): Boolean {
            if (!ModelDownloader.reserve(model)) return false
            try {
                ctx.startForegroundService(Intent(ctx, DownloadService::class.java).putExtra(EXTRA_ARCHIVE, model.archive))
            } catch (e: Exception) {
                Log.w(TAG, "Can't start the download service: $e")
                ModelDownloader.cancelReservation(model)
                Toast.makeText(ctx, CANT_START, Toast.LENGTH_LONG).show()
            }
            return true
        }
    }

    private var wakeLock: PowerManager.WakeLock? = null
    private var wakeLockRenewedAt = 0L
    private var lastStartId = 0
    private var destroyed = false
    private val mainHandler = Handler(Looper.getMainLooper())
    private val listener: (Model, DownloadState) -> Unit = { model, state -> onState(model, state) }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "Model downloads", NotificationManager.IMPORTANCE_LOW)
        )
        ModelDownloader.addListener(listener)
        wakeLock = (getSystemService(POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "Budgie:download")
            .apply { setReferenceCounted(false) }
        renewWakeLock()
    }

    /**
     * Hold the wake lock for another hour from now. Acquired once, it ran out after an hour even
     * when downloads were still going (several large ones on a slow connection), and the CPU could
     * then sleep with the screen off. Not reference counted, so acquiring again only moves the timeout.
     */
    private fun renewWakeLock() {
        wakeLockRenewedAt = SystemClock.elapsedRealtime()
        wakeLock?.acquire(WAKE_LOCK_MS)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        if (intent?.action == ACTION_CANCEL) {
            // Only sent by the notification, so the service is already in the foreground.
            ModelDownloader.cancelAll()
            if (ModelDownloader.activeCount() == 0 && stopSelfResult(startId)) stopForeground(STOP_FOREGROUND_REMOVE)
            return START_NOT_STICKY
        }
        renewWakeLock()
        val model = MODEL_CATALOG.firstOrNull { it.archive == intent?.getStringExtra(EXTRA_ARCHIVE) }
        val initial = summarizeDownloads(ModelDownloader.activeDownloads())
            ?: DownloadNotification(model?.let { "Downloading ${it.name}" } ?: "Downloading model", 0, indeterminate = true)
        try {
            startForeground(
                NOTIFICATION_ID,
                notification(initial.title, initial.percent, initial.indeterminate),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
            )
        } catch (e: RuntimeException) {
            // Android 15+: ForegroundServiceStartNotAllowedException once the day's dataSync time
            // is used up. Uncaught it would end the process, and the accessibility service with it.
            Log.w(TAG, "Can't run in the foreground: $e")
            // Drop only this start's reservation. Downloads that were already running stay.
            cancelRefusedForegroundStart(model)
            Toast.makeText(this, CANT_START, Toast.LENGTH_LONG).show()
            if (ModelDownloader.activeCount() == 0) stopSelf()
            return START_NOT_STICKY
        }
        if (model != null) {
            ModelDownloader.download(this, model)
        } else if (ModelDownloader.activeCount() == 0 && stopSelfResult(startId)) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        }
        // A killed download is not resumed automatically; the user can tap it again.
        return START_NOT_STICKY
    }

    /**
     * Android 15+ gives a dataSync service six hours a day. When they run out, stop cleanly
     * instead of being ended with an error; the downloads are cancelled and leave nothing behind.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        ModelDownloader.cancelAll()
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        destroyed = true
        ModelDownloader.removeListener(listener)
        mainHandler.removeCallbacksAndMessages(null)
        wakeLock?.let { if (it.isHeld) it.release() }
        super.onDestroy()
    }

    private fun onState(model: Model, state: DownloadState) {
        mainHandler.post {
            if (destroyed) return@post
            val message = when (state) {
                is DownloadState.Done -> "${model.name} ready"
                is DownloadState.Error -> "${model.name}: ${state.message}"
                is DownloadState.Cancelled -> "${model.name}: download cancelled"
                else -> null
            }
            message?.let { Toast.makeText(this, it, Toast.LENGTH_SHORT).show() }
            // ModelDownloader has selected the model if its download was started to use it (see
            // selectWhenDone): load it now, not only after the next restart of the service.
            if (state is DownloadState.Done && Prefs.of(this).modelName() == model.archive) {
                WhisperAccessibilityService.instance?.reloadModel()
            }
            if (SystemClock.elapsedRealtime() - wakeLockRenewedAt > WAKE_LOCK_RENEW_MS) renewWakeLock()
            val summary = summarizeDownloads(ModelDownloader.activeDownloads())
            if (summary != null) {
                val nm = getSystemService(NotificationManager::class.java)
                nm.notify(NOTIFICATION_ID, notification(summary.title, summary.percent, summary.indeterminate))
            } else if (stopSelfResult(lastStartId)) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            }
        }
    }

    private fun notification(title: String, percent: Int, indeterminate: Boolean): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE
        )
        val cancel = PendingIntent.getService(
            this, 1, Intent(this, DownloadService::class.java).setAction(ACTION_CANCEL), PendingIntent.FLAG_IMMUTABLE
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(if (indeterminate) "" else "$percent%")
            .setProgress(100, percent, indeterminate)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Cancel", cancel).build())
            .build()
    }
}
