package io.github.oorgalorg.budgie

import okio.Buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

// docs/specs/09-service-and-final-check.md, "WAV container".
class WavWriterTest() {

    /** "52 49 …" as bytes. */
    private fun hex(text: String): ByteArray =
        text.split(' ').filter { it.isNotEmpty() }.map { it.toInt(16).toByte() }.toByteArray()

    /** What [body] writes, in one array. */
    private fun written(body: okhttp3.RequestBody): ByteArray {
        val sink = Buffer()
        body.writeTo(sink)
        return sink.readByteArray()
    }

    /** The little-endian number of [size] bytes at [at]. */
    private fun littleEndian(bytes: ByteArray, at: Int, size: Int): Long {
        var value = 0L
        for (i in size - 1 downTo 0) value = (value shl 8) or (bytes[at + i].toLong() and 0xFF)
        return value
    }

    @Test fun `the header is 44 bytes`() {
        assertEquals(44, WavWriter.HEADER_SIZE)
        assertEquals(WavWriter.HEADER_SIZE, WavWriter.header(1234).size)
    }

    @Test fun `the header for 100 bytes of PCM, byte by byte`() {
        val golden = hex(
            "52 49 46 46 88 00 00 00 57 41 56 45 66 6d 74 20 10 00 00 00 01 00 01 00 " +
                "80 3e 00 00 00 7d 00 00 02 00 10 00 64 61 74 61 64 00 00 00",
        )
        assertArrayEquals(golden, WavWriter.header(100))
    }

    @Test fun `ten minutes of PCM have their sizes at 4 and 40`() {
        val header = WavWriter.header(19_200_000)
        assertArrayEquals(hex("24 f8 24 01"), header.copyOfRange(4, 8))
        assertArrayEquals(hex("00 f8 24 01"), header.copyOfRange(40, 44))
    }

    @Test fun `the fields follow the recording format`() {
        val header = WavWriter.header(320)
        assertEquals("RIFF", header.decodeToString(0, 4))
        assertEquals("WAVE", header.decodeToString(8, 12))
        assertEquals("fmt ", header.decodeToString(12, 16))
        assertEquals("data", header.decodeToString(36, 40))
        assertEquals(16L, littleEndian(header, 16, 4))
        assertEquals(1L, littleEndian(header, 20, 2))
        assertEquals(1L, littleEndian(header, 22, 2))
        assertEquals(Audio.SAMPLE_RATE.toLong(), littleEndian(header, 24, 4))
        assertEquals(Audio.SAMPLE_RATE * 2L, littleEndian(header, 28, 4))
        assertEquals(2L, littleEndian(header, 32, 2))
        assertEquals(16L, littleEndian(header, 34, 2))
        assertEquals(356L, littleEndian(header, 4, 4))
        assertEquals(320L, littleEndian(header, 40, 4))
    }

    @Test fun `no PCM gives sizes 36 and 0`() {
        val header = WavWriter.header(0)
        assertEquals(WavWriter.HEADER_SIZE, header.size)
        assertEquals(36L, littleEndian(header, 4, 4))
        assertEquals(0L, littleEndian(header, 40, 4))
    }

    @Test fun `the largest size still fits the RIFF field`() {
        val largest = Int.MAX_VALUE - 36
        val header = WavWriter.header(largest)
        assertEquals(Int.MAX_VALUE.toLong(), littleEndian(header, 4, 4))
        assertEquals(largest.toLong(), littleEndian(header, 40, 4))
    }

    @Test fun `a size that doesn't fit is refused`() {
        assertThrows(IllegalArgumentException::class.java) { WavWriter.header(-1) }
        assertThrows(IllegalArgumentException::class.java) { WavWriter.header(Int.MIN_VALUE) }
        assertThrows(IllegalArgumentException::class.java) { WavWriter.header(Int.MAX_VALUE - 35) }
        assertThrows(IllegalArgumentException::class.java) { WavWriter.header(Int.MAX_VALUE) }
    }

    @Test fun `the body is the header and then the PCM`() {
        val pcm = ByteArray(1000) { (it * 7).toByte() }
        val body = WavWriter.requestBody(pcm)
        assertEquals("audio/wav", body.contentType().toString())
        assertEquals(44L + 1000L, body.contentLength())
        assertArrayEquals(WavWriter.header(1000) + pcm, written(body))
    }

    @Test fun `the body can be written again, and the PCM stays as it was`() {
        val pcm = ByteArray(321) { (255 - it).toByte() }
        val before = pcm.copyOf()
        val body = WavWriter.requestBody(pcm)
        assertFalse(body.isOneShot())
        val first = written(body)
        val second = written(body)
        assertArrayEquals(first, second)
        assertArrayEquals(before, pcm)
        assertEquals(body.contentLength(), first.size.toLong())
    }

    @Test fun `an empty recording writes just the header`() {
        val body = WavWriter.requestBody(ByteArray(0))
        assertEquals(44L, body.contentLength())
        assertArrayEquals(WavWriter.header(0), written(body))
    }
}
