package com.evilknivel.phonewhisper

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs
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
        val samples = audio(20f)
        assertEquals(listOf(samples.indices), WhisperChunks.split(samples, rate))
    }

    @Test fun `long audio is cut in its pauses`() {
        val samples = audio(70f, listOf(24.0f..24.5f, 47.0f..47.5f))
        val chunks = WhisperChunks.split(samples, rate)
        assertCovers(samples, chunks)
        assertEquals(3, chunks.size)
        assertTrue(abs(chunks[0].last / rate.toFloat() - 24.25f) < 0.3f)
        assertTrue(abs(chunks[1].last / rate.toFloat() - 47.25f) < 0.3f)
    }

    @Test fun `audio without pauses is still cut below the limit`() {
        val samples = audio(95f)
        val chunks = WhisperChunks.split(samples, rate)
        assertCovers(samples, chunks)
        assertEquals(4, chunks.size)
    }

    @Test fun `a pause too early for the search window is not used`() {
        val samples = audio(40f, listOf(5.0f..5.5f))
        val chunks = WhisperChunks.split(samples, rate)
        assertCovers(samples, chunks)
        assertTrue(chunks[0].count() >= (WhisperChunks.MAX_S - WhisperChunks.SEARCH_S) * rate)
    }
}
