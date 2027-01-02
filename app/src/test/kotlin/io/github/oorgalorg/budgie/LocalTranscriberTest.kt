package io.github.oorgalorg.budgie

import io.github.oorgalorg.budgie.TestModels.withDir
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.util.Locale
import java.nio.file.Files

/** Turning a model folder into a recognizer config (docs/specs/04-models-and-downloads.md, "Loading a model"). */
internal class LocalTranscriberTest {
    private val detect = { dir: java.io.File -> LocalTranscriber.detectModelConfig(dir, 1) }

    @Test fun `prefixed Whisper archive names give the encoder, decoder and tokens, with the thread count`() {
        val names = listOf("encoder.onnx", "encoder.int8.onnx", "decoder.onnx", "decoder.int8.onnx", "tokens.txt").map { "tiny.en-$it" }
        withDir("pushed-whisper", names, mapOf("tiny.en-encoder.int8.onnx" to "whisper-tiny.en")) { dir -> assertPrefixedWhisper(dir) }
    }

    private fun assertPrefixedWhisper(dir: File) {
        val model = LocalTranscriber.detectModelConfig(dir, 4)!!.modelConfig
        assertEquals("whisper", model.modelType)
        assertEquals(File(dir, "tiny.en-encoder.int8.onnx").absolutePath, model.whisper.encoder)
        assertEquals(File(dir, "tiny.en-decoder.int8.onnx").absolutePath, model.whisper.decoder)
        assertEquals(File(dir, "tiny.en-tokens.txt").absolutePath, model.tokens)
        assertEquals(4, model.numThreads)
    }

    @Test fun `NeMo transducer, NeMo CTC and Moonshine folders are recognised`() {
        withDir("t", listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt"),
            mapOf("encoder.int8.onnx" to "EncDecRNNTBPEModel")) { dir ->
            val transducer = detect(dir)!!.modelConfig
            assertEquals("nemo_transducer", transducer.modelType)
            assertEquals(File(dir, "joiner.int8.onnx").absolutePath, transducer.transducer.joiner)
        }
        withDir("c", listOf("model.int8.onnx", "tokens.txt"), mapOf("model.int8.onnx" to "EncDecHybridRNNTCTCBPEModel")) { dir ->
            assertEquals(File(dir, "model.int8.onnx").absolutePath, detect(dir)!!.modelConfig.nemo.model)
        }
        withDir("m", listOf("preprocess.onnx", "encode.int8.onnx", "uncached_decode.int8.onnx", "cached_decode.int8.onnx", "tokens.txt")) { dir ->
            val parts = detect(dir)!!.modelConfig.moonshine
            assertEquals(File(dir, "preprocess.onnx").absolutePath, parts.preprocessor)
            assertEquals(File(dir, "encode.int8.onnx").absolutePath, parts.encoder)
            assertEquals(File(dir, "uncached_decode.int8.onnx").absolutePath, parts.uncachedDecoder)
            assertEquals(File(dir, "cached_decode.int8.onnx").absolutePath, parts.cachedDecoder)
        }
        // A Moonshine folder without one of its parts isn't a model.
        withDir("m", listOf("preprocess.onnx", "encode.int8.onnx", "cached_decode.int8.onnx", "tokens.txt")) { dir ->
            assertNull(detect(dir))
        }
    }

    @Test fun `catalog models are configured by their family, without reading the files`() {
        withDir("sherpa-onnx-nemo-parakeet_tdt_ctc_110m-en-36000-int8", listOf("model.int8.onnx", "tokens.txt")) { dir ->
            assertTrue(detect(dir)!!.modelConfig.nemo.model.endsWith("model.int8.onnx"))
        }
        withDir("sherpa-onnx-parakeet-ultra-int8", listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt")) { dir ->
            assertEquals("nemo_transducer", detect(dir)!!.modelConfig.modelType)
        }
        // A catalog folder that is missing a file isn't a model.
        withDir("sherpa-onnx-whisper-small", listOf("small-encoder.int8.onnx", "small-tokens.txt")) { dir ->
            assertNull(detect(dir))
        }
    }

