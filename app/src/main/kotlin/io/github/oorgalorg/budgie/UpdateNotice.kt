package io.github.oorgalorg.budgie

/**
 * Android identifies an accessibility service by its class name. The update that moved the code
 * from `com.evilknivel.phonewhisper` to `io.github.oorgalorg.budgie` renamed the service class,
 * so Android turned the service off. [PackageReplacedReceiver] posts a notice once, after the
 * first update to this version, when the user already set Budgie up and the service is off.
 * Later updates keep the class name and post nothing.
 */
object UpdateNotice {
    const val EXTRA_OPEN_DISCLOSURE = "open_accessibility_disclosure"
    const val TEXT = "Budgie was updated. Tap to turn it back on."
    const val NOTIFICATION_ID = 2
    /** Request code of the notice's `PendingIntent`; [SettingsTileService] uses 0. */
    const val REQUEST_CODE = 1

    /**
     * Post the notice only once ([alreadyHandled] false), when setup already ran, the service is
     * off, and notifications are allowed. A first install has neither `setup_done` nor
     * accessibility consent.
     */
    fun shouldNotify(
        setupDone: Boolean,
        accessibilityConsent: Boolean,
        serviceEnabled: Boolean,
        notificationPermissionGranted: Boolean,
        alreadyHandled: Boolean = false,
        floatingRequired: Boolean = true,
    ): Boolean = !alreadyHandled && floatingRequired && (setupDone || accessibilityConsent) &&
        !serviceEnabled && notificationPermissionGranted
}
