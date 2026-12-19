package com.evilknivel.phonewhisper

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SilenceTrimmerTest {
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

    @Test fun `pads, clamps and merges speech ranges`() {
        assertEquals(
            listOf(0..35, 60..90),
            SilenceTrimmer.speechRanges(listOf(70..80, 5..20, 15..25), total = 100, pad = 10)
        )
        assertEquals(emptyList<IntRange>(), SilenceTrimmer.speechRanges(emptyList(), 100, 10))
    }

    @Test fun `joins ranges with a gap of silence`() {
        val samples = FloatArray(10) { it.toFloat() }
        val joined = SilenceTrimmer.joinRanges(samples, listOf(1..2, 7..8), gap = 3)
        assertArrayEquals(floatArrayOf(1f, 2f, 0f, 0f, 0f, 7f, 8f), joined, 0f)
    }
}
