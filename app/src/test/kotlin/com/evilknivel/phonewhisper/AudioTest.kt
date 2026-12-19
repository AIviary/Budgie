package com.evilknivel.phonewhisper

import org.junit.Assert.*
import org.junit.Test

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

    @Test fun `floats outside the range are clipped`() {
        val pcm = Audio.floatsToPcm(floatArrayOf(2f, -2f))
        assertArrayEquals(floatArrayOf(32767 / 32768f, -1f), Audio.pcmToFloats(pcm), 0f)
    }

    @Test fun `seconds become samples`() {
        assertEquals(4800, Audio.samples(Audio.PAD_S))
        assertEquals(16000, Audio.samples(1f))
    }
}
