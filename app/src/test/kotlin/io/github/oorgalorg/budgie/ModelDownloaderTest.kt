package io.github.oorgalorg.budgie

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.io.FileOutputStream
import java.nio.file.Files

class ModelDownloaderTest {

    @Test fun `extracts tar bz2 with nested files`() {
        withTempDir { tmp ->
            val archive = File(tmp, "test.tar.bz2")
            val outDir = File(tmp, "out")

            writeTarBz2(archive, mapOf(
                "mymodel/tokens.txt" to "hello\nworld",
                "mymodel/encoder.onnx" to "fake-onnx-data",
            ))

            ModelDownloader.extractTarBz2(archive, outDir)

            assertTrue(File(outDir, "mymodel").isDirectory)
            assertEquals("hello\nworld", File(outDir, "mymodel/tokens.txt").readText())
            assertEquals("fake-onnx-data", File(outDir, "mymodel/encoder.onnx").readText())
        }
    }

    @Test fun `rejects path traversal`() {
        withTempDir { tmp ->
            val archive = File(tmp, "evil.tar.bz2")
            writeTarBz2(archive, mapOf("../evil.txt" to "gotcha"))

            assertThrows(IllegalArgumentException::class.java) {
                ModelDownloader.extractTarBz2(archive, File(tmp, "out"))
            }
        }
    }

    @Test fun `only the latest requested download takes the selection, once`() {
        val (first, second) = MODEL_CATALOG
        try {
            ModelDownloader.selectWhenDone(first)
            ModelDownloader.selectWhenDone(second)
            assertEquals(second.archive, ModelDownloader.pendingSelection())
            assertFalse(ModelDownloader.takePendingSelection(first.archive))
            assertTrue(ModelDownloader.takePendingSelection(second.archive))
            assertFalse(ModelDownloader.takePendingSelection(second.archive))
            assertNull(ModelDownloader.pendingSelection())
        } finally {
            ModelDownloader.clearPendingSelection()
        }
    }

    @Test fun `picking an installed model drops the pending selection`() {
        ModelDownloader.selectWhenDone(MODEL_CATALOG.first())
        ModelDownloader.clearPendingSelection()
        assertFalse(ModelDownloader.takePendingSelection(MODEL_CATALOG.first().archive))
    }

    @Test fun `catalog has expected structure`() {
        assertTrue(MODEL_CATALOG.size >= 4)
        assertTrue(MODEL_CATALOG.all { it.archive.startsWith("sherpa-onnx-") })
        assertTrue(MODEL_CATALOG.all { it.sizeMb > 0 })
        assertEquals(MODEL_CATALOG.size, MODEL_CATALOG.map { it.archive }.distinct().size)
    }

    @Test fun `loose-file models have a url and valid checksums`() {
        for (model in MODEL_CATALOG.filter { it.files.isNotEmpty() }) {
            assertNotNull(model.name, model.baseUrl)
            assertTrue(model.name, model.files.any { it.name == "tokens.txt" || it.name.endsWith("-tokens.txt") })
            for (f in model.files) {
                assertTrue(f.name, f.size > 0)
                assertTrue(f.name, Regex("[0-9a-f]{64}").matches(f.sha256))
            }
        }
    }

    @Test fun `copyWithSha256 copies data and returns its hash`() {
        val out = java.io.ByteArrayOutputStream()
        var progress = 0L
        val sha = ModelDownloader.copyWithSha256("abc".byteInputStream(), out) { progress = it }

        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", sha)
        assertEquals("abc", out.toString())
        assertEquals(3L, progress)
    }

    @Test fun `copyWithSha256 stops when cancelled`() {
        assertThrows(DownloadCancelledException::class.java) {
            ModelDownloader.copyWithSha256("abc".byteInputStream(), java.io.ByteArrayOutputStream(), isCancelled = { true })
        }
    }