    @Test fun `models that share file names with known ones are refused`() {
        // Paraformer has the single model.int8.onnx of a NeMo CTC model.
        withDir("x", listOf("model.int8.onnx", "tokens.txt"), mapOf("model.int8.onnx" to "paraformer")) { dir -> assertNull(detect(dir)) }
        // Moonshine v2 has an encoder and a decoder but no preprocess.onnx; it isn't Whisper.
        withDir("x", listOf("encoder_model.ort", "decoder_model_merged.ort", "tokens.txt")) { dir -> assertNull(detect(dir)) }
        // Zipformer transducers name their files after the training epoch.
        withDir("x", listOf("encoder-epoch-99-avg-1.int8.onnx", "decoder-epoch-99-avg-1.onnx", "joiner-epoch-99-avg-1.int8.onnx", "tokens.txt")) { dir ->
            assertNull(detect(dir))
        }
        // The right names, but the metadata says otherwise, or there is none.
        withDir("x", listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt"),
            mapOf("encoder.int8.onnx" to "zipformer2")) { dir -> assertNull(detect(dir)) }
        withDir("x", listOf("encoder.int8.onnx", "decoder.int8.onnx", "tokens.txt")) { dir -> assertNull(detect(dir)) }
        withDir("x", listOf("tokens.txt", "README.md")) { dir -> assertNull(detect(dir)) }
    }

    @Test fun `Canary is recognised and always gets a language it knows, never a translation`() {
        for (folder in listOf("sherpa-onnx-nemo-canary-180m-flash-en-es-de-fr-int8", "pushed")) {
            withDir(folder, listOf("encoder.int8.onnx", "decoder.int8.onnx", "tokens.txt"), mapOf("encoder.int8.onnx" to "EncDecMultiTaskModel")) { dir ->
                fun canary(picked: String) = LocalTranscriber.detectModelConfig(dir, 1, picked)!!.modelConfig.canary
                val before = Locale.getDefault()
                try {
                    Locale.setDefault(Locale.FRANCE)
                    for (known in listOf("en", "de", "fr", "es")) assertEquals(known to known, canary(known).let { it.srcLang to it.tgtLang })
                    assertEquals("the phone's", "fr", canary("").srcLang)
                    Locale.setDefault(Locale.ITALY)
                    assertEquals("en", canary("it").srcLang)
                } finally {
                    Locale.setDefault(before)
                }
                assertEquals("", detect(dir)!!.modelConfig.whisper.encoder)
                assertEquals(3, LocalTranscriber.usedFiles(dir, dir.name)!!.size)
            }
        }
    }

    @Test fun `Qwen3-ASR needs its whole tokenizer folder and keeps it`() {
        withDir("sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25", listOf("conv_frontend.onnx", "encoder.int8.onnx", "decoder.int8.onnx")) { dir ->
            assertNull("no tokenizer", detect(dir))
            val tokenizer = File(dir, "tokenizer").apply { mkdir() }
            for (name in listOf("vocab.json", "merges.txt")) File(tokenizer, name).writeText("x")
            assertNull("half a tokenizer", detect(dir))
            File(tokenizer, "tokenizer_config.json").writeText("x")
            File(dir, "README.md").writeText("x")
            val model = detect(dir)!!.modelConfig
            assertEquals(tokenizer.absolutePath, model.qwen3Asr.tokenizer)
            assertEquals("", model.tokens)
            pruneUnusedFiles(dir, dir.name)
            assertEquals(setOf("conv_frontend.onnx", "encoder.int8.onnx", "decoder.int8.onnx", "tokenizer"), dir.list()!!.toSet())
            assertEquals(3, tokenizer.list()!!.size)
        }
    }

    @Test fun `SenseVoice is recognised, keeps its files and gets only a language it knows`() {
        val catalog = "sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17"
        for (folder in listOf(catalog, "pushed")) {
            withDir(folder, listOf("model.int8.onnx", "model.onnx", "tokens.txt"), mapOf("model.int8.onnx" to "sense_voice_ctc")) { dir ->
                fun language(picked: String) = LocalTranscriber.detectModelConfig(dir, 1, picked)!!.modelConfig.senseVoice.language
                assertEquals(File(dir, "model.int8.onnx").absolutePath, detect(dir)!!.modelConfig.senseVoice.model)
                assertEquals("", detect(dir)!!.modelConfig.nemo.model)
                for (known in listOf("zh", "yue", "ja", "ko", "en")) assertEquals(known, language(known))
                for (other in listOf("", "de", "vi")) assertEquals("", language(other))
                assertEquals(setOf("model.int8.onnx", "tokens.txt"), LocalTranscriber.usedFiles(dir, dir.name)!!.map { it.name }.toSet())
            }
        }
    }

    @Test fun `ORT-format files are not picked`() {
        // Their metadata can't be read, so a pushed folder of them could never pass the model_type check.
        withDir("x", listOf("encoder.ort", "decoder.ort", "tokens.txt")) { dir -> assertNull(detect(dir)) }
        withDir("sherpa-onnx-whisper-base", listOf("base-encoder.int8.ort", "base-decoder.int8.ort", "base-tokens.txt")) { dir ->
            assertNull(detect(dir))
        }
    }

