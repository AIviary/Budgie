package io.github.oorgalorg.budgie

import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveOutputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import android.content.SharedPreferences
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.UnknownHostException
import java.nio.file.Files
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executor
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * The registry and the download thread, through [DownloadEnv] with a fake fetcher and a direct
 * executor (docs/specs/04-models-and-downloads.md, "The download" to "Queries").
 */
internal class ModelDownloaderTest {
    private val root: File = Files.createTempDirectory("downloader").toFile()
    private val filesDir = File(root, "files")
    private val cacheDir = File(root, "cache")
    private val prefs = FakePrefs()
    private val fake = FakeFetcher()
    @Volatile private var free = Long.MAX_VALUE
    private val env = DownloadEnv(
        filesDir, prefs, fake, freeBytes = { free }, syncDirectory = {}, newControl = { InstantControl() },
    )
    private val events = CopyOnWriteArrayList<Pair<String, DownloadState>>()
    private val ends = LinkedBlockingQueue<DownloadState>()
    private val listener: (Model, DownloadState) -> Unit = { model, state ->
        events += model.archive to state
        if (state is DownloadState.Done || state is DownloadState.Error || state is DownloadState.Cancelled) ends += state
    }

    // A Whisper of three loose files, under the catalog's name so it is configured by its family.
    private val encoder = testBytes(150_000, seed = 1)
    private val decoder = testBytes(150_000, seed = 2)
    private val tokens = testBytes(1_000, seed = 3)
    private val whisper = Model(
        "Test Whisper", WHISPER, 1, Accuracy.FAIR, ModelLanguages.WHISPER, ModelFamily.WHISPER,
        ModelSource.Files(
            "https://example.test/whisper",
            listOf(
                ModelFile("base-encoder.int8.onnx", encoder.size.toLong(), sha256Hex(encoder)),
                ModelFile("base-decoder.int8.onnx", decoder.size.toLong(), sha256Hex(decoder)),
                ModelFile("base-tokens.txt", tokens.size.toLong(), sha256Hex(tokens)),
            ),
        ),
    )
    private val encoderUrl = "https://example.test/whisper/base-encoder.int8.onnx"
    private val decoderUrl = "https://example.test/whisper/base-decoder.int8.onnx"
    private val tokensUrl = "https://example.test/whisper/base-tokens.txt"
    private val total = (encoder.size + decoder.size + tokens.size).toFloat()

    private fun staging(model: Model) = File(filesDir, "model-downloads/${model.archive}")
    private fun installed(model: Model) = File(filesDir, "models/${model.archive}")
    private fun eventsOf(model: Model) = events.filter { it.first == model.archive }.map { it.second }

    @Before fun setUp() {
        ModelDownloader.resetForTest()
        ModelDownloader.callbackExecutor = Executor { it.run() }
        ModelDownloader.addListener(listener)
        filesDir.mkdirs()
        cacheDir.mkdirs()
        fake.serve(encoderUrl, encoder)
        fake.serve(decoderUrl, decoder)
        fake.serve(tokensUrl, tokens)
    }

    @After fun tearDown() {
        ModelDownloader.removeListener(listener)
        ModelDownloader.resetForTest()
        root.deleteRecursively()
    }

    /** Reserve and download [model], and wait for how it ends. */
    private fun runDownload(model: Model = whisper): DownloadState {
        assertTrue(ModelDownloader.reserve(model))
        assertTrue(ModelDownloader.download(env, model))
        return awaitEnd()
    }

    /** Reserve and download [model] with [url]'s body stalling after [bytes]; returns once it stalls. */
    private fun startStalled(url: String = decoderUrl, bytes: Long = 40_000, model: Model = whisper) {
        fake.script(url, Reply(cutAfter = bytes, stall = true))
        assertTrue(ModelDownloader.reserve(model))
        assertTrue(ModelDownloader.download(env, model))
        assertTrue("the body stalled", fake.awaitStall())
    }

    /** Ends [model]'s reservation as a cancel before its thread does: ✕, then the late service start. */
    private fun dropReservation(model: Model = whisper) {
        ModelDownloader.cancel(model)
        assertFalse(ModelDownloader.download(env, model))
        assertNull(ModelDownloader.state(model))
    }

    private fun awaitEnd(): DownloadState = ends.poll(10, TimeUnit.SECONDS) ?: throw AssertionError("the download didn't end")

    /** The row text for [failure]; [kept] when the partial data stays (docs/specs/04, "Error messages"). */
    private fun shownError(failure: DownloadFailure, kept: Boolean) = DownloadState.Error(ErrorMessages.download(failure, kept))

    private fun lastErrorOf(model: Model, failure: DownloadFailure, kept: Boolean) =
        assertEquals(ErrorMessages.download(failure, kept), ModelDownloader.lastError(model))

    private fun trashEmpty(): Boolean = File(filesDir, "model-trash").let { !it.exists() || it.list()!!.isEmpty() }

    /** Polls [condition] for up to 5 s: for what the download thread does after its last event. */
    private fun eventually(condition: () -> Boolean): Boolean {
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
        while (!condition()) {
            if (System.nanoTime() > until) return false
            Thread.sleep(5)
        }
        return true
    }

    // --- Whole downloads ---

