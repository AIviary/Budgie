package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.sin

class WhisperChunksTest {
    private val rate = 16000

    /** A tone ("speech") of [seconds], with silence over each range in [pauses] (in seconds). */
    private fun audio(seconds: Float, pauses: List<ClosedFloatingPointRange<Float>> = emptyList()) =
        FloatArray((seconds * rate).toInt()) { i ->
            val t = i.toFloat() / rate
            if (pauses.any { t in it }) 0f else 0.3f * sin(i * 0.1f)
        }

    private fun assertCovers(samples: FloatArray, chunks: List<IntRange>) {
        assertEquals(0, chunks.first().first)
        assertEquals(samples.size - 1, chunks.last().last)
        chunks.zipWithNext { a, b -> assertEquals(a.last + 1, b.first) }
        chunks.forEach { assertTrue("chunk too long: ${it.count()}", it.count() <= WhisperChunks.MAX_S * rate) }
    }

    @Test fun `short audio is one piece`() {
        val samples = audio(5f)
        assertEquals(listOf(samples.indices), WhisperChunks.split(samples, rate))
    }

    @Test fun `long audio is cut in its pauses`() {
        // Speech, then a 1 s pause, repeated: the same pattern as the long Whisper integration test.
        val pauses = (0 until 6).map { i ->
            val start = 3.8f + i * 4.8f
            start..(start + 1f)
        }
        val samples = audio(28.8f, pauses)
        val chunks = WhisperChunks.split(samples, rate)
        assertCovers(samples, chunks)
        assertTrue("expected a cut in each pause, got ${chunks.size}", chunks.size >= 5)
        chunks.dropLast(1).forEach { chunk ->
            val cut = (chunk.last + 1) / rate.toFloat()
            assertTrue("cut $cut is not in a pause", pauses.any { cut in it })
        }
    }

    @Test fun `audio without pauses is still cut below the limit`() {
        val samples = audio(30f)
        val chunks = WhisperChunks.split(samples, rate)
        assertCovers(samples, chunks)
        assertTrue(chunks.size >= 4)
    }

    @Test fun `a pause too early for the search window is not used`() {
        val samples = audio(16f, listOf(2.0f..3.0f))
        val chunks = WhisperChunks.split(samples, rate)
        assertCovers(samples, chunks)
        assertTrue(chunks[0].count() >= (WhisperChunks.MAX_S - WhisperChunks.SEARCH_S) * rate)
        val firstCut = (chunks[0].last + 1) / rate.toFloat()
        assertTrue("early pause was used: $firstCut", firstCut > 3.5f)
    }

    @Test fun `a short dip inside a sentence is not a pause`() {
        // A 1 s pause sits in the search window; the 0.2 s dips must not win over it.
        val samples = audio(12f, listOf(4.0f..4.2f, 5.5f..6.5f))
        val chunks = WhisperChunks.split(samples, rate)
        assertCovers(samples, chunks)
        val firstCut = (chunks[0].last + 1) / rate.toFloat()
        assertTrue("cut $firstCut missed the pause", firstCut in 5.5f..6.5f)
    }

    @Test fun `the last piece is not a sliver`() {
        // 7.4 s of speech without a pause: the cut must leave at least MIN_TAIL_S for the last piece.
        val samples = audio(7.4f)
        val chunks = WhisperChunks.split(samples, rate)
        assertCovers(samples, chunks)
        assertTrue("last piece ${chunks.last().count()}", chunks.last().count() >= WhisperChunks.MIN_TAIL_S * rate)
    }

    @Test fun `a silent last piece is skipped`() {
        // Speech until 6.8 s, then silence: the silent tail is not decoded.
        val samples = audio(8.5f, listOf(6.8f..9f))
        val pieces = WhisperChunks.pieces(samples, rate)
        assertTrue(pieces.isNotEmpty())
        pieces.forEach { piece ->
            assertTrue("silent piece $piece", (piece.first..piece.last).any { samples[it] != 0f })
        }
    }

    @Test fun `soft speech after loud speech is still decoded`() {
        // Loud speech, a pause, then speech 30 dB softer: far below 5 % of the loud frames'
        // energy, but not silence.
        val samples = audio(12f, listOf(6.0f..6.8f))
        val soft = (6.8f * rate).toInt()
        for (i in soft until samples.size) samples[i] = 0.01f * sin(i * 0.1f)
        val pieces = WhisperChunks.pieces(samples, rate)
        assertEquals(2, pieces.size)
        assertEquals(WhisperChunks.split(samples, rate), pieces)
        assertTrue("the soft piece starts in the pause", pieces[1].first / rate.toFloat() in 6.0f..6.8f)
    }

    @Test fun `a piece of faint noise is skipped`() {
        // The tail holds only noise below -60 dBFS: nothing to decode.
        val samples = audio(8.5f, listOf(6.8f..9f))
        for (i in (6.8f * rate).toInt() until samples.size) samples[i] = 0.0005f * sin(i * 0.7f)
        val pieces = WhisperChunks.pieces(samples, rate)
        assertEquals(1, pieces.size)
        assertEquals(0, pieces[0].first)
    }

    @Test fun `all pieces are kept when every one holds sound`() {
        val samples = audio(30f)
        assertEquals(WhisperChunks.split(samples, rate), WhisperChunks.pieces(samples, rate))
    }

    @Test fun `a click does not hide a pause`() {
        // One frame-long click far above the speech must not turn soft speech into a pause.
        val samples = audio(12f, listOf(5.5f..6.5f))
        for (i in 0 until 800) samples[rate + i] = 1f
        val chunks = WhisperChunks.split(samples, rate)
        assertCovers(samples, chunks)
        val firstCut = (chunks[0].last + 1) / rate.toFloat()
        assertTrue("cut $firstCut missed the pause", firstCut in 5.5f..6.5f)
    }
}
