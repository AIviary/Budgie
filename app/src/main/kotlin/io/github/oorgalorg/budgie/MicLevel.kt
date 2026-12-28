package io.github.oorgalorg.budgie

/** The microphone level of a buffer, for the singing budgie and the edge glow. */
object MicLevel {
    /** RMS of 16-bit PCM bytes mapped linearly to 0..1 (a normal speaking voice stays low; see [loudness]). */
    fun of(pcm: ByteArray, count: Int): Float {
        val samples = count / 2
        if (samples <= 0) return 0f
        var energy = 0.0
        var at = 0
        repeat(samples) {
            val value = ((pcm[at + 1].toInt() shl 8) or (pcm[at].toInt() and 0xFF)).toShort().toDouble()
            energy += value * value
            at += 2
        }
        val rms = kotlin.math.sqrt(energy / samples) / 32768.0
        return (rms * GAIN).toFloat().coerceIn(0f, 1f)
    }

    /**
     * A level from [of] on a loudness scale: decibels from [QUIET_DB] (0) to [LOUD_DB] (1). The
     * linear level leaves a normal speaking voice in the bottom quarter, so the bird barely moved
     * unless you spoke up; this puts it at about two thirds to four fifths.
     */
    fun loudness(level: Float): Float {
        if (level <= 0f) return 0f
        val db = 20.0 * kotlin.math.log10(level / GAIN)
        return ((db - QUIET_DB) / (LOUD_DB - QUIET_DB)).coerceIn(0.0, 1.0).toFloat()
    }

    /**
     * The run of digital silence in bytes after this buffer: [before] plus [count] when every byte
     * is 0, else 0. A working microphone always has some noise; exact zeros for seconds are what
     * Android delivers while a call or another app holds the microphone, or its switch is off.
     */
    fun zeroRun(pcm: ByteArray, count: Int, before: Int): Int {
        for (i in 0 until count) if (pcm[i] != 0.toByte()) return 0
        return before + count
    }

    /** 1.5 s of 16 kHz PCM16: a [zeroRun] this long is reported. */
    const val SILENCED_BYTES = 48_000

    /** True when the [zeroRun] just reached [SILENCED_BYTES], false when sound ended such a run, else null. */
    fun silencedChange(before: Int, after: Int): Boolean? = when {
        before < SILENCED_BYTES && after >= SILENCED_BYTES -> true
        before >= SILENCED_BYTES && after < SILENCED_BYTES -> false
        else -> null
    }

    private const val GAIN = 8.5
    private const val QUIET_DB = -50.0
    private const val LOUD_DB = -25.0
}