    @Test fun `a loose-file download reports whole percents, then installs`() {
        assertEquals(DownloadState.Done, runDownload())
        val states = eventsOf(whisper)
        assertEquals(DownloadState.Done, states.last())
        val percents = states.dropLast(1).map { (it as DownloadState.Downloading).progress }.map { (it * 100).toInt() }
        assertTrue("some progress: $percents", percents.size >= 2)
        assertEquals("one event per whole percent, increasing: $percents", percents.distinct().sorted(), percents)
        assertTrue(percents.all { it in 0..100 })
        val dir = installed(whisper)
        assertEquals(
            setOf("base-encoder.int8.onnx", "base-decoder.int8.onnx", "base-tokens.txt", INSTALLED_MARKER),
            dir.list()!!.toSet(),
        )
        assertTrue(decoder.contentEquals(File(dir, "base-decoder.int8.onnx").readBytes()))
        assertFalse("the staging root is gone", staging(whisper).exists())
        assertTrue(ModelDownloader.isInstalled(filesDir, whisper))
        assertNull(ModelDownloader.state(whisper))
        assertEquals(0, ModelDownloader.activeCount())
        assertEquals(listOf(encoderUrl to 0L, decoderUrl to 0L, tokensUrl to 0L), fake.requests.toList())
    }

    @Test fun `an archive download extracts, installs and leaves no archive anywhere`() {
        val archive = ByteArrayOutputStream().also { bytes ->
            TarArchiveOutputStream(BZip2CompressorOutputStream(bytes)).use { tar ->
                for ((path, text) in listOf("./$CTC/model.int8.onnx" to "int8", "./$CTC/tokens.txt" to "tokens", "./$CTC/test_wavs/0.wav" to "wav")) {
                    val content = text.toByteArray()
                    tar.apply { putArchiveEntry(TarArchiveEntry(path).apply { size = content.size.toLong() }); write(content); closeArchiveEntry() }
                }
            }
        }.toByteArray()
        val url = "https://example.test/$CTC.tar.bz2"
        fake.serve(url, archive)
        val ctc = Model("Test CTC", CTC, 1, Accuracy.FAIR, ModelLanguages.ENGLISH, ModelFamily.NEMO_CTC, ModelSource.Archive(url, archive.size.toLong(), sha256Hex(archive)))

        assertEquals(DownloadState.Done, runDownload(ctc))
        val states = eventsOf(ctc)
        assertEquals(listOf(DownloadState.Extracting, DownloadState.Done), states.takeLast(2))
        assertTrue(states.dropLast(2).all { it is DownloadState.Downloading })
        assertEquals(setOf("model.int8.onnx", "tokens.txt", INSTALLED_MARKER), installed(ctc).list()!!.toSet())
        assertFalse(staging(ctc).exists())
        // The staging folder, archive included, is deleted after the listeners hear of the end.
        assertTrue("no archive is left", eventually { root.walk().none { it.name.contains(".tar.bz2") } })
    }

    // --- Failures and resuming (D1 (b)) ---

    @Test fun `a failed second file keeps the first and the part, and the next download fetches only the rest`() {
        fake.script(decoderUrl, Reply(cutAfter = 40_000), Reply(cutAfter = 0), Reply(cutAfter = 0), Reply(cutAfter = 0))
        assertEquals(shownError(DownloadFailure.ConnectionLost, kept = true), runDownload())
        lastErrorOf(whisper, DownloadFailure.ConnectionLost, kept = true)
        assertTrue(File(staging(whisper), "base-encoder.int8.onnx").exists())
        assertEquals(40_000L, File(staging(whisper), "base-decoder.int8.onnx.part").length())
        assertEquals((encoder.size + 40_000) / total, ModelDownloader.pausedProgress(whisper)!!, 0.001f)
        assertNull(ModelDownloader.state(whisper))
        assertFalse(installed(whisper).exists())

        fake.requests.clear()
        assertEquals(DownloadState.Done, runDownload())
        assertEquals(listOf(decoderUrl to 40_000L, tokensUrl to 0L), fake.requests.toList())
        assertTrue(decoder.contentEquals(File(installed(whisper), "base-decoder.int8.onnx").readBytes()))
        assertNull(ModelDownloader.lastError(whisper))
        assertNull(ModelDownloader.pausedProgress(whisper))
    }

    @Test fun `a damaged file deletes only itself and keeps the files verified before it`() {
        fake.serve(tokensUrl, testBytes(tokens.size, seed = 9))
        assertEquals(shownError(DownloadFailure.Damaged, kept = true), runDownload())
        assertEquals(setOf("base-encoder.int8.onnx", "base-decoder.int8.onnx"), staging(whisper).list()!!.toSet())
        assertEquals((encoder.size + decoder.size) / total, ModelDownloader.pausedProgress(whisper)!!, 0.001f)

        // Served right again, only the damaged file is fetched; the kept ones are hashed, not fetched.
        fake.serve(tokensUrl, tokens)
        fake.requests.clear()
        assertEquals(DownloadState.Done, runDownload())
        assertEquals(listOf(tokensUrl to 0L), fake.requests.toList())
    }

    @Test fun `a pending selection is taken when the download fails`() {
        ModelDownloader.selectWhenDone(whisper)
        fake.files.remove(tokensUrl)
        assertTrue(runDownload() is DownloadState.Error)
        assertNull(ModelDownloader.pendingSelection())
        assertNull(prefs.getString(Prefs.MODEL_NAME.key, null))
    }

    @Test fun `a continued download checks the files it kept and fetches a wrong one again`() {
        staging(whisper).mkdirs()
        File(staging(whisper), "base-encoder.int8.onnx").writeBytes(testBytes(encoder.size, seed = 7))
        File(staging(whisper), "base-decoder.int8.onnx.part").writeBytes(decoder.copyOf(40_000))
        assertEquals(DownloadState.Done, runDownload())
        assertEquals(listOf(encoderUrl to 0L, decoderUrl to 40_000L, tokensUrl to 0L), fake.requests.toList())
        assertTrue(encoder.contentEquals(File(installed(whisper), "base-encoder.int8.onnx").readBytes()))
    }

