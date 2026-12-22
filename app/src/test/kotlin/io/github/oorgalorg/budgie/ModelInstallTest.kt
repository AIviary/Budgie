package io.github.oorgalorg.budgie

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.LinkOption

/** Copy, extract, install, prune and the space rules (docs/specs/04-models-and-downloads.md). */
internal class ModelInstallTest {
    private val root: File = Files.createTempDirectory("install").toFile()

    @After fun cleanUp() { root.deleteRecursively() }

    // --- Archives for the tests ---

    private sealed interface Entry { val path: String }
    private class Regular(override val path: String, val bytes: ByteArray) : Entry {
        constructor(path: String, text: String) : this(path, text.toByteArray())
    }
    private class Special(override val path: String, val type: Byte, val link: String = "") : Entry

    private fun tarBz2(name: String, vararg entries: Entry): File {
        val file = File(root, name)
        TarArchiveOutputStream(BZip2CompressorOutputStream(file.outputStream())).use { tar ->
            for (e in entries) {
                val header = when (e) {
                    is Regular -> TarArchiveEntry(e.path).apply { size = e.bytes.size.toLong() }
                    is Special -> TarArchiveEntry(e.path, e.type).apply { if (e.link.isNotEmpty()) linkName = e.link }
                }
                tar.putArchiveEntry(header)
                if (e is Regular) tar.write(e.bytes)
                tar.closeArchiveEntry()
            }
        }
        return file
    }

    private fun out() = File(root, "out")

    // --- copyWithSha256 ---

    @Test fun `copyWithSha256 copies, hashes and reports the bytes`() {
        val sink = ByteArrayOutputStream()
        var reported = 0L
        val hex = copyWithSha256("abc".byteInputStream(), sink) { reported = it }
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", hex)
        assertEquals("abc", sink.toString())
        assertEquals(3L, reported)
        // Also under its old name on ModelDownloader.
        assertEquals(hex, ModelDownloader.copyWithSha256("abc".byteInputStream(), ByteArrayOutputStream()))
    }

    @Test fun `copyWithSha256 stops when cancelled`() {
        assertThrows(DownloadCancelledException::class.java) {
            copyWithSha256("abc".byteInputStream(), ByteArrayOutputStream(), isCancelled = { true })
        }
    }

    @Test fun `copyWithSha256 refuses a body past maxBytes before writing it`() {
        assertEquals(sha256Hex("abc".toByteArray()), copyWithSha256("abc".byteInputStream(), ByteArrayOutputStream(), maxBytes = 3))
        val sink = ByteArrayOutputStream()
        val e = assertThrows(DownloadException::class.java) {
            copyWithSha256("abcdef".byteInputStream(), sink, maxBytes = 3)
        }
        assertEquals(DownloadFailure.Damaged, e.failure)
        assertTrue("wrote ${sink.size()}", sink.size() <= 3)
    }

    @Test fun `copyWithSha256 works in chunks of at least 64 KiB`() {
        var calls = 0
        copyWithSha256(testBytes(256 * 1024).inputStream(), ByteArrayOutputStream()) { calls++ }
        assertTrue("$calls progress calls for 256 KiB", calls in 1..4)
    }

    // --- extractTarBz2 ---

    @Test fun `extracts nested files`() {
        val archive = tarBz2("nested.tar.bz2", Regular("pack/tokens.txt", "one\ntwo"), Regular("pack/deep/encoder.onnx", "weights"))
        extractTarBz2(archive, out())
        assertEquals("one\ntwo", File(out(), "pack/tokens.txt").readText())
        assertEquals("weights", File(out(), "pack/deep/encoder.onnx").readText())
        // Also under its old name on ModelDownloader.
        ModelDownloader.extractTarBz2(archive, File(root, "again"))
        assertEquals("weights", File(root, "again/pack/deep/encoder.onnx").readText())
    }

    @Test fun `an entry that leaves the folder is refused`() {
        for ((i, path) in listOf("../evil.txt", "../out-evil/x.txt", "pack/../../evil2.txt").withIndex()) {
            val archive = tarBz2("evil$i.tar.bz2", Regular(path, "gotcha"))
            assertThrows(path, IllegalArgumentException::class.java) { extractTarBz2(archive, out()) }
        }
        assertFalse(File(root, "evil.txt").exists())
        assertFalse(File(root, "out-evil/x.txt").exists())
        assertFalse(File(root, "evil2.txt").exists())
    }

