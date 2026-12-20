package io.github.oorgalorg.budgie

import org.junit.Assert.*
import org.junit.Test

class WavWriterTest {

    @Test fun `the header is 44 bytes of RIFF WAVE for 16 kHz mono 16-bit`() {
        val wav = WavWriter.header(0)
        assertEquals(44, wav.size)
        assertEquals("RIFF", String(wav.copyOfRange(0, 4)))
        assertEquals("WAVE", String(wav.copyOfRange(8, 12)))
        assertEquals(16000, readInt(wav, 24))
        assertEquals(32000, readInt(wav, 28)) // byte rate: 16000 * 1 * 2
    }

    @Test fun `the size fields follow the PCM length`() {
        val wav = WavWriter.header(100)
        assertEquals(36 + 100, readInt(wav, 4))
        assertEquals(100, readInt(wav, 40))
    }

    @Test fun `pcm data appended after header`() {
        val pcm = byteArrayOf(1, 2, 3, 4)
        val wav = wavFile(pcm)
        assertEquals(48, wav.size)
        assertArrayEquals(pcm, wav.copyOfRange(44, 48))
    }

    private fun readInt(buf: ByteArray, off: Int): Int =
        (buf[off].toInt() and 0xFF) or
        ((buf[off + 1].toInt() and 0xFF) shl 8) or
        ((buf[off + 2].toInt() and 0xFF) shl 16) or
        ((buf[off + 3].toInt() and 0xFF) shl 24)

    @Test fun `the upload body is the header and then the PCM`() {
        val pcm = ByteArray(1000) { it.toByte() }
        val body = WavWriter.requestBody(pcm)
        val written = okio.Buffer().also { body.writeTo(it) }.readByteArray()
        assertArrayEquals(WavWriter.header(pcm.size) + pcm, written)
        assertEquals(written.size.toLong(), body.contentLength())
        assertEquals("audio/wav", body.contentType().toString())
    }
}

/** The whole WAV file as the app uploads it, in one array. */
internal fun wavFile(pcm: ByteArray): ByteArray =
    okio.Buffer().also { WavWriter.requestBody(pcm).writeTo(it) }.readByteArray()