    @Test fun `the encoder metadata says whether a Whisper is multilingual`() {
        fun multilingual(folder: String, flag: String?): Boolean {
            var result = false
            withDir(folder, listOf("encoder.int8.onnx", "decoder.int8.onnx", "tokens.txt")) { dir ->
                val metadata = linkedMapOf("model_type" to "whisper-base")
                if (flag != null) metadata["is_multilingual"] = flag
                java.io.File(dir, "encoder.int8.onnx").writeBytes(TestModels.onnx(metadata))
                result = LocalTranscriber.isMultilingualWhisper(detect(dir)!!)
            }
            return result
        }
        // A pushed English-only Whisper with plain names is not offered as a translator.
        assertFalse(multilingual("my-whisper", "0"))
        assertTrue(multilingual("my-whisper", "1"))
        // The metadata wins over a folder name that suggests otherwise.
        assertTrue(multilingual("my-whisper.en", "1"))
        // Without the entry the names decide, as before.
        assertTrue(multilingual("my-whisper", null))
        assertFalse(multilingual("my-whisper.en", null))
    }

    @Test fun `without the metadata an English-only file name means no translation`() = withDir(
        "sherpa-onnx-whisper-base.en",
        listOf("base.en-encoder.int8.onnx", "base.en-decoder.int8.onnx", "base.en-tokens.txt"),
    ) { dir ->
        assertFalse(LocalTranscriber.isMultilingualWhisper(detect(dir)!!))
    }

    @Test fun `a model that isn't Whisper never translates`() = withDir(
        "sherpa-onnx-nemo-parakeet_tdt_ctc_110m-en-36000-int8", listOf("model.int8.onnx", "tokens.txt"),
    ) { dir ->
        assertFalse(LocalTranscriber.isMultilingualWhisper(detect(dir)!!))
    }

    @Test fun `without a tokens file there is no model`() = withDir("sherpa-onnx-whisper-base", listOf("base-encoder.onnx", "base-decoder.onnx")) { dir ->
        assertNull(detect(dir))
        assertFalse("hasModelFiles agrees", LocalTranscriber.hasModelFiles(dir, dir.name))
        assertNull(LocalTranscriber.usedFiles(dir, dir.name))
    }

    @Test fun `the shortest tokens file is taken`() = withDir(
        "sherpa-onnx-whisper-base",
        listOf("base-encoder.int8.onnx", "base-decoder.int8.onnx", "base-tokens.txt", "tokens.txt"),
    ) { dir ->
        assertEquals(File(dir, "tokens.txt").absolutePath, detect(dir)!!.modelConfig.tokens)
    }

    @Test fun `a folder that doesn't exist has no model`() {
        assertNull(LocalTranscriber.detectModelConfig(File("/nonexistent/budgie-models/x"), 1))
        assertNull(LocalTranscriber.create(File("/nonexistent/budgie-models/x"), 1))
    }

    @Test fun `first install thread default is half the cores, at most 4`() {
        assertEquals(1, LocalTranscriber.defaultThreadsForInstall(1))
        assertEquals(1, LocalTranscriber.defaultThreadsForInstall(2))
        assertEquals(1, LocalTranscriber.defaultThreadsForInstall(3))
        assertEquals(2, LocalTranscriber.defaultThreadsForInstall(4))
        assertEquals(3, LocalTranscriber.defaultThreadsForInstall(6))
        assertEquals(3, LocalTranscriber.defaultThreadsForInstall(7))
        assertEquals(4, LocalTranscriber.defaultThreadsForInstall(8))
        assertEquals(4, LocalTranscriber.defaultThreadsForInstall(12))
    }

    @Test fun `the fallback thread count is the cores, from 1 to 4`() {
        val cores = Runtime.getRuntime().availableProcessors()
        val threads = LocalTranscriber.DEFAULT_THREADS
        assertTrue(threads in 1..4)
        if (cores in 1..4) assertEquals(cores, threads)
        if (cores > 4) assertEquals(4, threads)
    }