    @Test fun `a continued download shows what it kept before hashing it, and never goes back`() {
        staging(whisper).mkdirs()
        File(staging(whisper), "base-encoder.int8.onnx").writeBytes(encoder)
        File(staging(whisper), "base-decoder.int8.onnx.part").writeBytes(decoder.copyOf(40_000))
        assertEquals(DownloadState.Done, runDownload())
        val progress = eventsOf(whisper).filterIsInstance<DownloadState.Downloading>().map { it.progress }
        assertEquals((encoder.size + 40_000) / total, progress.first(), 0.001f)
        assertEquals(progress.sorted(), progress)
    }

    @Test fun `a continued download reports what it kept before hashing any of it`() {
        staging(whisper).mkdirs()
        // The right size but the wrong bytes: once hashed, it would be deleted and fetched again.
        val kept = File(staging(whisper), "base-encoder.int8.onnx").apply { writeBytes(testBytes(encoder.size, seed = 7)) }
        ModelDownloader.addListener { _, state ->
            if (state is DownloadState.Downloading) ModelDownloader.stopAll(DownloadFailure.TimeLimit)
        }
        assertTrue(runDownload() is DownloadState.Error)
        assertTrue("the first progress came before the kept file was hashed", kept.exists())
        assertEquals(emptyList<Pair<String, Long>>(), fake.requests.toList())
    }

    @Test fun `a failed install deletes the staging root`() {
        val notes = testBytes(1_000, seed = 4)
        val url = "https://example.test/whisper/notes.txt"
        fake.serve(url, notes)
        val noModel = whisper.copy(source = ModelSource.Files("https://example.test/whisper", listOf(ModelFile("notes.txt", 1_000, sha256Hex(notes)))))
        assertEquals(shownError(DownloadFailure.InstallFailed, kept = false), runDownload(noModel))
        assertFalse(staging(noModel).exists())
        assertNull(ModelDownloader.pausedProgress(noModel))
        assertFalse(installed(noModel).exists())
    }

    @Test fun `the staging folder is synced before the marker, files-models after the install`() {
        val synced = CopyOnWriteArrayList<File>()
        val recording = DownloadEnv(filesDir, prefs, fake, freeBytes = { free }, syncDirectory = { synced += it }, newControl = { InstantControl() })
        assertTrue(ModelDownloader.reserve(whisper))
        assertTrue(ModelDownloader.download(recording, whisper))
        assertEquals(DownloadState.Done, awaitEnd())
        assertEquals(listOf(staging(whisper), File(filesDir, "models")), synced.toList())
    }

    @Test fun `stopAll ends a download with its failure and keeps its data`() {
        startStalled()
        ModelDownloader.stopAll(DownloadFailure.TimeLimit)
        assertEquals(shownError(DownloadFailure.TimeLimit, kept = true), awaitEnd())
        lastErrorOf(whisper, DownloadFailure.TimeLimit, kept = true)
        assertEquals(40_000L, File(staging(whisper), "base-decoder.int8.onnx.part").length())
        assertNotNull(ModelDownloader.pausedProgress(whisper))

        ModelDownloader.discardPartial(filesDir, whisper)
        assertFalse(staging(whisper).exists())
        assertNull(ModelDownloader.pausedProgress(whisper))
    }

    // --- Cancel ---

    @Test fun `a cancel during a download leaves nothing and drops its pending selection`() {
        ModelDownloader.selectWhenDone(whisper)
        startStalled()
        assertFalse("its thread already runs", ModelDownloader.download(env, whisper))
        ModelDownloader.cancel(whisper)
        assertEquals(DownloadState.Cancelled, awaitEnd())
        assertFalse(staging(whisper).exists())
        assertFalse(installed(whisper).exists())
        // The event comes first and the delete after it, on the download thread.
        assertTrue("the trash is emptied", eventually { trashEmpty() })
        assertNull(ModelDownloader.pendingSelection())
        assertNull(ModelDownloader.state(whisper))
        assertNull(ModelDownloader.lastError(whisper))
        assertNull(ModelDownloader.pausedProgress(whisper))
        assertEquals(1, fake.cancelCalls.get())
    }

    @Test fun `a cancel during extraction leaves nothing`() {
        val ctc = ctcArchive()
        ModelDownloader.addListener { model, state -> if (model == ctc && state == DownloadState.Extracting) ModelDownloader.cancel(ctc) }
        assertEquals(DownloadState.Cancelled, runDownload(ctc))
        assertFalse(staging(ctc).exists())
        assertFalse(installed(ctc).exists())
        assertTrue("the trash is emptied", eventually { trashEmpty() })
    }

    @Test fun `a stop during extraction keeps the archive for later`() {
        val ctc = ctcArchive()
        ModelDownloader.addListener { model, state ->
            if (model == ctc && state == DownloadState.Extracting) ModelDownloader.stopAll(DownloadFailure.TimeLimit)
        }
        assertEquals(shownError(DownloadFailure.TimeLimit, kept = true), runDownload(ctc))
        assertTrue(File(staging(ctc), "$CTC.tar.bz2").exists())
        // The next attempt's space check comes before its own delete of this folder.
        assertFalse(File(staging(ctc), "unpacked").exists())
        assertEquals(1f, ModelDownloader.pausedProgress(ctc)!!, 0f)
        assertFalse(installed(ctc).exists())
    }

    @Test fun `a cancel before the thread starts is honoured by download`() {
        assertTrue(ModelDownloader.reserve(whisper))
        ModelDownloader.selectWhenDone(whisper)
        ModelDownloader.cancel(whisper)
        ModelDownloader.download(env, whisper)
        assertEquals(listOf(DownloadState.Cancelled), eventsOf(whisper))
        assertTrue(fake.requests.isEmpty())
        assertNull(ModelDownloader.state(whisper))
        assertNull(ModelDownloader.pendingSelection())
        assertEquals(0, ModelDownloader.activeCount())
        assertEquals(DownloadState.Cancelled, ends.poll())
        // The model can be downloaded again.
        assertEquals(DownloadState.Done, runDownload())
    }

