package io.github.oorgalorg.budgie

import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test
import java.io.File
import java.io.InputStream
import java.net.SocketException
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executor
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * The catalog's models through [LocalTranscriber] and the real sherpa-onnx JNI library
 * (docs/specs/04-models-and-downloads.md, "Integration test"). `make integration-test` sets:
 * - SHERPA_JNI_DIR: the desktop libsherpa-onnx-jni.so of the pinned sherpa-onnx version;
 * - BUDGIE_MODELS_DIR: one folder per catalog `archive`;
 * - BUDGIE_TEST_WAV: "Ask not what your country can do for you..." (the Parakeet 0.6B v3 archive's en.wav);
 * - BUDGIE_TEST_WAV_DE, optional: "Alles hat ein Ende, nur die Wurst hat zwei." (its de.wav);
 * - BUDGIE_TEST_WAVS_SENSE_VOICE, optional: a folder with zh, yue, ja and ko.wav (the SenseVoice pack's test_wavs);
 * - BUDGIE_TEST_DOWNLOAD=1, optional: also download two models for real, with a cut connection.
 * Without them every case is skipped.
 */
internal class LocalTranscriberIntegrationTest {
    private val jni = System.getenv("SHERPA_JNI_DIR") != null
    private val modelsDir: File? = System.getenv("BUDGIE_MODELS_DIR")?.let(::File)

    /** The English recording at 16 kHz; skips the case without the library or the recording. */
    private fun english(): FloatArray {
        val audio = TestAudio.fromEnv("BUDGIE_TEST_WAV")
        assumeTrue(jni && audio != null)
        return audio!!
    }

    /** As [english], and the models folder too. */
    private fun englishWithModels(): FloatArray = english().also { assumeTrue(modelsDir != null) }

    private fun germanWithModels(): FloatArray {
        val audio = TestAudio.fromEnv("BUDGIE_TEST_WAV_DE")
        assumeTrue(jni && modelsDir != null && audio != null)
        return audio!!
    }

    private fun countryCount(text: String) =
        Regex("your country", RegexOption.IGNORE_CASE).findAll(text.replace(Regex("[^A-Za-z ]"), " ").replace(Regex(" +"), " ")).count()

    /** The German WAV says "Alles hat ein Ende … zwei." Whisper Base sometimes writes "Divust". */
    private fun keptGerman(text: String) = text.contains("Ende") && text.contains("zwei")

    /** Load [model] from [modelsDir], run [block] and release it. */
    private fun withModel(model: Model, language: String = "", dir: File = File(modelsDir, model.archive), block: (LocalTranscriber) -> Unit) {
        assertTrue("${model.name}: no folder $dir", dir.isDirectory)
        val transcriber = LocalTranscriber.create(dir, 2, language) ?: throw AssertionError("${model.name} doesn't load")
        afterwards({ transcriber.release() }) { block(transcriber) }
    }

    /** Runs [block], then [cleanup] whatever happened, then rethrows what [block] threw. */
    private inline fun afterwards(cleanup: () -> Unit, block: () -> Unit) {
        val outcome = runCatching(block)
        cleanup()
        outcome.getOrThrow()
    }

    // --- 1 to 4: the catalog's models ---

    @Test fun `each catalog model loads and transcribes both sentences`() {
        val audio = englishWithModels()
        for (model in MODEL_CATALOG) withModel(model) { transcriber ->
            val text = transcriber.transcribe(audio, 16_000)
            println("${model.name} heard: $text")
            // A model that drops the recording's end has fewer than two.
            assertTrue("${model.name}: '$text'", countryCount(text) >= 2)
        }
    }

    @Test fun `multilingual models keep German in German`() {
        val audio = germanWithModels()
        for (model in MODEL_CATALOG.filter { "de" in it.languages.codes }) {
            // Canary can't detect the language.
            val languages = when (model.family) {
                ModelFamily.WHISPER, ModelFamily.QWEN -> listOf("", "de")
                ModelFamily.CANARY -> listOf("de")
                else -> listOf("")
            }
            for (language in languages) withModel(model, language) { transcriber ->
                val text = transcriber.transcribe(audio, 16_000)
                println("${model.name} (${language.ifEmpty { "detect" }}): $text")
                assertTrue("${model.name}: '$text'", keptGerman(text))
            }
        }
    }

    @Test fun `SenseVoice transcribes its languages, picked or detected, also over a minute`() {
        val wavs = System.getenv("BUDGIE_TEST_WAVS_SENSE_VOICE")?.let(::File)
        assumeTrue(jni && modelsDir != null && wavs != null)
        // Compared without spaces: digital silence before this Korean clip makes the model space it oddly.
        val said = mapOf("zh" to "时间早上", "yue" to "表达唔到", "ja" to "パンを買う", "ko" to "생각을")
        val model = MODEL_CATALOG.single { it.family == ModelFamily.SENSE_VOICE }
        for ((spoken, words) in said) {
            val (samples, rate) = TestAudio.readWav(File(wavs, "$spoken.wav"))
            val audio = TestAudio.to16k(samples, rate)
            for (language in listOf("", spoken)) withModel(model, language) { transcriber ->
                val text = transcriber.transcribe(audio, 16_000).replace(" ", "")
                println("${model.name} $spoken (${language.ifEmpty { "detect" }}): $text")
                assertTrue("$spoken: '$text'", words in text)
            }
            val copies = 60 * 16_000 / audio.size + 1
            val long = List(copies) { audio + FloatArray(16_000) }.reduce(FloatArray::plus)
            withModel(model, spoken) { transcriber ->
                val found = transcriber.transcribe(long, 16_000).replace(" ", "").split(words).size - 1
                println("${model.name} $spoken, ${long.size / 16_000} s: $found of $copies")
                assertTrue("$spoken: $found of $copies", found >= copies - 1)
            }
        }
    }

    @Test fun `each offered Whisper translates into English and then transcribes German again`() {
        val audio = germanWithModels()
        for (model in MODEL_CATALOG.filter { it.family == ModelFamily.WHISPER && !it.legacy }) withModel(model, "de") { transcriber ->
            assertTrue("${model.name} can translate", transcriber.canTranslateToEnglish)
            val translated = transcriber.transcribe(audio, 16_000, translateToEnglish = true)
            println("${model.name} (to English): $translated")
            assertTrue("${model.name}: '$translated'", Regex("sausage|end", RegexOption.IGNORE_CASE).containsMatchIn(translated))
            assertFalse("${model.name}: '$translated'", translated.contains("Wurst"))
            // The same recognizer, switched back without a reload.
            val again = transcriber.transcribe(audio, 16_000)
            assertTrue("${model.name} afterwards: '$again'", keptGerman(again))
        }
    }

    @Test fun `models that need pieces keep about 70 seconds of speech whole`() {
        val speech = englishWithModels()
        val oneSecond = FloatArray(16_000)
        var long = FloatArray(0)
        var copies = 0
        while (long.size < 70 * 16_000) {
            long += speech + oneSecond
            copies++
        }
        val cut = setOf(ModelFamily.WHISPER, ModelFamily.CANARY, ModelFamily.QWEN)
        val models = MODEL_CATALOG.filter { it.family in cut && File(modelsDir, it.archive).isDirectory }
        assumeTrue("none of them in $modelsDir", models.isNotEmpty())
        for (model in models) withModel(model, "en") { transcriber ->
            val text = transcriber.transcribe(long, 16_000)
            val found = countryCount(text)
            println("${model.name}, ${long.size / 16_000} s: $found of ${2 * copies}: $text")
            // Cut after 30 s it would be under half; more than all means repeated text.
            assertTrue("${model.name}: $found of ${2 * copies}", found in 2 * copies - 2..2 * copies)
        }
    }

    // --- 5 to 7: PR 3's live segmenter, silence trimmer and voice detector ---

    @Test fun `the live segmenter decodes parts at the pauses while audio still comes in`() {
        val speech = englishWithModels()
        val pause = FloatArray(16_000)
        val audio = listOf(pause, speech, pause, speech, pause, speech, pause).reduce(FloatArray::plus)
        // Prefer the 0.6B v3 archive (its en.wav is the English recording); otherwise any Parakeet folder.
        val parakeetArchives = listOf(
            "sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8",
            "sherpa-onnx-parakeet-ultra-int8",
            "sherpa-onnx-nemo-parakeet_tdt_ctc_110m-en-36000-int8",
        )
        val parakeet = parakeetArchives.mapNotNull { archive ->
            MODEL_CATALOG.firstOrNull { it.archive == archive && File(modelsDir, it.archive).isDirectory }
        }.firstOrNull()
        assumeTrue("no Parakeet in $modelsDir", parakeet != null)
        val detector = SileroDetector.load(VAD_MODEL)!!
        val decoder = Executors.newSingleThreadExecutor()
        afterwards({ decoder.shutdown(); detector.release() }) {
            withModel(parakeet!!) { transcriber ->
                val segmenter = LiveSegmenter(detector) { part -> decoder.submit<String?> { transcriber.transcribe(part, 16_000) } }
                var partsBeforeTheEnd = 0
                // 100 ms at a time, as the recorder delivers it.
                for (start in audio.indices step 1_600) {
                    segmenter.feed(audio.copyOfRange(start, minOf(audio.size, start + 1_600)))
                    if (start + 1_600 < audio.size - 16_000) partsBeforeTheEnd = segmenter.partCount
                }
                val live = segmenter.finish() as LiveSegmenter.Result.Text
                println("${parakeet.name} live: ${live.parts} parts, $partsBeforeTheEnd before the end: ${live.text}")
                assertTrue("parts start before the end", partsBeforeTheEnd >= 2)
                assertTrue("a part per phrase at least", live.parts >= 3)
                assertEquals(6, countryCount(live.text))
                // Parts share no audio, so no word is doubled at a join.
                assertNull(Regex("\\b(\\w+)\\W+\\1\\b", RegexOption.IGNORE_CASE).find(live.text)?.value)
            }
        }
    }

    @Test fun `the silence trimmer removes pauses and keeps speech`() {
        val speech = englishWithModels()
        val twoSeconds = FloatArray(2 * 16_000)
        val padded = twoSeconds + speech + twoSeconds + speech + twoSeconds
        val detector = SileroDetector.load(VAD_MODEL)!!
        afterwards({ detector.release() }) {
            assertNull("silence alone", SilenceTrimmer.trim(detector, FloatArray(5 * 16_000)))
            val trimmed = SilenceTrimmer.trim(detector, padded)!!
            println("Trimmed ${padded.size / 16_000.0} s to ${trimmed.size / 16_000.0} s")
            assertTrue("most of the 6 s of pauses are gone", trimmed.size < padded.size - 4 * 16_000)
            assertTrue("the speech stays", trimmed.size >= 2 * speech.size * 0.9)
            val first = MODEL_CATALOG.first()
            withModel(first) { transcriber ->
                val text = transcriber.transcribe(trimmed, 16_000)
                println("${first.name} after trimming: $text")
                assertEquals(4, countryCount(text))
            }
        }
    }

    /** All whole windows of [audio], a flush, and the segments that come out. */
    private fun segments(detector: VoiceDetector, audio: FloatArray): List<IntRange> {
        var at = 0
        while (at + detector.windowSize <= audio.size) {
            detector.acceptWindow(audio, at)
            at += detector.windowSize
        }
        detector.flush()
        return generateSequence { detector.poll() }.toList()
    }

    @Test fun `after a reset the detector counts from 0 again and repeats its segments`() {
        val speech = english()
        val pause = FloatArray(16_000)
        val audio = pause + speech + pause + speech + pause
        val detector = SileroDetector.load(VAD_MODEL)!!
        afterwards({ detector.release() }) {
            assertEquals(512, detector.windowSize)
            val first = segments(detector, audio)
            assertTrue("speech is found", first.isNotEmpty())
            assertTrue("the first segment starts after the opening pause: $first", first.first().first >= 16_000 - 4_800)
            detector.reset()
            assertFalse(detector.inSpeech())
            assertEquals(first, segments(detector, audio))
        }
    }

    @Test fun `a partial window before the flush only makes the open segment of the native VAD longer`() {
        val speech = english()
        // Stops two thirds into the speech, 300 samples into a window.
        val withPause = FloatArray(16_000) + speech.copyOf(speech.size * 2 / 3)
        val audio = withPause.copyOf(withPause.size / 512 * 512 + 300)
        val wholeWindows = audio.size / 512 * 512
        val silero = SileroVadModelConfig(
            model = VAD_MODEL.absolutePath, threshold = 0.4f, minSilenceDuration = Audio.PAUSE_S,
            minSpeechDuration = 0.1f, windowSize = 512, maxSpeechDuration = 30f,
        )
        val vad = Vad(config = VadModelConfig(sileroVadModelConfig = silero, sampleRate = 16_000, numThreads = 1))
        val detector = SileroDetector.load(VAD_MODEL)!!
        fun native(partial: Boolean): List<IntRange> {
            vad.reset()
            for (start in 0 until wholeWindows step 512) vad.acceptWaveform(audio.copyOfRange(start, start + 512))
            if (partial) vad.acceptWaveform(audio.copyOfRange(wholeWindows, audio.size))
            vad.flush()
            val out = mutableListOf<IntRange>()
            while (!vad.empty()) {
                val segment = vad.front()
                val start = segment.start.toInt()
                out += start until start + segment.samples.size
                vad.pop()
            }
            return out
        }
        afterwards({ vad.release(); detector.release() }) {
            val windowsOnly = native(partial = false)
            assertTrue(windowsOnly.isNotEmpty())
            val open = windowsOnly.last()
            assertEquals(windowsOnly.dropLast(1).plusElement(open.first..open.last + 300), native(partial = true))
            assertEquals("SileroDetector uses the app's settings", windowsOnly, segments(detector, audio))
        }
    }

    @Test fun `a damaged model file gives no transcriber instead of ending the process`() {
        assumeTrue(jni)
        val root = Files.createTempDirectory("damaged").toFile()
        afterwards({ root.deleteRecursively() }) {
            val dir = File(root, "sherpa-onnx-nemo-parakeet_tdt_ctc_110m-en-36000-int8").apply { mkdir() }
            File(dir, "model.int8.onnx").writeBytes(ByteArray(4_000) { 1 })
            File(dir, "tokens.txt").writeText("<blk> 0\n")
            assertNull(LocalTranscriber.create(dir, numThreads = 1))
        }
    }

    @Test fun `a detector can be released twice, and no model file means no detector`() {
        english()
        val detector = SileroDetector.load(VAD_MODEL)!!
        detector.release()
        detector.release()
        assertNull(SileroDetector.load(null))
    }

    // --- 8: a real download, cut once in its largest file ---

    /** Cuts the first response for [url] from byte 0 after [cutAt] bytes, as a dropped connection would. */
    private class CuttingFetcher(private val real: RangeFetcher, private val url: String, private val cutAt: Long) : RangeFetcher {
        val froms = CopyOnWriteArrayList<Long>()
        @Volatile var cut = false

        override fun open(url: String, from: Long, onCall: (cancel: () -> Unit) -> Unit): FetchResponse {
            val response = real.open(url, from, onCall)
            if (url != this.url) return response
            froms += from
            if (cut || from != 0L) return response
            cut = true
            val body = object : InputStream() {
                var passed = 0L
                override fun read(): Int = throw UnsupportedOperationException()
                override fun read(b: ByteArray, off: Int, len: Int): Int {
                    if (passed >= cutAt) throw SocketException("cut by the test")
                    val n = response.body.read(b, off, minOf(len.toLong(), cutAt - passed).toInt())
                    if (n > 0) passed += n
                    return n
                }
                override fun close() = response.body.close()
            }
            return FetchResponse(response.code, response.contentRange, response.contentLength, body)
        }
    }

    @Test fun `a real download resumes after a cut connection, installs and transcribes`() {
        assumeTrue(System.getenv("BUDGIE_TEST_DOWNLOAD") == "1")
        val audio = english()
        val root = Files.createTempDirectory("real-download").toFile()
        val ends = LinkedBlockingQueue<DownloadState>()
        val listener: (Model, DownloadState) -> Unit = { _, state ->
            if (state is DownloadState.Done || state is DownloadState.Error || state is DownloadState.Cancelled) ends += state
        }
        ModelDownloader.resetForTest()
        ModelDownloader.callbackExecutor = Executor { it.run() }
        ModelDownloader.addListener(listener)
        afterwards({ ModelDownloader.removeListener(listener); ModelDownloader.resetForTest(); root.deleteRecursively() }) {
            for (archive in listOf(
                "sherpa-onnx-moonshine-tiny-en-int8",
                "sherpa-onnx-nemo-parakeet_tdt_ctc_110m-en-36000-int8",
            )) {
                val model = MODEL_CATALOG.first { it.archive == archive }
                val largest = model.downloads.maxBy { it.size }
                val fetcher = CuttingFetcher(OkHttpFetcher(), largest.url, largest.size / 2)
                val env = DownloadEnv(File(root, "files"), FakePrefs(), fetcher)
                assertTrue(ModelDownloader.reserve(model))
                assertTrue(ModelDownloader.download(env, model))
                assertEquals(archive, DownloadState.Done, ends.poll(30, TimeUnit.MINUTES))
                assertTrue("$archive: the connection was cut", fetcher.cut)
                assertEquals("$archive: resumed where it was cut", listOf(0L, largest.size / 2), fetcher.froms.toList())
                withModel(model, dir = File(root, "files/models/${model.archive}")) { transcriber ->
                    val text = transcriber.transcribe(audio, 16_000)
                    println("$archive, downloaded: $text")
                    assertTrue("$archive: '$text'", countryCount(text) >= 2)
                }
            }
        }
    }

    private companion object {
        val VAD_MODEL = File("src/main/assets/silero_vad.onnx")
    }
}
