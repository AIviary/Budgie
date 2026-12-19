package com.evilknivel.phonewhisper

/** The audio format Budgie records in (16 kHz mono PCM16) and the shared silence-trimming lengths. */
object Audio {
    const val SAMPLE_RATE = 16000
    /** Speech keeps this much context on both sides when silence is cut out. */
    const val PAD_S = 0.3f
    /** The pause put between speech segments that are joined. */
    const val GAP_S = 0.2f

    /** [s] seconds as a number of samples. */
    fun samples(s: Float) = (s * SAMPLE_RATE).toInt()

    /** The first [length] bytes of little-endian PCM16 as floats in [-1, 1). */
    fun pcmToFloats(pcm: ByteArray, length: Int = pcm.size): FloatArray {
        val samples = FloatArray(length / 2)
        for (i in samples.indices) {
            val lo = pcm[i * 2].toInt() and 0xFF
            val hi = pcm[i * 2 + 1].toInt()
            samples[i] = ((hi shl 8) or lo).toShort().toFloat() / 32768f
        }
        return samples
    }

    /** Floats back to little-endian PCM16, clipped to its range. */
    fun floatsToPcm(samples: FloatArray): ByteArray {
        val out = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val v = (samples[i] * 32768f).toInt().coerceIn(-32768, 32767)
            out[i * 2] = (v and 0xFF).toByte()
            out[i * 2 + 1] = (v shr 8 and 0xFF).toByte()
        }
        return out
    }
}
