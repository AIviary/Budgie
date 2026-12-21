package io.github.oorgalorg.budgie

import org.junit.Assert.*
import org.junit.Test

/**
 * The reader keeps whole 16-bit samples when a read returns an odd byte count (§5.8), from
 * docs/specs/03-live-transcription.md ("The reader thread"). Each step below is one read into
 * `buf` at [SampleAligner.readOffset], as the recorder would do it.
 */
internal class SampleAlignerTest {

    /** One read: [bytes] land in [buf] at the aligner's offset. Returns the whole samples, as bytes. */
    private fun SampleAligner.read(buf: ByteArray, vararg bytes: Int): List<Int> {
        bytes.forEachIndexed { k, b -> buf[readOffset + k] = b.toByte() }
        val whole = received(bytes.size)
        val used = (0 until whole).map { buf[it].toInt() }
        carry(buf)
        return used
    }

    @Test fun `even reads pass straight through`() {
        val aligner = SampleAligner()
        val buf = ByteArray(8)
        assertEquals(0, aligner.readOffset)
        assertEquals(listOf(1, 0, 2, 0), aligner.read(buf, 1, 0, 2, 0))
        assertEquals(0, aligner.readOffset)
        assertEquals(listOf(3, 0), aligner.read(buf, 3, 0))
        assertEquals(0, aligner.readOffset)
    }

    @Test fun `an odd read carries one byte, and the next read completes the sample`() {
        val aligner = SampleAligner()
        val buf = ByteArray(8)
        assertEquals(listOf(1, 0), aligner.read(buf, 1, 0, 2))
        assertEquals(1, aligner.readOffset)
        assertEquals("the stray byte waits at the front", 2, buf[0].toInt())
        assertEquals(listOf(2, 0, 3, 0), aligner.read(buf, 0, 3, 0))
        assertEquals(0, aligner.readOffset)
    }

    @Test fun `two odd reads in a row realign`() {
        val aligner = SampleAligner()
        val buf = ByteArray(8)
        assertEquals(listOf(5, 0), aligner.read(buf, 5, 0, 6))
        assertEquals(1, aligner.readOffset)
        // The stray byte plus two more: one whole sample, and a new stray byte.
        assertEquals(listOf(6, 0), aligner.read(buf, 0, 7))
        assertEquals(1, aligner.readOffset)
        assertEquals(7, buf[0].toInt())
        assertEquals(listOf(7, 0), aligner.read(buf, 0))
        assertEquals(0, aligner.readOffset)
        assertEquals(listOf(8, 0), aligner.read(buf, 8, 0))
    }

    @Test fun `a single byte is held until its sample is complete`() {
        val aligner = SampleAligner()
        val buf = ByteArray(4)
        assertEquals(emptyList<Int>(), aligner.read(buf, 9))
        assertEquals(1, aligner.readOffset)
        assertEquals(listOf(9, 1), aligner.read(buf, 1))
        assertEquals(0, aligner.readOffset)
    }
}