    @Test fun `a cancel before the thread starts drops what an earlier attempt kept`() {
        fake.always[decoderUrl] = Reply(failOpen = UnknownHostException("example.test"))
        assertEquals(shownError(DownloadFailure.Offline, kept = true), runDownload())
        assertNotNull(ModelDownloader.pausedProgress(whisper))
        assertTrue(ModelDownloader.reserve(whisper))
        dropReservation()
        assertNull(ModelDownloader.pausedProgress(whisper))
        assertFalse(staging(whisper).exists())
    }

    // --- Selection ---

    @Test fun `only the latest requested download is pending`() {
        val (first, second) = MODEL_CATALOG
        ModelDownloader.selectWhenDone(first)
        ModelDownloader.selectWhenDone(second)
        assertEquals(second.archive, ModelDownloader.pendingSelection())
    }

    @Test fun `picking an installed model drops the pending selection`() {
        ModelDownloader.selectWhenDone(MODEL_CATALOG.first())
        ModelDownloader.clearPendingSelection()
        assertNull(ModelDownloader.pendingSelection())
    }

    @Test fun `Done selects the model before any listener hears of it`() {
        // The setUp listener hears the end first, so runDownload can return before this one has run.
        val seen = AtomicReference<String?>()
        ModelDownloader.addListener { _, state -> if (state == DownloadState.Done) seen.set(prefs.getString(Prefs.MODEL_NAME.key, null)) }
        ModelDownloader.selectWhenDone(whisper)
        assertEquals(DownloadState.Done, runDownload())
        assertTrue(eventually { seen.get() != null })
        assertEquals(WHISPER, seen.get())
        assertEquals(WHISPER, prefs.getString(Prefs.MODEL_NAME.key, null))
        assertNull(ModelDownloader.pendingSelection())
    }

    @Test fun `the pending selection stays until model_name is written`() {
        val stored = FakePrefs()
        var pendingDuringWrite: String? = "never written"
        val watching = object : SharedPreferences by stored {
            override fun edit(): SharedPreferences.Editor {
                val editor = stored.edit()
                return object : SharedPreferences.Editor by editor {
                    override fun apply() {
                        pendingDuringWrite = ModelDownloader.pendingSelection()
                        editor.apply()
                    }

                    override fun commit(): Boolean {
                        pendingDuringWrite = ModelDownloader.pendingSelection()
                        return editor.commit()
                    }
                }
            }
        }
        val watchingEnv = DownloadEnv(filesDir, watching, fake, freeBytes = { free }, syncDirectory = {}, newControl = { InstantControl() })
        ModelDownloader.selectWhenDone(whisper)
        assertTrue(ModelDownloader.reserve(whisper))
        assertTrue(ModelDownloader.download(watchingEnv, whisper))
        assertEquals(DownloadState.Done, awaitEnd())
        assertEquals(WHISPER, pendingDuringWrite)
        assertEquals(WHISPER, stored.getString(Prefs.MODEL_NAME.key, null))
        assertNull(ModelDownloader.pendingSelection())
    }

    @Test fun `a download that isn't the pending selection doesn't select itself`() {
        ModelDownloader.selectWhenDone(MODEL_CATALOG.first())
        assertEquals(DownloadState.Done, runDownload())
        assertNull(prefs.getString(Prefs.MODEL_NAME.key, null))
        assertEquals(MODEL_CATALOG.first().archive, ModelDownloader.pendingSelection())
    }

    // --- Reservations, refused starts, space ---

    @Test fun `a reservation shows at once and refuses a second until it is cancelled`() {
        assertTrue(ModelDownloader.reserve(whisper))
        assertFalse(ModelDownloader.reserve(whisper))
        assertEquals(DownloadState.Downloading(0f), ModelDownloader.state(whisper))
        assertEquals(mapOf(WHISPER to DownloadState.Downloading(0f)), ModelDownloader.activeDownloads())
        assertEquals(1, ModelDownloader.activeCount())
        dropReservation()
        assertNull(ModelDownloader.state(whisper))
        assertTrue(ModelDownloader.reserve(whisper))
    }

    @Test fun `refuseStart drops only that reservation and its own pending selection`() {
        val other = MODEL_CATALOG.first()
        assertTrue(ModelDownloader.reserve(other))
        assertTrue(ModelDownloader.reserve(whisper))
        ModelDownloader.selectWhenDone(whisper)
        ModelDownloader.refuseStart(whisper, DownloadFailure.CantStart)
        assertNull(ModelDownloader.state(whisper))
        assertEquals(DownloadState.Downloading(0f), ModelDownloader.state(other))
        assertNull(ModelDownloader.pendingSelection())
        lastErrorOf(whisper, DownloadFailure.CantStart, kept = true)
        assertEquals(listOf(shownError(DownloadFailure.CantStart, kept = true)), eventsOf(whisper))

        assertTrue(ModelDownloader.reserve(whisper))
        assertNull("a new reservation clears the last error", ModelDownloader.lastError(whisper))
        ModelDownloader.selectWhenDone(other)
        ModelDownloader.refuseStart(whisper, DownloadFailure.CantStart)
        assertEquals("a selection naming another model stays", other.archive, ModelDownloader.pendingSelection())
    }

    @Test fun `a reservation cancelled with its button ends as Cancelled when its start is refused or stopped`() {
        for (end in listOf<() -> Unit>(
            { ModelDownloader.refuseStart(whisper, DownloadFailure.CantStart) },
            { ModelDownloader.stopAll(DownloadFailure.TimeLimit) },
        )) {
            events.clear()
            assertTrue(ModelDownloader.reserve(whisper))
            ModelDownloader.selectWhenDone(whisper)
            ModelDownloader.cancel(whisper)
            end()
            assertEquals(listOf(DownloadState.Cancelled), eventsOf(whisper))
            assertNull(ModelDownloader.lastError(whisper))
            assertNull(ModelDownloader.state(whisper))
            assertNull(ModelDownloader.pendingSelection())
        }
    }