    @Test fun `extraction stops when cancelled`() {
        withTempDir { tmp ->
            val archive = File(tmp, "m.tar.bz2")
            writeTarBz2(archive, mapOf("./a.txt" to "a", "./b.txt" to "b"))
            var entries = 0
            assertThrows(DownloadCancelledException::class.java) {
                ModelDownloader.extractTarBz2(archive, File(tmp, "out")) {
                    if (++entries > 1) throw DownloadCancelledException()
                }
            }
            assertFalse(File(tmp, "out/b.txt").exists())
        }
    }

    @Test fun `rejects traversal into a sibling dir with the same prefix`() {
        withTempDir { tmp ->
            val archive = File(tmp, "evil.tar.bz2")
            writeTarBz2(archive, mapOf("../out-evil/x.txt" to "gotcha"))

            assertThrows(IllegalArgumentException::class.java) {
                ModelDownloader.extractTarBz2(archive, File(tmp, "out"))
            }
        }
    }

    @Test fun `installs an extracted archive atomically with a marker`() {
        withTempDir { tmp ->
            val archive = File(tmp, "m.tar.bz2")
            writeTarBz2(archive, mapOf(
                "./$CTC/tokens.txt" to "a",
                "./$CTC/model.int8.onnx" to "x",
            ))
            val staging = File(tmp, "staging")
            val target = File(tmp, "models/$CTC")
            ModelDownloader.extractTarBz2(archive, staging)
            ModelDownloader.installArchive(staging, CTC, target)

            assertTrue(File(target, ModelDownloader.INSTALLED_MARKER).exists())
            assertEquals("a", File(target, "tokens.txt").readText())
        }
    }

    @Test fun `refuses to install an archive without a usable model`() {
        withTempDir { tmp ->
            val staging = File(tmp, "staging/mymodel").apply { mkdirs() }
            File(staging, "encoder.onnx").writeText("partial")
            val target = File(tmp, "models/mymodel")

            assertThrows(java.io.IOException::class.java) {
                ModelDownloader.installArchive(File(tmp, "staging"), "mymodel", target)
            }
            assertFalse(target.exists())
        }
    }

    @Test fun `reserve prevents duplicate reservations until canceled`() {
        val model = Model("Test Model", "sherpa-onnx-test-reserve", 10, "★", "en", family = ModelFamily.WHISPER)
        try {
            assertTrue(ModelDownloader.reserve(model))
            assertFalse(ModelDownloader.reserve(model))
            assertEquals(DownloadState.Downloading(0f), ModelDownloader.state(model))
            assertTrue(model.archive in ModelDownloader.activeDownloads())

            ModelDownloader.cancelReservation(model)
            assertNull(ModelDownloader.state(model))
            assertTrue(ModelDownloader.reserve(model))
        } finally {
            ModelDownloader.cancelReservation(model)
        }
    }

    @Test fun `a refused foreground start leaves downloads that were already running`() {
        val running = Model("Running Model", "sherpa-onnx-test-running", 10, "★", "en", family = ModelFamily.WHISPER)
        val refused = Model("Refused Model", "sherpa-onnx-test-refused", 10, "★", "en", family = ModelFamily.WHISPER)
        try {
            assertTrue(ModelDownloader.reserve(running))
            assertTrue(ModelDownloader.reserve(refused))
            cancelRefusedForegroundStart(refused)
            assertEquals(DownloadState.Downloading(0f), ModelDownloader.state(running))
            assertNull(ModelDownloader.state(refused))
            assertTrue(running.archive in ModelDownloader.activeDownloads())
            assertFalse(refused.archive in ModelDownloader.activeDownloads())
        } finally {
            ModelDownloader.cancelReservation(running)
            ModelDownloader.cancelReservation(refused)
        }
    }

