package io.github.oorgalorg.budgie

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.core.content.edit

/** Posts the one-time [UpdateNotice] after the update that renamed the service class. */
class PackageReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Intent.ACTION_MY_PACKAGE_REPLACED) return
        val prefs = Prefs.of(context)
        val alreadyHandled = prefs.getBoolean(Prefs.RENAME_NOTICE_DONE.key, false)
        // Handled once, whether or not a notice is posted: later updates don't nag a user who
        // turned the service off on purpose.
        if (!alreadyHandled) prefs.edit { putBoolean(Prefs.RENAME_NOTICE_DONE.key, true) }
        if (!UpdateNotice.shouldNotify(
                setupDone = prefs.getBoolean(Prefs.SETUP_DONE.key, false),
                accessibilityConsent = prefs.getBoolean(Prefs.ACCESSIBILITY_CONSENT.key, false),
                serviceEnabled = WhisperAccessibilityService.isEnabled(context),
                notificationPermissionGranted = notificationsAllowed(context),
                alreadyHandled = alreadyHandled,
            )
        ) return
        post(context)
    }

    private fun notificationsAllowed(context: Context): Boolean {
        if (Build.VERSION.SDK_INT >= 33 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) return false
        return context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()
    }

    private fun post(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        // Low: a one-time notice needs no sound. A channel that already exists keeps its importance.
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ID, "App updates", NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            context,
            // Not 0: the Quick Settings tile's PendingIntent has an equal Intent (extras don't
            // count), and with the same request code its update would drop the extra below.
            UpdateNotice.REQUEST_CODE,
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
                .putExtra(UpdateNotice.EXTRA_OPEN_DISCLOSURE, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        nm.notify(
            UpdateNotice.NOTIFICATION_ID,
            Notification.Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_budgie)
                .setContentTitle("Budgie")
                .setContentText(UpdateNotice.TEXT)
                .setAutoCancel(true)
                .setContentIntent(open)
                .build(),
        )
    }

    companion object {
        private const val CHANNEL_ID = "updates"
    }
}