    @Test fun `stopAll ends a reservation whose thread never started, with its pending selection`() {
        assertTrue(ModelDownloader.reserve(whisper))
        ModelDownloader.selectWhenDone(whisper)
        ModelDownloader.stopAll(DownloadFailure.TimeLimit)
        assertEquals(listOf(shownError(DownloadFailure.TimeLimit, kept = true)), eventsOf(whisper))
        assertNull(ModelDownloader.state(whisper))
        assertNull(ModelDownloader.pendingSelection())
        assertFalse("nothing to start later", ModelDownloader.download(env, whisper))
    }

    @Test fun `refuseStart leaves a download whose thread already runs`() {
        startStalled()
        assertFalse(ModelDownloader.refuseStart(whisper, DownloadFailure.CantStart))
        assertTrue(ModelDownloader.state(whisper) is DownloadState.Downloading)
        ModelDownloader.cancel(whisper)
        assertEquals(DownloadState.Cancelled, awaitEnd())
    }

    @Test fun `a refusal after stopAll ended the reservation keeps the first error and posts nothing`() {
        assertTrue(ModelDownloader.reserve(whisper))
        ModelDownloader.stopAll(DownloadFailure.TimeLimit)
        // The service's late startForeground is refused too.
        assertFalse(ModelDownloader.refuseStart(whisper, DownloadFailure.CantStart))
        lastErrorOf(whisper, DownloadFailure.TimeLimit, kept = true)
        assertEquals(listOf(shownError(DownloadFailure.TimeLimit, kept = true)), eventsOf(whisper))
    }

    /** A model of [whisper]'s files under another name, so it can run next to it. */
    private val twin = whisper.copy(name = "Test Whisper twin", archive = "sherpa-onnx-whisper-small")

    @Test fun `prepareStart counts what other running downloads still have to fetch`() {
        // 301 000 bytes in all; 190 000 of them are on the phone once the decoder stalls.
        startStalled()
        val needed = requiredBytes(twin, 0)
        val left = total.toLong() - 190_000
        assertEquals(StartResult.NO_SPACE, ModelDownloader.prepareStart(filesDir, twin, select = false) { needed + left - 1 })
        assertEquals(StartResult.STARTED, ModelDownloader.prepareStart(filesDir, twin, select = false) { needed + left })
        dropReservation(twin)
        // The twin's NoSpace error and its cancel are ends too; only the Whisper's is awaited.
        ends.clear()
        ModelDownloader.cancel(whisper)
        assertEquals(DownloadState.Cancelled, awaitEnd())
    }

    @Test fun `the download thread counts what other running downloads still have to fetch`() {
        // A reservation whose thread hasn't started has all its bytes still to fetch.
        assertTrue(ModelDownloader.reserve(twin))
        free = requiredBytes(whisper, 0) + total.toLong() - 1
        assertTrue(runDownload() is DownloadState.Error)
        assertTrue(fake.requests.isEmpty())
        free++
        assertEquals(DownloadState.Done, runDownload())
    }

    @Test fun `an archive download still to unpack counts its unpacked size for the others`() {
        val archive = MODEL_CATALOG.first { it.source is ModelSource.Archive }
        assertTrue(ModelDownloader.reserve(archive))
        val promised = requiredBytes(archive, 0) - SPACE_MARGIN_BYTES
        val needed = requiredBytes(whisper, 0)
        val short = needed + promised - 1
        assertEquals(StartResult.NO_SPACE, ModelDownloader.prepareStart(filesDir, whisper, select = false) { short })
        lastErrorOf(whisper, DownloadFailure.NoSpace(needed, short, promised), kept = true)
        assertEquals(StartResult.STARTED, ModelDownloader.prepareStart(filesDir, whisper, select = false) { needed + promised })
        dropReservation(whisper)
        dropReservation(archive)
    }

    @Test fun `prepareStart checks the space before reserving`() {
        val other = MODEL_CATALOG.first()
        ModelDownloader.selectWhenDone(other)
        val small: (File) -> Long = { 10_000_000L }
        assertEquals(StartResult.NO_SPACE, ModelDownloader.prepareStart(filesDir, whisper, select = true, freeBytes = small))
        val noSpace = DownloadFailure.NoSpace(requiredBytes(whisper, 0), 10_000_000L)
        assertNull("nothing is reserved", ModelDownloader.state(whisper))
        assertEquals(other.archive, ModelDownloader.pendingSelection())
        lastErrorOf(whisper, noSpace, kept = true)
        assertEquals(listOf(shownError(noSpace, kept = true)), eventsOf(whisper))

        val plenty: (File) -> Long = { Long.MAX_VALUE }
        assertEquals(StartResult.STARTED, ModelDownloader.prepareStart(filesDir, whisper, select = false, freeBytes = plenty))
        assertEquals(DownloadState.Downloading(0f), ModelDownloader.state(whisper))
        assertNull(ModelDownloader.lastError(whisper))
        assertEquals(other.archive, ModelDownloader.pendingSelection())
        assertEquals(StartResult.ALREADY_RUNNING, ModelDownloader.prepareStart(filesDir, whisper, select = true, freeBytes = plenty))
        assertEquals("picking a downloading model again still asks for it", WHISPER, ModelDownloader.pendingSelection())
    }

    @Test fun `the space check counts what a paused download already holds`() {
        staging(whisper).mkdirs()
        File(staging(whisper), "base-encoder.int8.onnx").writeBytes(encoder)
        val withKept = requiredBytes(whisper, encoder.size.toLong())
        assertEquals(StartResult.STARTED, ModelDownloader.prepareStart(filesDir, whisper, select = false) { withKept })
        dropReservation()
        File(staging(whisper), "base-encoder.int8.onnx").delete()
        assertEquals(StartResult.NO_SPACE, ModelDownloader.prepareStart(filesDir, whisper, select = false) { withKept })
    }

