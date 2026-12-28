package io.github.oorgalorg.budgie

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The audio format Budgie records in (16 kHz mono PCM16), the shared silence-trimming lengths, and
 * the "Even out the sound" steps: a high-pass filter while recording ([HighPass]) and a level
 * adjustment before transcription ([normalize]).
 */
object Audio {
    const val SAMPLE_RATE = 16000
    /** Speech keeps this much context on both sides when silence is cut out. */
    const val PAD_S = 0.3f
    /** The pause put between speech segments that are joined. */
    const val GAP_S = 0.2f
    /**
     * The pause that ends a speech segment, for the live parts and for trimming alike: a little
     * longer than the pause between words.
     */
    const val PAUSE_S = 0.6f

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

    /**
     * Little-endian PCM16 as floats in [-1, 1). Reads [length] bytes from [offset].
     * [dest] is reused when it is large enough; the result may be longer than [length] / 2.
     */
    fun pcmToFloats(
        pcm: ByteArray,
        length: Int = pcm.size,
        dest: FloatArray? = null,
        offset: Int = 0,
    ): FloatArray {
        val count = length / 2
        val out = if (dest != null && dest.size >= count) dest else FloatArray(count)
        var at = offset
        for (i in 0 until count) {
            val word = (pcm[at + 1].toInt() shl 8) or (pcm[at].toInt() and 0xFF)
            out[i] = word.toShort() * PCM_STEP
            at += 2
        }
        return out
    }

    /** Sample [index] of little-endian PCM16 as a float in [-1, 1). */
    fun pcmSample(pcm: ByteArray, index: Int): Float =
        ((pcm[2 * index + 1].toInt() shl 8) or (pcm[2 * index].toInt() and 0xFF)).toShort() * PCM_STEP

    /**
     * Floats back to little-endian PCM16, clipped to its range. Values are cut toward zero, as
     * uploads always were, so a round trip of [pcmToFloats] output gives the same bytes.
     */
    fun floatsToPcm(samples: FloatArray): ByteArray {
        val out = ByteArray(samples.size * 2)
        var at = 0
        for (sample in samples) {
            val word = (sample * 32768f).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            out[at] = word.toByte()
            out[at + 1] = (word shr 8).toByte()
            at += 2
        }
        return out
    }

    /** One step of PCM16 as a float: dividing by 32768 and multiplying by this are exact alike. */
    private const val PCM_STEP = 1f / 32768f

    /**
     * Brings the speech in [samples] to [TARGET_RMS], in place, and returns the gain applied. The
     * level is the RMS of the 20 ms frames within 20 dB of the 98th-percentile frame, so pauses
     * don't lower it and a click or tap doesn't raise it. The gain is at most [MAX_GAIN] and keeps
     * the highest peak at or below [PEAK_CEILING]; a loud recording is turned down.
     */
    fun normalize(samples: FloatArray): Float {
        if (samples.isEmpty()) return 1f
        var peak = 0f
        for (v in samples) peak = maxOf(peak, abs(v))
        val gain = gainFor(frameEnergies(samples.size) { i -> samples[i].toDouble() }, peak)
        if (gain != 1f) for (i in samples.indices) samples[i] *= gain
        return gain
    }

    /**
     * [normalize] for little-endian PCM16, in place. Cloud uploads with trim off skip the
     * float round trip. Returns the gain applied.
     */
    fun normalizePcm(pcm: ByteArray, length: Int = pcm.size): Float {
        val count = length / 2
        if (count == 0) return 1f
        fun sample(i: Int): Int {
            val lo = pcm[i * 2].toInt() and 0xFF
            val hi = pcm[i * 2 + 1].toInt()
            return ((hi shl 8) or lo).toShort().toInt()
        }
        var peak = 0f
        for (i in 0 until count) peak = maxOf(peak, abs(sample(i) / 32768f))
        val gain = gainFor(frameEnergies(count) { i -> sample(i) / 32768.0 }, peak)
        if (gain == 1f) return 1f
        for (i in 0 until count) {
            val v = (sample(i) * gain).toInt().coerceIn(-32768, 32767)
            pcm[i * 2] = (v and 0xFF).toByte()
            pcm[i * 2 + 1] = (v shr 8 and 0xFF).toByte()
        }
        return gain
    }

    /** Inline: called once per sample, and a lambda object would box every index and value. */
    private inline fun frameEnergies(count: Int, value: (Int) -> Double): DoubleArray {
        val frame = samples(LEVEL_FRAME_S)
        return DoubleArray((count + frame - 1) / frame) { f ->
            val start = f * frame
            val end = minOf(start + frame, count)
            var sum = 0.0
            for (i in start until end) {
                val v = value(i)
                sum += v * v
            }
            sum / (end - start)
        }
    }

    private fun gainFor(energies: DoubleArray, peak: Float): Float {
        // The loud reference is the 98th-percentile frame (as in WhisperChunks), and at least the
        // third loudest, so a click across two frames isn't it. With the 90th percentile, speech
        // in under a tenth of the frames (trim off, long pauses) left a noise frame as the
        // reference: the pauses then counted as speech and the gain came out too high.
        val last = energies.size - 1
        val reference = energies.sortedArray()[minOf(last * 98 / 100, last - 2).coerceAtLeast(last * 9 / 10)]
        if (reference < SILENT_ENERGY) return 1f
        var sum = 0.0
        var count = 0
        for (e in energies) if (e >= reference * ACTIVE_RATIO) { sum += e; count++ }
        val rms = sqrt(sum / count).toFloat()
        return minOf(TARGET_RMS / rms, MAX_GAIN, PEAK_CEILING / peak.coerceAtLeast(1e-12f))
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
