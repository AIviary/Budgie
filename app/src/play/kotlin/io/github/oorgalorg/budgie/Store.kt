package io.github.oorgalorg.budgie

import android.content.Context
import android.util.Log
import android.view.View
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.edit
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.google.android.material.snackbar.Snackbar
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.InstallStateUpdatedListener
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.InstallStatus
import com.google.android.play.core.install.model.UpdateAvailability

/**
 * Google Play builds: Play delivers updates, so there is no GitHub check and no beta switch, the
 * Updates row opens the Play listing, and Play installs need no "Allow restricted settings".
 */
internal object Store {
    const val PLAY = true

    /** Dictations are kept only by the `lab` flavor. */
    @Suppress("UNUSED_PARAMETER")
    fun archive(context: Context): DictationArchive? = null
    val row: StoreRow? = null

    /**
     * Play's flexible In-App Updates on [activity]: at each resume, asks Play at most once a day
     * (the GitHub check's [Prefs.UPDATE_CHECK_AT], unused in play) and offers a restart once the
     * update is downloaded. Call before [activity] is created.
     */
    fun attachInAppUpdates(activity: ComponentActivity) {
        val manager: AppUpdateManager by lazy { AppUpdateManagerFactory.create(activity.applicationContext) }
        val launcher = activity.registerForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {}
        val downloaded = InstallStateUpdatedListener { state ->
            if (state.installStatus() == InstallStatus.DOWNLOADED) offerRestart(activity, manager)
        }
        activity.lifecycle.addObserver(object : DefaultLifecycleObserver {
            override fun onCreate(owner: LifecycleOwner) = manager.registerListener(downloaded)
            override fun onDestroy(owner: LifecycleOwner) = manager.unregisterListener(downloaded)
            override fun onResume(owner: LifecycleOwner) {
                manager.appUpdateInfo.addOnSuccessListener(activity) { info ->
                    val prefs = Prefs.of(activity)
                    val now = System.currentTimeMillis()
                    val step = playUpdateStep(
                        info.updateAvailability(), info.isUpdateTypeAllowed(AppUpdateType.FLEXIBLE),
                        info.installStatus(), UpdateCheck.lastCheckMs(prefs), now,
                    )
                    when (step) {
                        PlayUpdateStep.NONE -> Unit
                        PlayUpdateStep.RESTART -> offerRestart(activity, manager)
                        PlayUpdateStep.ASK -> {
                            prefs.edit { put(Prefs.UPDATE_CHECK_AT, now.toString()) }
                            manager.startUpdateFlowForResult(info, launcher, AppUpdateOptions.defaultOptions(AppUpdateType.FLEXIBLE))
                        }
                    }
                }.addOnFailureListener { Log.i("Budgie", "Play update check failed: ${it.javaClass.simpleName}") }
            }
        })
    }

    private fun offerRestart(activity: ComponentActivity, manager: AppUpdateManager) {
        if (activity.isDestroyed) return
        Snackbar.make(activity.findViewById<View>(android.R.id.content), "Budgie update downloaded", Snackbar.LENGTH_INDEFINITE)
            .setAction("Restart") { manager.completeUpdate() }
            .show()
    }
}

internal enum class PlayUpdateStep { NONE, ASK, RESTART }

/**
 * What the main screen does with Play's update info: offer a restart for a downloaded update,
 * else ask to download an available one at most once a day, never while one downloads.
 */
internal fun playUpdateStep(
    availability: Int,
    flexibleAllowed: Boolean,
    installStatus: Int,
    lastAskMs: Long?,
    nowMs: Long,
): PlayUpdateStep = when {
    installStatus == InstallStatus.DOWNLOADED -> PlayUpdateStep.RESTART
    installStatus == InstallStatus.PENDING || installStatus == InstallStatus.DOWNLOADING ||
        installStatus == InstallStatus.INSTALLING -> PlayUpdateStep.NONE
    availability == UpdateAvailability.UPDATE_AVAILABLE && flexibleAllowed &&
        UpdateCheck.needsCheck(lastAskMs, nowMs) -> PlayUpdateStep.ASK
    else -> PlayUpdateStep.NONE
}