    @Test fun `the download thread checks the space again`() {
        free = 1_000_000L
        assertEquals(shownError(DownloadFailure.NoSpace(requiredBytes(whisper, 0), free), kept = false), runDownload())
        assertTrue(fake.requests.isEmpty())
        assertFalse("checked before the staging folder is made", staging(whisper).exists())
    }

    @Test fun `prepareStart on a running model skips the space check, with no error and no event`() {
        assertTrue(ModelDownloader.reserve(whisper))
        assertEquals(StartResult.ALREADY_RUNNING, ModelDownloader.prepareStart(filesDir, whisper, select = false) { 0L })
        assertNull(ModelDownloader.lastError(whisper))
        assertTrue(eventsOf(whisper).isEmpty())
        assertEquals(DownloadState.Downloading(0f), ModelDownloader.state(whisper))
    }

    @Test fun `a failure before any byte leaves no staging folder and says try again`() {
        fake.always[encoderUrl] = Reply(failOpen = UnknownHostException("example.test"))
        assertEquals(shownError(DownloadFailure.Offline, kept = false), runDownload())
        assertFalse(staging(whisper).exists())
        assertNull(ModelDownloader.pausedProgress(whisper))
    }

    @Test fun `download without a reservation starts nothing`() {
        assertFalse(ModelDownloader.download(env, whisper))
        assertTrue(fake.requests.isEmpty())
        assertEquals(0, ModelDownloader.activeCount())
        assertTrue(events.isEmpty())
    }

    // --- Delete, installs, cleaning up ---

    /** Puts an installed Whisper (three files, [marker] or not) under files/models. */
    private fun install(model: Model = whisper, marker: Boolean = true): File {
        val dir = installed(model).apply { mkdirs() }
        File(dir, "base-encoder.int8.onnx").writeBytes(encoder)
        File(dir, "base-decoder.int8.onnx").writeBytes(decoder)
        File(dir, "base-tokens.txt").writeBytes(tokens)
        if (marker) File(dir, INSTALLED_MARKER).writeText("")
        return dir
    }

    @Test fun `discardPartial does nothing while the model runs`() {
        staging(whisper).mkdirs()
        File(staging(whisper), "base-encoder.int8.onnx.part").writeBytes(encoder.copyOf(1_000))
        assertTrue(ModelDownloader.reserve(whisper))
        ModelDownloader.discardPartial(filesDir, whisper)
        assertTrue(File(staging(whisper), "base-encoder.int8.onnx.part").exists())
    }

    @Test fun `discardPartial deletes in place when the trash can't be used`() {
        staging(whisper).mkdirs()
        File(staging(whisper), "base-encoder.int8.onnx.part").writeBytes(encoder.copyOf(1_000))
        File(filesDir, "model-trash").writeText("a file where the trash folder would go")
        ModelDownloader.discardPartial(filesDir, whisper)
        assertFalse(staging(whisper).exists())
    }

    @Test fun `a model whose folder is deleted in place is busy until it is gone, and the lock is free`() {
        install()
        staging(whisper).mkdirs()
        File(staging(whisper), "base-encoder.int8.onnx.part").writeBytes(encoder.copyOf(1_000))
        File(filesDir, "model-trash").writeText("a file where the trash folder would go")
        val seen = CopyOnWriteArrayList<Any>()
        var hookRuns = 0
        ModelDownloader.beforeInPlaceDelete = {
            hookRuns++
            // Another thread: one that waited for the lock would still be running after 2 s.
            val other = Thread {
                seen += ModelDownloader.reserve(whisper)
                seen += ModelDownloader.prepareStart(filesDir, whisper, select = true) { Long.MAX_VALUE }
                seen += ModelDownloader.delete(filesDir, whisper)
                ModelDownloader.discardPartial(filesDir, whisper)
                seen += ModelDownloader.activeCount()
                // Its model files are still there, but a folder on its way out isn't installed.
                seen += ModelDownloader.isInstalled(filesDir, whisper)
            }
            other.start()
            other.join(2_000)
            seen += other.isAlive
        }
        assertTrue(ModelDownloader.delete(filesDir, whisper))
        assertEquals(1, hookRuns)
        assertEquals(listOf<Any>(false, StartResult.ALREADY_RUNNING, false, 0, false, false), seen.toList())
        assertNull("a refused start doesn't take the selection", ModelDownloader.pendingSelection())
        assertTrue("discardPartial left the paused files alone", File(staging(whisper), "base-encoder.int8.onnx.part").exists())
        assertFalse(installed(whisper).exists())
        // Once the folder is gone, the model is free again.
        assertTrue(ModelDownloader.reserve(whisper))
    }

    @Test fun `the cleanup tells listeners of a paused download it finds`() {
        staging(whisper).mkdirs()
        File(staging(whisper), "base-encoder.int8.onnx").writeBytes(encoder)
        ModelDownloader.pruneInstalled(filesDir, cacheDir)
        // The cleanup measures against the catalog's entry of this name, not the test model.
        val paused = eventsOf(whisper).single() as DownloadState.Paused
        assertTrue(paused.progress > 0f)
        assertEquals(paused.progress, ModelDownloader.pausedProgress(whisper)!!, 0f)
    }

