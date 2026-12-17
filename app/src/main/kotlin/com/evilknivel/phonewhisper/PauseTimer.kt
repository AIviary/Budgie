package com.evilknivel.phonewhisper

/**
 * Ends a voice-input recording once [pauseSamples] in a row had no speech (silence before the
 * first word counts too, as with Google's voice typing). [pauseSamples] 0 never ends it.
 */
class PauseTimer(private val pauseSamples: Long) {
    private var silent = 0L

    /** Feed each chunk of [samples] with whether speech was heard in it; true once the pause is long enough. */
    fun update(speech: Boolean, samples: Int): Boolean {
        if (pauseSamples <= 0) return false
        silent = if (speech) 0 else silent + samples
        return silent >= pauseSamples
    }
}
