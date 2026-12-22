package io.github.oorgalorg.budgie

import android.content.Context
import android.media.AudioAttributes
import android.os.Build
import android.os.VibrationAttributes
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.util.Log

/** The vibration patterns: distinct, because the thumb covers the button. */
enum class Haptic { CLICK, CLEANUP, DISCARD, TICK, WARNING }

/**
 * Plays [Haptic]s when [enabled] says so, as accessibility feedback so the system's touch
 * vibration setting doesn't mute them (docs/specs/05-button-and-arc.md, "Vibrations").
 */
class Haptics(private val context: Context, private val enabled: () -> Boolean) {

    /** Null on a phone without one; asked once, not on every vibration. */
    private val vibrator: Vibrator? by lazy {
        val found = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            context.getSystemService(VibratorManager::class.java)?.defaultVibrator
        } else {
            context.getSystemService(Vibrator::class.java)
        }
        found?.takeIf { it.hasVibrator() }
    }

    fun play(kind: Haptic) {
        if (!enabled()) return
        val target = vibrator ?: return
        val effect = when (kind) {
            Haptic.CLICK -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_CLICK)
            Haptic.CLEANUP -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_DOUBLE_CLICK)
            Haptic.DISCARD -> VibrationEffect.createOneShot(DISCARD_MS, VibrationEffect.DEFAULT_AMPLITUDE)
            Haptic.TICK -> VibrationEffect.createPredefined(VibrationEffect.EFFECT_TICK)
            Haptic.WARNING -> VibrationEffect.createWaveform(WARNING_TIMINGS, -1)
        }
        try {
            // Without a usage Android files short effects under touch feedback, which the system's
            // touch vibration switch (often off) silences.
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                target.vibrate(effect, VibrationAttributes.createForUsage(VibrationAttributes.USAGE_ACCESSIBILITY))
            } else {
                vibrateBefore13(target, effect)
            }
        } catch (e: RuntimeException) {
            Log.w("Budgie", "Vibration failed: ${e.javaClass.simpleName}")
        }
    }

    /** Android 11–12: the older call, with the accessibility usage as audio attributes. */
    @Suppress("DEPRECATION")
    private fun vibrateBefore13(target: Vibrator, effect: VibrationEffect) {
        val usage = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANCE_ACCESSIBILITY).build()
        target.vibrate(effect, usage)
    }

    private companion object {
        const val DISCARD_MS = 180L
        /** Off, then three 70 ms pulses 90 ms apart. */
        val WARNING_TIMINGS = longArrayOf(0, 70, 90, 70, 90, 70)
    }
}
