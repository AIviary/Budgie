package io.github.oorgalorg.budgie

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Test recordings for the integration test: a 16-bit PCM WAV reader and a linear resampler. */
internal object TestAudio {
    /** The first channel of a 16-bit PCM WAV as floats in [-1, 1), and its sample rate. */
    fun readWav(file: File): Pair<FloatArray, Int> {
        val wav = ByteBuffer.wrap(file.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        require(wav.remaining() >= 12) { "Too short for a WAV: $file" }
        wav.position(12) // "RIFF", the size and "WAVE"
        var channelCount = 1
        var rate = Audio.SAMPLE_RATE
        while (wav.remaining() >= 8) {
            val tag = String(ByteArray(4).also { wav.get(it) }, Charsets.US_ASCII)
            val length = wav.int
            val bodyStart = wav.position()
            if (tag == "fmt ") {
                wav.getShort() // the format code; 1 is PCM
                channelCount = wav.getShort().toInt()
                rate = wav.int
            } else if (tag == "data") {
                val frameBytes = 2 * channelCount
                return FloatArray(length / frameBytes) { frame -> wav.getShort(bodyStart + frame * frameBytes) / 32768f } to rate
            }
            // Chunks are padded to an even length.
            wav.position(bodyStart + length + (length and 1))
        }
        error("No data chunk in $file")
    }

    /** [samples] at [rate], linearly interpolated to 16 kHz. */
    fun to16k(samples: FloatArray, rate: Int): FloatArray {
        if (rate == 16_000) return samples
        val count = (samples.size.toLong() * 16_000 / rate).toInt()
        val step = rate / 16_000.0
        return FloatArray(count) { i ->
            val at = i * step
            val left = minOf(at.toInt(), samples.size - 2)
            val weight = (at - left).toFloat()
            samples[left] + (samples[left + 1] - samples[left]) * weight
        }
    }

    /** [samples] read from the WAV in [variable] at 16 kHz, or null when it isn't set. */
    fun fromEnv(variable: String): FloatArray? =
        System.getenv(variable)?.let { readWav(File(it)) }?.let { (samples, rate) -> to16k(samples, rate) }
}
