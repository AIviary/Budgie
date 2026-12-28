package io.github.oorgalorg.budgie

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

/** Silence trimming, from docs/specs/03-live-transcription.md ("Silence trimming" and "Tests (JVM)"). */
internal class SilenceTrimmerTest {

    private val pad = Audio.samples(Audio.PAD_S)
    private val gap = Audio.samples(Audio.GAP_S)

    /** A recording whose sample i holds i + 1, so the output shows which samples were kept. */
    private fun recording(size: Int) = FloatArray(size) { (it + 1).toFloat() }
    private fun enc(range: IntRange) = FloatArray(range.last - range.first + 1) { (range.first + it + 1).toFloat() }

    // --- trim, with the scripted detector ---

    @Test fun `trim resets the detector before the first window`() {
        val detector = FakeDetector()
        detector.segmentOnFlush(1_000..5_999)
        assertNotNull(SilenceTrimmer.trim(detector, recording(16_000)))
        assertEquals("reset", detector.events.first())
        assertEquals(1, detector.events.count { it == "reset" })
    }

    @Test fun `trim gives whole windows only, in order, then flushes`() {
        val detector = FakeDetector()
        SilenceTrimmer.trim(detector, recording(5_000))
        assertEquals(5_000 / 512, detector.windows.size)
        detector.windows.forEachIndexed { k, window -> assertEquals((k * 512 + 1).toFloat(), window.first, 0f) }
        assertEquals(1, detector.flushes)
        assertTrue("flush comes after the last window", detector.events.indexOf("flush") > detector.events.lastIndexOf("window"))
        assertEquals("the caller gives the detector back, trim doesn't free it", 0, detector.releases)
    }

    @Test fun `trim pads, clamps and joins the speech`() {
        val detector = FakeDetector()
        detector.segment(1_000..2_999, availableAt = 12_800)
        detector.segment(20_000..29_999, availableAt = 40_000)
        // Ends in the last partial window, which isn't fed: its padding still reaches the end.
        detector.segmentOnFlush(45_000..47_500)
        val trimmed = SilenceTrimmer.trim(detector, recording(48_000))!!
        val expected = enc(0..2_999 + pad) + FloatArray(gap) +
            enc(20_000 - pad..29_999 + pad) + FloatArray(gap) +
            enc(45_000 - pad..47_999)
        assertArrayEquals(expected, trimmed, 0f)
    }

    @Test fun `trim from PCM gives the same speech as from floats`() {
        fun detector() = FakeDetector().apply {
            segment(1_000..2_999, availableAt = 12_800)
            segmentOnFlush(45_000..47_500)
        }
        // An odd byte at the end is not a sample.
        val pcm = ByteArray(2 * 48_000 + 1) { (it * 31).toByte() }
        val fromFloats = SilenceTrimmer.trim(detector(), Audio.pcmToFloats(pcm))!!
        assertArrayEquals(fromFloats, SilenceTrimmer.trim(detector(), pcm)!!, 0f)
        assertTrue(fromFloats.any { it != 0f })
    }

    @Test fun `trim without speech is null`() {
        val detector = FakeDetector()
        assertNull(SilenceTrimmer.trim(detector, recording(3 * Audio.SAMPLE_RATE)))
        assertEquals(1, detector.flushes)
    }

    @Test fun `a recording shorter than one window is null, and no window is fed`() {
        val detector = FakeDetector()
        assertNull(SilenceTrimmer.trim(detector, recording(300)))
        assertTrue(detector.windows.isEmpty())
    }

    // --- speechRanges ---

    @Test fun `speech ranges get padding on both sides, clamped to the recording`() {
        assertEquals(listOf(0..14, 90..99), SilenceTrimmer.speechRanges(listOf(3..9, 95..97), total = 100, pad = 5))
        assertEquals(listOf(40..70), SilenceTrimmer.speechRanges(listOf(50..60), total = 1_000, pad = 10))
    }

    @Test fun `speech ranges merge when they overlap or touch`() {
        assertEquals(listOf(10..40), SilenceTrimmer.speechRanges(listOf(15..20, 25..35), total = 100, pad = 5))
        assertEquals(listOf(10..50), SilenceTrimmer.speechRanges(listOf(10..50, 20..30), total = 100, pad = 0))
        // Touching: the next one starts right after the previous end.
        assertEquals(listOf(10..29), SilenceTrimmer.speechRanges(listOf(10..19, 20..29), total = 100, pad = 0))
        // One sample apart stays two ranges.
        assertEquals(listOf(10..19, 21..29), SilenceTrimmer.speechRanges(listOf(10..19, 21..29), total = 100, pad = 0))
    }

    @Test fun `speech ranges skip empty segments and sort what they get`() {
        assertEquals(listOf(30..39), SilenceTrimmer.speechRanges(listOf(IntRange.EMPTY, 30..39), total = 100, pad = 0))
        assertEquals(listOf(10..19, 60..69), SilenceTrimmer.speechRanges(listOf(60..69, 10..19), total = 100, pad = 0))
        assertTrue(SilenceTrimmer.speechRanges(listOf(), total = 100, pad = 5).isEmpty())
    }

    // --- joinRanges ---

    @Test fun `ranges are joined with zeros between them`() {
        val joined = SilenceTrimmer.joinRanges(recording(12), listOf(0..1, 5..6, 10..11), gap = 2)
        assertArrayEquals(floatArrayOf(1f, 2f, 0f, 0f, 6f, 7f, 0f, 0f, 11f, 12f), joined, 0f)
    }

    @Test fun `one range is copied without a gap, and no range gives nothing`() {
        assertArrayEquals(floatArrayOf(4f, 5f, 6f), SilenceTrimmer.joinRanges(recording(10), listOf(3..5), gap = 4), 0f)
        assertEquals(0, SilenceTrimmer.joinRanges(recording(10), listOf(), gap = 4).size)
    }

    // --- copyAsset ---

    @Test fun `the VAD model is copied once and replaces older copies`() {
        val dir = File(Files.createTempDirectory("files").toFile(), "vad")
        try {
            dir.mkdirs()
            File(dir, "silero_vad.onnx").writeText("old")
            File(dir, "silero_vad-1.onnx.tmp").writeText("half")
            var opened = 0
            val open = { opened++; "model".byteInputStream() }

            val file = SilenceTrimmer.copyAsset(dir, "silero_vad-2.onnx", open)
            assertEquals("model", file.readText())
            assertEquals(listOf("silero_vad-2.onnx"), dir.list()!!.toList())

            assertEquals(file, SilenceTrimmer.copyAsset(dir, "silero_vad-2.onnx", open))
            assertEquals(1, opened)
        } finally {
            dir.parentFile!!.deleteRecursively()
        }
    }

    @Test fun `a failed copy leaves nothing behind`() {
        val dir = File(Files.createTempDirectory("files").toFile(), "vad")
        try {
            assertThrows(java.io.IOException::class.java) {
                SilenceTrimmer.copyAsset(dir, "silero_vad-2.onnx") { throw java.io.IOException("no asset") }
            }
            assertEquals(emptyList<String>(), dir.list()!!.toList())
        } finally {
            dir.parentFile!!.deleteRecursively()
        }
    }
}
