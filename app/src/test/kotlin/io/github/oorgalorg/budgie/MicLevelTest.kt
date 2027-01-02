package io.github.oorgalorg.budgie

import org.junit.Assert.*
import org.junit.Test

class MicLevelTest {
    /** [count] samples of the constant [value], as little-endian PCM16. */
    private fun constant(value: Int, count: Int) = ByteArray(count * 2).also { bytes ->
        for (i in 0 until count) {
            bytes[2 * i] = (value and 0xFF).toByte()
            bytes[2 * i + 1] = (value shr 8).toByte()
        }
    }

    @Test fun `a run of zeros grows buffer by buffer and ends at the first sound`() {
        val zeros = ByteArray(3200)
        assertEquals(3200, MicLevel.zeroRun(zeros, 3200, 0))
        assertEquals(6400, MicLevel.zeroRun(zeros, 3200, 3200))
        // Only the bytes that were read count.
        val noisyTail = ByteArray(3200).also { it[3199] = 1 }
        assertEquals(6400, MicLevel.zeroRun(noisyTail, 3198, 3202))
        assertEquals(0, MicLevel.zeroRun(noisyTail, 3200, 6400))
    }

    @Test fun `the message shows once at the limit and goes when sound returns`() {
        val limit = MicLevel.SILENCED_BYTES
        assertEquals(true, MicLevel.silencedChange(limit - 3200, limit))
        assertNull("still silent: shown already", MicLevel.silencedChange(limit, limit + 3200))
        assertEquals(false, MicLevel.silencedChange(limit + 3200, 0))
        assertNull("a short gap was never shown", MicLevel.silencedChange(limit - 3200, 0))
        assertNull(MicLevel.silencedChange(0, 3200))
    }

    @Test fun `a silent buffer has level 0`() {
        assertEquals(0f, MicLevel.of(constant(0, 400), 800), 0f)
    }

    @Test fun `half of full scale already saturates`() {
        assertEquals(1f, MicLevel.of(constant(16_384, 400), 800), 0f)
        assertEquals(1f, MicLevel.of(constant(-16_384, 400), 800), 0f)
    }

    @Test fun `a louder sample gives a higher level until the scale saturates`() {
        val quiet = MicLevel.of(constant(256, 320), 640)
        val louder = MicLevel.of(constant(512, 320), 640)
        assertTrue(quiet > 0f && quiet < 1f)
        assertEquals(quiet * 2, louder, 1e-5f)
        assertEquals("the sign doesn't matter", quiet, MicLevel.of(constant(-256, 320), 640), 1e-6f)
        // Only the first count bytes are read.
        val partly = constant(256, 10) + constant(16_384, 10)
        assertEquals(quiet, MicLevel.of(partly, 20), 1e-6f)
    }

    @Test fun `an odd count leaves out the last byte`() {
        // One whole sample of 256, then the low byte of a loud one.
        val pcm = byteArrayOf(0x00, 0x01, 0x00, 0x40)
        assertEquals(MicLevel.of(pcm, 2), MicLevel.of(pcm, 3), 1e-6f)
    }

    @Test fun `no whole sample gives 0`() {
        assertEquals(0f, MicLevel.of(ByteArray(0), 0), 0f)
        assertEquals(0f, MicLevel.of(byteArrayOf(0x7F), 1), 0f)
    }

    @Test fun `loudness puts a speaking voice well up the scale`() {
        fun levelAt(db: Double) = MicLevel.of(constant((Math.pow(10.0, db / 20) * 32768).toInt().coerceAtLeast(1), 320), 640)
        assertEquals(0f, MicLevel.loudness(0f), 0f)
        assertEquals(0f, MicLevel.loudness(levelAt(-60.0)), 0f) // a quiet room
        val voice = MicLevel.loudness(levelAt(-30.0))
        assertTrue("a normal voice is well up the scale: $voice", voice > 0.5f)
        assertEquals(1f, MicLevel.loudness(1f), 0f)
        assertTrue(MicLevel.loudness(levelAt(-40.0)) < MicLevel.loudness(levelAt(-35.0)))
    }
}