    @Test fun `a cancel after the first entry leaves the second unwritten`() {
        val archive = tarBz2("two.tar.bz2", Regular("./a.txt", "a"), Regular("./b.txt", "b"))
        val first = File(out(), "a.txt")
        assertThrows(DownloadCancelledException::class.java) {
            extractTarBz2(archive, out()) { if (first.length() == 1L) throw DownloadCancelledException() }
        }
        assertEquals("a", first.readText())
        assertFalse(File(out(), "b.txt").exists())
    }

    @Test fun `a cancel inside a large entry stops it before its end`() {
        val big = testBytes(300_000)
        val archive = tarBz2("big.tar.bz2", Regular("./big.bin", big), Regular("./after.txt", "x"))
        val target = File(out(), "big.bin")
        assertThrows(DownloadCancelledException::class.java) {
            extractTarBz2(archive, out()) { if (target.length() >= 65_536) throw DownloadCancelledException() }
        }
        assertTrue("stopped at ${target.length()}", target.length() < big.size)
        assertFalse(File(out(), "after.txt").exists())
    }

    @Test fun `links and special entries are skipped`() {
        val archive = tarBz2(
            "links.tar.bz2",
            Regular("./m/tokens.txt", "tokens"),
            Special("./m/soft", TarConstants.LF_SYMLINK, link = "tokens.txt"),
            Special("./m/escape", TarConstants.LF_SYMLINK, link = "/etc/passwd"),
            Special("./m/hard", TarConstants.LF_LINK, link = "./m/tokens.txt"),
            Special("./m/fifo", TarConstants.LF_FIFO),
            Special("./m/chr", TarConstants.LF_CHR),
            Regular("./m/model.int8.onnx", "weights"),
        )
        extractTarBz2(archive, out())
        val m = File(out(), "m")
        for (name in listOf("soft", "escape", "hard", "fifo", "chr")) {
            assertFalse(name, Files.exists(File(m, name).toPath(), LinkOption.NOFOLLOW_LINKS))
        }
        assertEquals("tokens", File(m, "tokens.txt").readText())
        assertEquals("weights", File(m, "model.int8.onnx").readText())
    }

    @Test fun `a file that isn't bz2 is a damaged download`() {
        val notBz2 = File(root, "fake.tar.bz2").apply { writeText("<html>Rate limited</html>") }
        try {
            extractTarBz2(notBz2, out())
            fail("not a bz2 file")
        } catch (e: Exception) {
            assertEquals(DownloadFailure.Damaged, DownloadFailure.of(e))
        }
    }

    @Test fun `a path traversal is a damaged download`() {
        val archive = tarBz2("evil.tar.bz2", Regular("../evil.txt", "gotcha"))
        val e = assertThrows(IllegalArgumentException::class.java) { extractTarBz2(archive, out()) }
        assertEquals(DownloadFailure.Damaged, DownloadFailure.of(e))
    }

    // --- installArchive ---

    private val models get() = File(root, "files/models")
    private val target get() = File(models, CTC)

    @Test fun `an extracted archive is installed with its marker, pruned`() {
        val archive = tarBz2(
            "ctc.tar.bz2",
            Regular("./$CTC/model.int8.onnx", "int8"),
            Regular("./$CTC/model.onnx", "full precision"),
            Regular("./$CTC/tokens.txt", "tokens"),
            Regular("./$CTC/test_wavs/0.wav", "wav"),
        )
        val staging = File(root, "files/model-downloads/$CTC/unpacked")
        extractTarBz2(archive, staging)
        installArchive(staging, CTC, target)
        assertEquals(setOf("model.int8.onnx", "tokens.txt", INSTALLED_MARKER), target.list()!!.toSet())
        assertEquals("tokens", File(target, "tokens.txt").readText())
        assertFalse(File(staging, CTC).exists())
    }

    @Test fun `an archive without a top folder is installed from the staging folder itself`() {
        val staging = File(root, "files/model-downloads/$CTC/unpacked")
        extractTarBz2(tarBz2("flat.tar.bz2", Regular("./model.int8.onnx", "int8"), Regular("./tokens.txt", "tokens")), staging)
        ModelDownloader.installArchive(staging, CTC, target)
        assertEquals(setOf("model.int8.onnx", "tokens.txt", INSTALLED_MARKER), target.list()!!.toSet())
    }

