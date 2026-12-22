package io.github.oorgalorg.budgie

import android.content.Context

/** The vibration patterns: distinct, because the thumb covers the button. */
enum class Haptic { CLICK, CLEANUP, DISCARD, TICK, WARNING }

/**
 * Plays [Haptic]s when [enabled] says so, as accessibility feedback so the system's touch
 * vibration setting doesn't mute them (docs/specs/05-button-and-arc.md, "Vibrations").
 */
class Haptics(private val context: Context, private val enabled: () -> Boolean) {
    fun play(kind: Haptic): Unit = TODO("PR 5")
}