    @Test fun `a cleanup asked for while one runs waits for it and does no more`() {
        staging(whisper).mkdirs()
        File(staging(whisper), "base-encoder.int8.onnx").writeBytes(encoder)
        // The direct executor runs listeners on the cleanup's thread: this one holds the first cleanup.
        val reached = CountDownLatch(1)
        val release = CountDownLatch(1)
        ModelDownloader.addListener { _, state ->
            if (state is DownloadState.Paused) {
                reached.countDown()
                release.await(10, TimeUnit.SECONDS)
            }
        }
        val first = Thread { ModelDownloader.pruneInstalled(filesDir, cacheDir) }.apply { start() }
        assertTrue(reached.await(10, TimeUnit.SECONDS))
        val second = Thread { ModelDownloader.pruneInstalled(filesDir, cacheDir) }.apply { start() }
        val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (second.state != Thread.State.BLOCKED && System.nanoTime() < deadline) Thread.sleep(5)
        assertEquals(Thread.State.BLOCKED, second.state)
        release.countDown()
        first.join(10_000)
        second.join(10_000)
        assertEquals(1, eventsOf(whisper).count { it is DownloadState.Paused })
        // A later one runs again.
        ModelDownloader.pruneInstalled(filesDir, cacheDir)
        assertEquals(2, eventsOf(whisper).count { it is DownloadState.Paused })
    }

    @Test fun `a paused download counts its 7 days from its last attempt`() {
        staging(whisper).mkdirs()
        File(staging(whisper), "base-encoder.int8.onnx").writeBytes(encoder)
        File(staging(whisper), "base-decoder.int8.onnx.part").writeBytes(decoder.copyOf(40_000))
        val olderThanKeep = System.currentTimeMillis() - PARTIAL_KEEP_MS - TimeUnit.DAYS.toMillis(1)
        staging(whisper).walk().forEach { it.setLastModified(olderThanKeep) }
        // This attempt writes nothing: only the attempt itself makes the folder recent.
        fake.always[decoderUrl] = Reply(failOpen = UnknownHostException("example.test"))
        assertEquals(shownError(DownloadFailure.Offline, kept = true), runDownload())
        ModelDownloader.pruneInstalled(filesDir, cacheDir)
        assertTrue(File(staging(whisper), "base-decoder.int8.onnx.part").exists())
        assertNotNull(ModelDownloader.pausedProgress(whisper))
    }

    @Test fun `one cleanup step that fails doesn't stop the others`() {
        // A marker that can't be written: a link into a folder that doesn't exist.
        val dir = install(marker = false)
        Files.createSymbolicLink(File(dir, INSTALLED_MARKER).toPath(), File(root, "nowhere/marker").toPath())
        File(cacheDir, "sherpa-onnx-old.tar.bz2").writeText("old archive")
        File(filesDir, "model-trash/old-model").mkdirs()
        ModelDownloader.pruneInstalled(filesDir, cacheDir)
        assertFalse(File(cacheDir, "sherpa-onnx-old.tar.bz2").exists())
        assertTrue(trashEmpty())
    }

    @Test fun `delete is refused while the model downloads`() {
        val dir = install()
        assertTrue(ModelDownloader.reserve(whisper))
        assertFalse(ModelDownloader.delete(filesDir, whisper))
        assertTrue(File(dir, INSTALLED_MARKER).exists())
    }

    @Test fun `delete removes the folder at once`() {
        install()
        assertTrue(ModelDownloader.delete(filesDir, whisper))
        assertFalse(installed(whisper).exists())
        assertFalse(ModelDownloader.isInstalled(filesDir, whisper))
        val trash = File(filesDir, "model-trash")
        assertTrue(!trash.exists() || trash.list()!!.isEmpty())
        assertTrue("nothing to delete counts as deleted", ModelDownloader.delete(filesDir, whisper))
    }

    @Test fun `delete still removes the folder when it can't be moved to the trash`() {
        install()
        File(filesDir, "model-trash").writeText("a file where the trash folder would go")
        assertTrue(ModelDownloader.delete(filesDir, whisper))
        assertFalse(installed(whisper).exists())
        assertFalse(ModelDownloader.isInstalled(filesDir, whisper))
    }

    @Test fun `an older install without the marker counts, and pruneInstalled marks it`() {
        val dir = install(marker = false)
        assertTrue(ModelDownloader.isInstalled(filesDir, whisper))
        ModelDownloader.pruneInstalled(filesDir, cacheDir)
        assertTrue(File(dir, INSTALLED_MARKER).exists())
        assertTrue(ModelDownloader.isInstalled(filesDir, whisper))
    }


    @Test fun `an interrupted folder without the marker or a model doesn't count`() {
        val dir = installed(whisper).apply { mkdirs() }
        File(dir, "base-encoder.int8.onnx").writeBytes(encoder)
        assertFalse(ModelDownloader.isInstalled(filesDir, whisper))
    }