    @Test fun `a folder without a usable model is refused and the target stays absent`() {
        val staging = File(root, "staging")
        File(staging, "mymodel").mkdirs()
        File(staging, "mymodel/encoder.onnx").writeText("partial")
        val e = assertThrows(IOException::class.java) { installArchive(staging, "mymodel", File(models, "mymodel")) }
        assertEquals(DownloadFailure.InstallFailed, DownloadFailure.of(e))
        assertFalse(File(models, "mymodel").exists())
    }

    @Test fun `a broken old target is replaced, and nothing of it is left`() {
        target.mkdirs()
        File(target, "stale.bin").writeText("old")
        val staging = File(root, "files/model-downloads/$CTC/unpacked")
        File(staging, CTC).mkdirs()
        File(staging, "$CTC/model.int8.onnx").writeText("int8")
        File(staging, "$CTC/tokens.txt").writeText("tokens")
        installArchive(staging, CTC, target)
        assertEquals(setOf("model.int8.onnx", "tokens.txt", INSTALLED_MARKER), target.list()!!.toSet())
        assertEquals(listOf(CTC), models.list()!!.toList())
        assertTrue("the old folder is deleted", root.walk().none { it.name == "stale.bin" })
    }

    @Test fun `the model folder is synced before its marker, and the models folder after the rename`() {
        val folder = File(root, "files/model-downloads/$CTC/unpacked/$CTC").apply { mkdirs() }
        File(folder, "model.int8.onnx").writeText("int8")
        File(folder, "tokens.txt").writeText("tokens")
        val synced = mutableListOf<Pair<File, Boolean>>()
        installFolder(folder, CTC, target) { dir -> synced += dir to File(dir, INSTALLED_MARKER).exists() }
        assertEquals("the folder without its marker yet, then files/models", listOf(folder to false, models to false), synced)
        assertTrue(File(target, INSTALLED_MARKER).exists())
    }

    @Test fun `an old target that can't be moved aside is deleted in place and the install goes on`() {
        target.mkdirs()
        File(target, "stale.bin").writeText("old")
        File(target, INSTALLED_MARKER).writeText("")
        File(root, "files/model-trash").writeText("a file where the trash folder would go")
        val staging = File(root, "files/model-downloads/$CTC/unpacked")
        File(staging, CTC).mkdirs()
        File(staging, "$CTC/model.int8.onnx").writeText("int8")
        File(staging, "$CTC/tokens.txt").writeText("tokens")
        installArchive(staging, CTC, target)
        assertEquals("int8", File(target, "model.int8.onnx").readText())
        assertTrue(File(target, INSTALLED_MARKER).exists())
        assertFalse("the old folder's files are gone", File(target, "stale.bin").exists())
    }

    // --- pruneUnusedFiles ---

    @Test fun `prune keeps only what the recognizer loads, and the marker`() = TestModels.withDir(
        "sherpa-onnx-whisper-base.en",
        listOf(
            "base.en-encoder.onnx", "base.en-encoder.int8.onnx", "base.en-decoder.onnx", "base.en-decoder.int8.onnx",
            "base.en-tokens.txt", "README.md", INSTALLED_MARKER,
        ),
    ) { dir ->
        File(dir, "test_wavs").mkdirs()
        File(dir, "test_wavs/0.wav").writeText("wav")
        pruneUnusedFiles(dir)
        assertEquals(
            setOf("base.en-encoder.int8.onnx", "base.en-decoder.int8.onnx", "base.en-tokens.txt", INSTALLED_MARKER),
            dir.list()!!.toSet(),
        )
    }

    @Test fun `prune leaves a folder without a model alone`() {
        val dir = File(root, "unknown").apply { mkdirs() }
        File(dir, "notes.txt").writeText("x")
        pruneUnusedFiles(dir)
        assertEquals(listOf("notes.txt"), dir.list()!!.toList())
    }

    // --- Space ---

    private val loose = Model(
        "Loose", "sherpa-onnx-test-loose", 1, "★", "English only", ModelFamily.WHISPER,
        ModelSource.Files(
            "https://example.test/resolve/x",
            listOf(ModelFile("a", 1_000, "0".repeat(64)), ModelFile("b", 2_000, "1".repeat(64)), ModelFile("c", 3_000, "2".repeat(64))),
        ),
    )
    private val packed = Model(
        "Packed", "sherpa-onnx-test-packed", 2, "★", "English only", ModelFamily.NEMO_CTC,
        ModelSource.Archive("https://example.test/packed.tar.bz2", 10_000, "3".repeat(64)),
    )