    @Test fun `Whisper transcribes in the picked language, or detects it, and never translates by default`() = withDir(
        "sherpa-onnx-whisper-small", listOf("small-encoder.int8.onnx", "small-decoder.int8.onnx", "small-tokens.txt"),
    ) { dir ->
        val detected = LocalTranscriber.detectModelConfig(dir, 2)!!.modelConfig.whisper
        assertEquals("", detected.language)
        assertEquals("transcribe", detected.task)
        val german = LocalTranscriber.detectModelConfig(dir, 2, language = "de")!!.modelConfig
        assertEquals("de", german.whisper.language)
        fun language(picked: String) = LocalTranscriber.detectModelConfig(dir, 2, picked)!!.modelConfig.whisper.language
        assertEquals("sherpa-onnx ends the process on a code Whisper lacks", "", language("yue"))
        assertEquals("Whisper's own code for Javanese", "jw", language("jv"))
        assertEquals("transcribe", german.whisper.task)
    }

    @Test fun `Whisper pads 2000 tail frames and is loaded as whisper`() = withDir(
        "sherpa-onnx-whisper-base", listOf("base-encoder.int8.onnx", "base-decoder.int8.onnx", "base-tokens.txt"),
    ) { dir ->
        val config = detect(dir)!!.modelConfig
        assertEquals(2000, config.whisper.tailPaddings)
        assertEquals("the family sherpa-onnx is told", "whisper", config.modelType)
    }

    @Test fun `usedFiles lists exactly the files the recognizer loads`() {
        withDir(
            "sherpa-onnx-whisper-base",
            listOf("base-encoder.onnx", "base-encoder.int8.onnx", "base-decoder.onnx", "base-decoder.int8.onnx", "base-tokens.txt", "README.md"),
        ) { dir ->
            assertEquals(
                setOf("base-encoder.int8.onnx", "base-decoder.int8.onnx", "base-tokens.txt").map { File(dir, it).absolutePath }.toSet(),
                LocalTranscriber.usedFiles(dir, dir.name)!!.map { it.absolutePath }.toSet(),
            )
            assertEquals(3, LocalTranscriber.usedFiles(dir, dir.name)!!.size)
        }
        withDir("sherpa-onnx-moonshine-tiny-en-int8", listOf(
            "preprocess.onnx", "encode.int8.onnx", "encode.onnx", "uncached_decode.int8.onnx", "cached_decode.int8.onnx", "tokens.txt",
        )) { dir ->
            assertEquals(
                setOf("preprocess.onnx", "encode.int8.onnx", "uncached_decode.int8.onnx", "cached_decode.int8.onnx", "tokens.txt"),
                LocalTranscriber.usedFiles(dir, dir.name)!!.map { it.name }.toSet(),
            )
        }
        withDir("sherpa-onnx-parakeet-ultra-int8", listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt")) { dir ->
            assertEquals(setOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt"),
                LocalTranscriber.usedFiles(dir, dir.name)!!.map { it.name }.toSet())
        }
        withDir("sherpa-onnx-nemo-parakeet_tdt_ctc_110m-en-36000-int8", listOf("model.int8.onnx", "model.onnx", "tokens.txt")) { dir ->
            assertEquals(setOf("model.int8.onnx", "tokens.txt"), LocalTranscriber.usedFiles(dir, dir.name)!!.map { it.name }.toSet())
            assertTrue(LocalTranscriber.hasModelFiles(dir, dir.name))
        }
    }

    @Test fun `scanModels lists recognisable folders by name and translators small first`() {
        val models = Files.createTempDirectory("scan").toFile()
        try {
            fun whisper(name: String, multilingual: String) {
                val dir = File(models, name).apply { mkdirs() }
                File(dir, "encoder.int8.onnx").writeBytes(TestModels.onnx(linkedMapOf("model_type" to "whisper-base", "is_multilingual" to multilingual)))
                File(dir, "decoder.int8.onnx").writeText("x")
                File(dir, "tokens.txt").writeText("x")
            }
            whisper("b-whisper-base", "1")
            whisper("c-whisper-small", "1")
            whisper("a-whisper-small.en", "0")
            whisper("d-whisper-medium", "1")
            File(models, "e-ctc").mkdirs()
            File(models, "e-ctc/model.int8.onnx").writeBytes(TestModels.onnx(mapOf("model_type" to "EncDecCTCModelBPE")))
            File(models, "e-ctc/tokens.txt").writeText("x")
            File(models, "f-empty").mkdirs()
            File(models, "g-file.txt").writeText("not a folder")

            val (found, translators) = LocalTranscriber.scanModels(models)
            assertEquals(listOf("a-whisper-small.en", "b-whisper-base", "c-whisper-small", "d-whisper-medium", "e-ctc"), found)
            assertEquals(listOf("c-whisper-small", "b-whisper-base", "d-whisper-medium"), translators)
            assertEquals(emptyList<String>() to emptyList<String>(), LocalTranscriber.scanModels(File(models, "missing")))
        } finally {
            models.deleteRecursively()
        }
    }
}