    @Test fun `pruneInstalled cleans up everything but running and recent paused downloads`() {
        val base = install()
        File(base, "base-encoder.onnx").writeText("full precision")
        File(base, "test_wavs").mkdirs()
        File(base, "test_wavs/0.wav").writeText("wav")

        val leftovers = File(filesDir, "model-downloads")
        fun leftover(name: String, file: String, ageMs: Long = 0): File {
            val dir = File(leftovers, name).apply { mkdirs() }
            File(dir, file).writeBytes(ByteArray(1_000))
            val time = System.currentTimeMillis() - ageMs
            dir.walk().forEach { it.setLastModified(time) }
            return dir
        }
        val day = 24 * 60 * 60 * 1000L
        val unknown = leftover("not-a-model", "x.part")
        val ofInstalled = leftover(WHISPER, "base-tokens.txt.part")
        val small = MODEL_CATALOG.first { it.archive == "sherpa-onnx-whisper-small" }
        val old = leftover(small.archive, "small-tokens.txt.part", ageMs = PARTIAL_KEEP_MS + day)
        val moonshine = MODEL_CATALOG.first { it.archive == "sherpa-onnx-moonshine-tiny-en-int8" }
        val paused = leftover(moonshine.archive, "preprocess.onnx.part", ageMs = day)
        val parakeet = MODEL_CATALOG.first { it.archive == "sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8" }
        val running = leftover(parakeet.archive, "tokens.txt.part", ageMs = 30 * day)
        assertTrue(ModelDownloader.reserve(parakeet))

        File(cacheDir, "sherpa-onnx-old.tar.bz2").writeText("old archive")
        File(cacheDir, "keep.txt").writeText("other cache")
        File(filesDir, "model-trash/old-model").mkdirs()
        File(filesDir, "model-trash/old-model/encoder.onnx").writeText("x")

        ModelDownloader.pruneInstalled(filesDir, cacheDir)

        assertEquals(
            setOf("base-encoder.int8.onnx", "base-decoder.int8.onnx", "base-tokens.txt", INSTALLED_MARKER),
            base.list()!!.toSet(),
        )
        assertFalse(unknown.exists())
        assertFalse(ofInstalled.exists())
        assertFalse(old.exists())
        assertTrue("a recent paused download stays", paused.exists())
        assertEquals(1_000f / moonshine.downloads.sumOf { it.size }, ModelDownloader.pausedProgress(moonshine)!!, 1e-7f)
        assertTrue("a running download's folder stays", running.exists())
        assertFalse(File(cacheDir, "sherpa-onnx-old.tar.bz2").exists())
        assertTrue(File(cacheDir, "keep.txt").exists())
        val trash = File(filesDir, "model-trash")
        assertTrue("the trash is emptied", !trash.exists() || trash.list()!!.isEmpty())
    }

    // --- Events ---

    @Test fun `a listener that throws stops neither the others nor the download`() {
        ModelDownloader.addListener { _, _ -> throw IllegalStateException("a broken screen") }
        assertEquals(DownloadState.Done, runDownload())
        assertTrue(ModelDownloader.isInstalled(filesDir, whisper))
        assertEquals(DownloadState.Done, eventsOf(whisper).last())
    }

    @Test fun `a listener that throws an Error stops neither the others nor the end`() {
        ModelDownloader.removeListener(listener)
        ModelDownloader.addListener { _, _ -> throw object : Error("a broken screen") {} }
        ModelDownloader.addListener(listener)
        assertEquals(DownloadState.Done, runDownload())
    }

    @Test fun `the end still reaches the listeners when ending the download throws`() {
        val failingPrefs = object : SharedPreferences by FakePrefs() {
            override fun edit(): SharedPreferences.Editor = throw OutOfMemoryError("test: no memory for the edit")
        }
        val failingEnv = DownloadEnv(filesDir, failingPrefs, fake, freeBytes = { free }, syncDirectory = {}, newControl = { InstantControl() })
        ModelDownloader.selectWhenDone(whisper)
        assertTrue(ModelDownloader.reserve(whisper))
        assertTrue(ModelDownloader.download(failingEnv, whisper))
        assertEquals(DownloadState.Done, awaitEnd())
        assertEquals(0, ModelDownloader.activeCount())
        assertNull("the selection is taken even when its write fails", ModelDownloader.pendingSelection())
    }

    @Test fun `progress waiting for a busy main thread is one event with the latest value`() {
        val queue = ConcurrentLinkedQueue<Runnable>()
        ModelDownloader.callbackExecutor = Executor { queue += it }
        startStalled(bytes = 100_000)
        assertTrue("progress was posted", queue.isNotEmpty())
        val latest = ModelDownloader.state(whisper) as DownloadState.Downloading
        assertTrue(latest.progress > encoder.size / total)
        while (queue.isNotEmpty()) queue.poll()!!.run()
        assertEquals(listOf(latest), eventsOf(whisper))

        events.clear()
        ModelDownloader.cancel(whisper)
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (eventsOf(whisper).isEmpty() && System.nanoTime() < until) {
            queue.poll()?.run() ?: Thread.sleep(5)
        }
        assertEquals("a state change is never dropped", listOf(DownloadState.Cancelled), eventsOf(whisper))
    }

    @Test fun `a progress event that runs after the download ended is dropped`() {
        val queue = ConcurrentLinkedQueue<Runnable>()
        ModelDownloader.callbackExecutor = Executor { queue += it }
        assertTrue(ModelDownloader.reserve(whisper))
        assertTrue(ModelDownloader.download(env, whisper))
        val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(10)
        while (ModelDownloader.activeCount() > 0 && System.nanoTime() < until) Thread.sleep(5)
        Thread.sleep(50)
        while (queue.isNotEmpty()) queue.poll()!!.run()
        assertEquals(listOf(DownloadState.Done), eventsOf(whisper))
    }

    /** A Parakeet CTC archive model, served by the fake. */
    private fun ctcArchive(): Model {
        val archive = ByteArrayOutputStream().also { bytes ->
            TarArchiveOutputStream(BZip2CompressorOutputStream(bytes)).use { tar ->
                for ((path, text) in listOf("./$CTC/model.int8.onnx" to "int8", "./$CTC/tokens.txt" to "tokens")) {
                    val content = text.toByteArray()
                    tar.apply { putArchiveEntry(TarArchiveEntry(path).apply { size = content.size.toLong() }); write(content); closeArchiveEntry() }
                }
            }
        }.toByteArray()
        val url = "https://example.test/$CTC.tar.bz2"
        fake.serve(url, archive)
        return Model("Test CTC", CTC, 1, Accuracy.FAIR, ModelLanguages.ENGLISH, ModelFamily.NEMO_CTC, ModelSource.Archive(url, archive.size.toLong(), sha256Hex(archive)))
    }

    private companion object {
        /** Catalog archive names: the test models are configured by the catalog's families. */
        const val WHISPER = "sherpa-onnx-whisper-base"
        const val CTC = "sherpa-onnx-nemo-parakeet_tdt_ctc_110m-en-36000-int8"
    }
}
