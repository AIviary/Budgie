package io.github.oorgalorg.budgie

/**
 * After an app update, Android turns the accessibility service off because it identifies the
 * service by class name. [PackageReplacedReceiver] posts a notice when the user already set
 * Budgie up and the service is off.
 */
object UpdateNotice {
    const val EXTRA_OPEN_DISCLOSURE = "open_accessibility_disclosure"
    const val TEXT = "Budgie was updated. Tap to turn it back on."

    /**
     * Post the notice only when setup already ran, the service is off, and notifications
     * are allowed. A first install has neither `setup_done` nor accessibility consent.
     */
    fun shouldNotify(
        setupDone: Boolean,
        accessibilityConsent: Boolean,
        serviceEnabled: Boolean,
        notificationPermissionGranted: Boolean,
    ): Boolean = (setupDone || accessibilityConsent) && !serviceEnabled && notificationPermissionGranted
}
