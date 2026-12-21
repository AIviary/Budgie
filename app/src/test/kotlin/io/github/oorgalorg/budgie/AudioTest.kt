package io.github.oorgalorg.budgie

import org.junit.Assert.*
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

class AudioTest {
    @Test fun `PCM16 converts to floats and back`() {
        val pcm = byteArrayOf(0, 0, 0xFF.toByte(), 0x7F, 0, 0x80.toByte(), 0xFF.toByte(), 0xFF.toByte())
        val floats = Audio.pcmToFloats(pcm)
        assertArrayEquals(floatArrayOf(0f, 32767 / 32768f, -1f, -1 / 32768f), floats, 0f)
        assertArrayEquals(pcm, Audio.floatsToPcm(floats))
    }

    @Test fun `only the given length is converted, and an odd byte is ignored`() {
        assertEquals(1, Audio.pcmToFloats(byteArrayOf(1, 0, 2, 0), length = 2).size)
        assertEquals(1, Audio.pcmToFloats(byteArrayOf(1, 0, 2)).size)
    }

    @Test fun `PCM16 converts into a reused buffer`() {
        val dest = FloatArray(4)
        val pcm = byteArrayOf(0, 0, 0xFF.toByte(), 0x7F)
        assertSame(dest, Audio.pcmToFloats(pcm, dest = dest))
        assertEquals(0f, dest[0], 0f)
        assertEquals(32767 / 32768f, dest[1], 0f)
    }

    @Test fun `PCM16 converts a slice that starts after byte 0`() {
        val pcm = byteArrayOf(0, 0, 0xFF.toByte(), 0x7F, 0, 0x80.toByte())
        val floats = Audio.pcmToFloats(pcm, length = 4, offset = 2)
        assertArrayEquals(floatArrayOf(32767 / 32768f, -1f), floats, 0f)
    }

    @Test fun `floats outside the range are clipped`() {
        val pcm = Audio.floatsToPcm(floatArrayOf(2f, -2f))
        assertArrayEquals(floatArrayOf(32767 / 32768f, -1f), Audio.pcmToFloats(pcm), 0f)
    }

    @Test fun `floats become PCM16 cut toward zero, as uploads always were`() {
        // 0.9 of a step rounds to 0, -1.9 steps to -1 (0xFFFF), not -2.
        assertArrayEquals(byteArrayOf(0, 0, 0xFF.toByte(), 0xFF.toByte()), Audio.floatsToPcm(floatArrayOf(0.9f / 32768, -1.9f / 32768)))
        assertArrayEquals(byteArrayOf(0x02, 0x01), Audio.floatsToPcm(floatArrayOf(258.99f / 32768)))
    }

    @Test fun `a buffer too small for the samples is not used`() {
        val small = FloatArray(1)
        val pcm = byteArrayOf(4, 0, 5, 0, 6, 0)
        val floats = Audio.pcmToFloats(pcm, dest = small)
        assertNotSame(small, floats)
        assertArrayEquals(floatArrayOf(4 / 32768f, 5 / 32768f, 6 / 32768f), floats, 0f)
        assertEquals(0f, small[0], 0f)
    }

    @Test fun `the pause that ends a VAD segment is 0,6 s for live parts and trimming alike`() {
        assertEquals(0.6f, Audio.PAUSE_S, 0f)
    }

    @Test fun `seconds become samples`() {
        assertEquals(4800, Audio.samples(Audio.PAD_S))
        assertEquals(16000, Audio.samples(1f))
    }

    private fun sine(hz: Float, amplitude: Float, seconds: Float = 1f) =
        FloatArray(Audio.samples(seconds)) { amplitude * sin(2 * PI * hz * it / Audio.SAMPLE_RATE).toFloat() }

    private fun rms(samples: FloatArray, from: Int = 0): Double {
        var sum = 0.0
        for (i in from until samples.size) sum += samples[i].toDouble() * samples[i]
        return sqrt(sum / (samples.size - from))
    }

    /** [samples] through a fresh [Audio.HighPass] as PCM16; the first 0.1 s (the filter settling) is left out by callers. */
    private fun highPass(samples: FloatArray): FloatArray {
        val pcm = Audio.floatsToPcm(samples)
        Audio.HighPass().process(pcm)
        return Audio.pcmToFloats(pcm)
    }

    private val settled = Audio.samples(0.1f)