    @Test fun `presentBytes counts finished files and parts capped at their size`() {
        val staging = File(root, "stage-loose").apply { mkdirs() }
        assertEquals(0L, presentBytes(loose, File(root, "missing")))
        File(staging, "a").writeBytes(ByteArray(1_000))
        File(staging, "b.part").writeBytes(ByteArray(500))
        File(staging, "c.part").writeBytes(ByteArray(3_500))
        File(staging, "junk").writeBytes(ByteArray(99))
        File(staging, "unpacked").mkdirs()
        File(staging, "unpacked/a").writeBytes(ByteArray(1_000))
        assertEquals(1_000L + 500 + 3_000, presentBytes(loose, staging))

        val archived = File(root, "stage-packed").apply { mkdirs() }
        File(archived, "sherpa-onnx-test-packed.tar.bz2.part").writeBytes(ByteArray(4_000))
        assertEquals(4_000L, presentBytes(packed, archived))
        File(archived, "sherpa-onnx-test-packed.tar.bz2.part").delete()
        File(archived, "sherpa-onnx-test-packed.tar.bz2").writeBytes(ByteArray(10_000))
        assertEquals(10_000L, presentBytes(packed, archived))
    }

    @Test fun `requiredBytes is what is missing plus the margin, and the unpacked tree for an archive`() {
        assertEquals(50_000_000L, SPACE_MARGIN_BYTES)
        assertEquals(6_000L + SPACE_MARGIN_BYTES, requiredBytes(loose, 0))
        assertEquals(6_000L - 4_500 + SPACE_MARGIN_BYTES, requiredBytes(loose, 4_500))
        assertEquals(10_000L + 2_000_000 + SPACE_MARGIN_BYTES, requiredBytes(packed, 0))
        assertEquals(10_000L - 4_000 + 2_000_000 + SPACE_MARGIN_BYTES, requiredBytes(packed, 4_000))
    }

    // --- Leftovers ---

    @Test fun `leftoverAction keeps running downloads and, with partials kept, recent paused ones`() {
        val hour = 60 * 60 * 1000L
        val week = 7 * 24 * hour
        assertEquals(week, PARTIAL_KEEP_MS)
        for (keep in listOf(true, false)) {
            assertEquals(LeftoverAction.KEEP, leftoverAction(isCatalogModel = true, installed = false, running = true, newestFileAgeMs = 0, keepPartials = keep))
            assertEquals(LeftoverAction.KEEP, leftoverAction(isCatalogModel = false, installed = false, running = true, newestFileAgeMs = 10 * week, keepPartials = keep))
            assertEquals(LeftoverAction.TRASH, leftoverAction(isCatalogModel = false, installed = false, running = false, newestFileAgeMs = hour, keepPartials = keep))
            assertEquals(LeftoverAction.TRASH, leftoverAction(isCatalogModel = true, installed = true, running = false, newestFileAgeMs = hour, keepPartials = keep))
            assertEquals(LeftoverAction.TRASH, leftoverAction(isCatalogModel = true, installed = false, running = false, newestFileAgeMs = week, keepPartials = keep))
            assertEquals(LeftoverAction.TRASH, leftoverAction(isCatalogModel = true, installed = false, running = false, newestFileAgeMs = 2 * week, keepPartials = keep))
        }
        assertEquals(LeftoverAction.KEEP, leftoverAction(isCatalogModel = true, installed = false, running = false, newestFileAgeMs = hour, keepPartials = true))
        assertEquals(LeftoverAction.KEEP, leftoverAction(isCatalogModel = true, installed = false, running = false, newestFileAgeMs = week - 1, keepPartials = true))
        assertEquals(LeftoverAction.TRASH, leftoverAction(isCatalogModel = true, installed = false, running = false, newestFileAgeMs = hour, keepPartials = false))
    }

    private companion object {
        /** The catalog's Parakeet 110M: configured by its family from model.int8.onnx and tokens.txt. */
        const val CTC = "sherpa-onnx-nemo-parakeet_tdt_ctc_110m-en-36000-int8"
    }
}
