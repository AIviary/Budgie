package com.evilknivel.phonewhisper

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
import android.widget.Toast

internal data class DownloadNotification(val title: String, val percent: Int, val indeterminate: Boolean)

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
        private const val CHANNEL_ID = "downloads"
        private const val NOTIFICATION_ID = 1
        private const val EXTRA_ARCHIVE = "archive"

        /** Start downloading [model]. Returns false if it is already downloading. */
        fun start(ctx: Context, model: Model): Boolean {
            if (!ModelDownloader.reserve(model)) return false
            return try {
                ctx.startForegroundService(Intent(ctx, DownloadService::class.java).putExtra(EXTRA_ARCHIVE, model.archive))
                true
            } catch (e: Exception) {
                ModelDownloader.cancelReservation(model)
                throw e
            }
        }
    }

    private var wakeLock: PowerManager.WakeLock? = null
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
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "PhoneWhisper:download")
            .apply { setReferenceCounted(false); acquire(60 * 60 * 1000L) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        val model = MODEL_CATALOG.firstOrNull { it.archive == intent?.getStringExtra(EXTRA_ARCHIVE) }
        val initial = summarizeDownloads(ModelDownloader.activeDownloads())
            ?: DownloadNotification(model?.let { "Downloading ${it.name}" } ?: "Downloading model", 0, indeterminate = true)
        startForeground(
            NOTIFICATION_ID,
            notification(initial.title, initial.percent, initial.indeterminate),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )
        if (model != null) {
            ModelDownloader.download(this, model)
        } else if (ModelDownloader.activeCount() == 0 && stopSelfResult(startId)) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        }
        // A killed download is not resumed automatically; the user can tap it again.
        return START_NOT_STICKY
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
            if (state is DownloadState.Done || state is DownloadState.Error) {
                val message = if (state is DownloadState.Error) "${model.name}: ${state.message}" else "${model.name} ready"
                Toast.makeText(this, message, Toast.LENGTH_SHORT).show()
            }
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
        return Notification.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(if (indeterminate) "" else "$percent%")
            .setProgress(100, percent, indeterminate)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(open)
            .build()
    }
}