    @Test fun `the high-pass filter removes a DC offset`() {
        val out = highPass(FloatArray(Audio.SAMPLE_RATE) { 0.3f })
        assertTrue(rms(out, settled) < 0.001)
    }

    @Test fun `the high-pass filter cuts rumble below the voice`() {
        val input = sine(20f, 0.5f)
        assertTrue(rms(highPass(input), settled) < rms(input, settled) * 0.1)
    }

    @Test fun `the high-pass filter keeps speech frequencies`() {
        for (hz in listOf(200f, 1000f, 4000f)) {
            val input = sine(hz, 0.5f)
            assertEquals("$hz Hz", rms(input, settled), rms(highPass(input), settled), rms(input) * 0.03)
        }
    }

    @Test fun `the high-pass filter gives the same result buffer by buffer`() {
        val input = Audio.floatsToPcm(FloatArray(Audio.SAMPLE_RATE) { 0.2f + sine(50f, 0.3f)[it] })
        val whole = input.copyOf().also { Audio.HighPass().process(it) }
        val filter = Audio.HighPass()
        val buffered = input.copyOf()
        val buf = ByteArray(1280)
        for (start in buffered.indices step buf.size) {
            val n = minOf(buf.size, buffered.size - start)
            buffered.copyInto(buf, 0, start, start + n)
            filter.process(buf, n)
            buf.copyInto(buffered, start, 0, n)
        }
        assertArrayEquals(whole, buffered)
    }

    @Test fun `normalizing brings quiet speech to the target level`() {
        val samples = sine(300f, 0.02f)
        val gain = Audio.normalize(samples)
        assertEquals(Audio.TARGET_RMS / (0.02 / sqrt(2.0)), gain.toDouble(), 0.05)
        assertEquals(Audio.TARGET_RMS.toDouble(), rms(samples), 0.002)
    }

    @Test fun `pauses don't count toward the level`() {
        val speech = sine(300f, 0.02f)
        val withPauses = FloatArray(speech.size * 3).also { speech.copyInto(it, speech.size) }
        assertEquals(Audio.normalize(speech.copyOf()), Audio.normalize(withPauses), 0.01f)
    }

    @Test fun `short speech in a long noisy recording sets the level`() {
        // 1 s of speech in 11 s of faint noise: speech fills under 10 % of the frames.
        val speech = sine(300f, 0.02f)
        val recording = FloatArray(speech.size * 11) { i -> 0.0005f * sin(i * 0.9f) }
        speech.copyInto(recording, speech.size * 5)
        assertEquals(Audio.normalize(speech.copyOf()), Audio.normalize(recording), 0.05f)
    }

    @Test fun `a loud recording is turned down`() {
        val samples = sine(300f, 0.5f)
        assertTrue(Audio.normalize(samples) < 1f)
        assertEquals(Audio.TARGET_RMS.toDouble(), rms(samples), 0.002)
    }

    @Test fun `the gain is capped so near-silence isn't blown up`() {
        assertEquals(Audio.MAX_GAIN, Audio.normalize(sine(300f, 0.001f)), 0f)
    }

    @Test fun `peaks stay below the ceiling`() {
        val samples = sine(300f, 0.02f).also { it[100] = 0.5f }
        val gain = Audio.normalize(samples)
        assertEquals(Audio.PEAK_CEILING / 0.5f, gain, 0.001f)
        assertTrue(samples.all { kotlin.math.abs(it) <= Audio.PEAK_CEILING + 1e-6f })
    }

    @Test fun `silence and empty audio are left alone`() {
        val silence = FloatArray(Audio.SAMPLE_RATE)
        assertEquals(1f, Audio.normalize(silence), 0f)
        assertTrue(silence.all { it == 0f })
        assertEquals(1f, Audio.normalize(FloatArray(0)), 0f)
        assertEquals(1f, Audio.normalizePcm(ByteArray(Audio.SAMPLE_RATE * 2)), 0f)
        assertEquals(1f, Audio.normalizePcm(ByteArray(0)), 0f)
    }

    @Test fun `PCM normalize matches the float path`() {
        val floats = sine(300f, 0.02f)
        val pcm = Audio.floatsToPcm(floats)
        val fromFloats = floats.copyOf().also { Audio.normalize(it) }
        val gain = Audio.normalizePcm(pcm)
        assertEquals(Audio.normalize(floats.copyOf()), gain, 0.01f)
        val fromPcm = Audio.pcmToFloats(pcm)
        assertEquals(rms(fromFloats), rms(fromPcm), 0.002)
    }
}