    @Test fun `summarizeDownloads handles empty, single, and concurrent states`() {
        val m1 = Model("Model A", "a", 10, "★", "en", family = ModelFamily.WHISPER)
        val m2 = Model("Model B", "b", 10, "★", "en", family = ModelFamily.WHISPER)
        val catalog = listOf(m1, m2)

        assertNull(summarizeDownloads(emptyMap(), catalog))
        assertEquals(
            DownloadNotification("Downloading Model A", 42, false),
            summarizeDownloads(mapOf("a" to DownloadState.Downloading(0.42f)), catalog)
        )
        assertEquals(
            DownloadNotification("Installing Model A", 0, true),
            summarizeDownloads(mapOf("a" to DownloadState.Extracting), catalog)
        )
        assertEquals(
            DownloadNotification("Downloading 2 models", 50, false),
            summarizeDownloads(mapOf("a" to DownloadState.Downloading(0.4f), "b" to DownloadState.Downloading(0.6f)), catalog)
        )
        assertEquals(
            DownloadNotification("Downloading 2 models", 75, false),
            summarizeDownloads(mapOf("a" to DownloadState.Downloading(0.5f), "b" to DownloadState.Extracting), catalog)
        )
        assertEquals(
            DownloadNotification("Installing 2 models", 0, true),
            summarizeDownloads(mapOf("a" to DownloadState.Extracting, "b" to DownloadState.Extracting), catalog)
        )
    }

    // -- helpers --

    private fun withTempDir(block: (File) -> Unit) {
        val tmp = Files.createTempDirectory("model-test").toFile()
        try { block(tmp) } finally { tmp.deleteRecursively() }
    }

    private fun writeTarBz2(file: File, entries: Map<String, String>) {
        TarArchiveOutputStream(BZip2CompressorOutputStream(FileOutputStream(file))).use { tar ->
            for ((name, content) in entries) {
                val bytes = content.toByteArray()
                tar.putArchiveEntry(TarArchiveEntry(name).apply { size = bytes.size.toLong() })
                tar.write(bytes)
                tar.closeArchiveEntry()
            }
        }
    }

    private companion object {
        /** The catalog's Parakeet 110M: one model.int8.onnx plus tokens.txt. */
        const val CTC = "sherpa-onnx-nemo-parakeet_tdt_ctc_110m-en-36000-int8"
    }

    @Test fun `every model says which languages it understands`() {
        assertTrue(MODEL_CATALOG.all { it.languages.isNotBlank() })
        assertTrue(MODEL_CATALOG.filter { "25 European" in it.languages }.map { it.name }.containsAll(listOf("Parakeet 0.6B", "Parakeet Ultra")))
    }

    @Test fun `loose-file models are pinned to a commit and sized correctly`() {
        for (model in MODEL_CATALOG.filter { it.files.isNotEmpty() }) {
            assertTrue(model.name, Regex("/resolve/[0-9a-f]{40}$").containsMatchIn(model.baseUrl!!))
            val mb = model.files.sumOf { it.size } / 1_000_000.0
            assertEquals(model.name, mb, model.sizeMb.toDouble(), 1.0)
        }
    }

    @Test fun `prune keeps only the files the recognizer loads`() = TestModels.withDir(
        "sherpa-onnx-whisper-base.en",
        listOf("base.en-encoder.onnx", "base.en-encoder.int8.onnx", "base.en-decoder.onnx",
            "base.en-decoder.int8.onnx", "base.en-tokens.txt", ModelDownloader.INSTALLED_MARKER),
    ) { dir ->
        File(dir, "test_wavs").mkdirs()
        File(dir, "test_wavs/0.wav").writeText("x")

        ModelDownloader.pruneUnusedFiles(dir)

        assertEquals(
            setOf("base.en-encoder.int8.onnx", "base.en-decoder.int8.onnx", "base.en-tokens.txt", ModelDownloader.INSTALLED_MARKER),
            dir.list()!!.toSet()
        )
    }

    @Test fun `the English-only Whisper is only kept for existing installs`() {
        val legacy = MODEL_CATALOG.filter { it.legacy }
        assertEquals(listOf("sherpa-onnx-whisper-base.en"), legacy.map { it.archive })
        assertTrue(MODEL_CATALOG.filter { !it.legacy && it.name.startsWith("Whisper") }.all { it.languages == "99 languages" })
    }
}
