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
        val alreadyHandled = prefs[Prefs.RENAME_NOTICE_DONE]
        // Handled once, whether or not a notice is posted: later updates don't nag a user who
        // turned the service off on purpose.
        if (!alreadyHandled) prefs.edit { put(Prefs.RENAME_NOTICE_DONE, true) }
        if (!UpdateNotice.shouldNotify(
                setupDone = prefs[Prefs.SETUP_DONE],
                accessibilityConsent = AccessibilityDisclosure.hasConsent(prefs),
                serviceEnabled = WhisperAccessibilityService.isEnabled(context),
                notificationPermissionGranted = notificationsAllowed(context),
                alreadyHandled = alreadyHandled,
                floatingRequired = parseInputPaths(prefs[Prefs.INPUT_PATHS]).needsFloating,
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
            NotificationChannel(CHANNEL_ID, context.getString(R.string.app_updates), NotificationManager.IMPORTANCE_LOW)
        )
        val open = PendingIntent.getActivity(
            context,
            // The tile's PendingIntent carries its own action, so the two never match; a request
            // code other than the tile's 0 is extra safety for the extra below.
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
                .setContentText(context.getString(R.string.budgie_was_updated))
                .setAutoCancel(true)
                .setContentIntent(open)
                .build(),
        )
    }

    companion object {
        private const val CHANNEL_ID = "updates"
    }
}
