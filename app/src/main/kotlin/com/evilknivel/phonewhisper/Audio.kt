package com.evilknivel.phonewhisper

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The audio format Budgie records in (16 kHz mono PCM16), the shared silence-trimming lengths, and
 * the "Clean up audio" steps: a high-pass filter while recording ([HighPass]) and a level
 * adjustment before transcription ([normalize]).
 */
object Audio {
    const val SAMPLE_RATE = 16000
    /** Speech keeps this much context on both sides when silence is cut out. */
    const val PAD_S = 0.3f
    /** The pause put between speech segments that are joined. */
    const val GAP_S = 0.2f

    /** Below the voice: rumble, handling thumps, wind pops and DC offset. */
    const val HIGH_PASS_HZ = 80f
    /** The speech level [normalize] aims for: -20 dBFS RMS. */
    const val TARGET_RMS = 0.1f
    /** The most [normalize] turns a recording up (+20 dB), so near-silence isn't blown up into noise. */
    const val MAX_GAIN = 10f
    /** [normalize] keeps peaks at or below -1 dBFS, so nothing clips. */
    const val PEAK_CEILING = 0.891f
    /** The frame length over which [normalize] measures the level. */
    private const val LEVEL_FRAME_S = 0.02f
    /** Frames more than 20 dB below the loud ones (pauses, the gaps between joined segments) don't count. */
    private const val ACTIVE_RATIO = 0.01
    /** A frame energy (mean square) below about -100 dBFS: digital silence, nothing to adjust. */
    private const val SILENT_ENERGY = 1e-10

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

    /**
     * Brings the speech in [samples] to [TARGET_RMS], in place, and returns the gain applied. The
     * level is the RMS of the 20 ms frames within 20 dB of the 90th-percentile frame, so pauses
     * don't lower it and a click or tap doesn't raise it. The gain is at most [MAX_GAIN] and keeps
     * the highest peak at or below [PEAK_CEILING]; a loud recording is turned down.
     */
    fun normalize(samples: FloatArray): Float {
        if (samples.isEmpty()) return 1f
        val frame = samples(LEVEL_FRAME_S)
        val energies = DoubleArray((samples.size + frame - 1) / frame) { f ->
            val start = f * frame
            val end = minOf(start + frame, samples.size)
            var sum = 0.0
            for (i in start until end) sum += samples[i].toDouble() * samples[i]
            sum / (end - start)
        }
        val reference = energies.sorted()[(energies.size - 1) * 9 / 10]
        if (reference < SILENT_ENERGY) return 1f
        var sum = 0.0
        var count = 0
        for (e in energies) if (e >= reference * ACTIVE_RATIO) { sum += e; count++ }
        val rms = sqrt(sum / count).toFloat()
        var peak = 0f
        for (v in samples) peak = maxOf(peak, abs(v))
        val gain = minOf(TARGET_RMS / rms, MAX_GAIN, PEAK_CEILING / peak)
        for (i in samples.indices) samples[i] *= gain
        return gain
    }

    /**
     * A second-order Butterworth high-pass at [cutoffHz] (RBJ biquad). It keeps its state between
     * calls, so a recording is filtered buffer by buffer as it comes in: use one per recording.
     * Not thread-safe.
     */
    class HighPass(cutoffHz: Float = HIGH_PASS_HZ, sampleRate: Int = SAMPLE_RATE) {
        private val b0: Double
        private val b1: Double
        private val b2: Double
        private val a1: Double
        private val a2: Double
        private var x1 = 0.0
        private var x2 = 0.0
        private var y1 = 0.0
        private var y2 = 0.0

        init {
            val w0 = 2 * PI * cutoffHz / sampleRate
            val alpha = sin(w0) / (2 * sqrt(0.5)) // Q = 1/sqrt(2): Butterworth, no peak at the cutoff
            val a0 = 1 + alpha
            b0 = (1 + cos(w0)) / 2 / a0
            b1 = -(1 + cos(w0)) / a0
            b2 = b0
            a1 = -2 * cos(w0) / a0
            a2 = (1 - alpha) / a0
        }

        private fun next(x: Double): Double {
            val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x
            y2 = y1; y1 = y
            return y
        }

        /** Filters the first [length] bytes of little-endian PCM16 in [pcm] in place, clipped to its range. */
        fun process(pcm: ByteArray, length: Int = pcm.size) {
            for (i in 0 until length / 2) {
                val lo = pcm[i * 2].toInt() and 0xFF
                val hi = pcm[i * 2 + 1].toInt()
                val v = next(((hi shl 8) or lo).toShort().toDouble()).roundToInt().coerceIn(-32768, 32767)
                pcm[i * 2] = (v and 0xFF).toByte()
                pcm[i * 2 + 1] = (v shr 8 and 0xFF).toByte()
            }
        }
    }
}
