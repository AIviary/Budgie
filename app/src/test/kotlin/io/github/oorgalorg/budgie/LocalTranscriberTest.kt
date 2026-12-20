package io.github.oorgalorg.budgie

import io.github.oorgalorg.budgie.TestModels.withDir
import org.junit.Assert.*
import org.junit.Test

class LocalTranscriberTest {
    private val detect = { dir: java.io.File -> LocalTranscriber.detectModelConfig(dir, 1) }

    @Test fun `detects whisper archives with prefixed file names`() = withDir(
        "my-whisper",
        listOf("base.en-encoder.onnx", "base.en-encoder.int8.onnx", "base.en-decoder.onnx", "base.en-decoder.int8.onnx", "base.en-tokens.txt"),
        mapOf("base.en-encoder.int8.onnx" to "whisper-base.en"),
    ) { dir ->
        val config = LocalTranscriber.detectModelConfig(dir, 3)!!.modelConfig
        assertEquals("whisper", config.modelType)
        assertTrue(config.whisper.encoder.endsWith("base.en-encoder.int8.onnx"))
        assertTrue(config.whisper.decoder.endsWith("base.en-decoder.int8.onnx"))
        assertTrue(config.tokens.endsWith("base.en-tokens.txt"))
        assertEquals(3, config.numThreads)
    }

    @Test fun `detects transducer, ctc and moonshine`() {
        withDir("t", listOf("encoder.int8.onnx", "decoder.int8.onnx", "joiner.int8.onnx", "tokens.txt"),
            mapOf("encoder.int8.onnx" to "EncDecRNNTBPEModel")) { dir ->
            assertEquals("nemo_transducer", detect(dir)!!.modelConfig.modelType)
        }
        withDir("c", listOf("model.int8.onnx", "tokens.txt"), mapOf("model.int8.onnx" to "EncDecHybridRNNTCTCBPEModel")) { dir ->
            assertTrue(detect(dir)!!.modelConfig.nemo.model.endsWith("model.int8.onnx"))
        }
        withDir("m", listOf("preprocess.onnx", "encode.int8.onnx", "uncached_decode.int8.onnx", "cached_decode.int8.onnx", "tokens.txt")) { dir ->
            val moonshine = detect(dir)!!.modelConfig.moonshine
            assertTrue(moonshine.encoder.endsWith("encode.int8.onnx"))
            assertTrue(moonshine.uncachedDecoder.endsWith("uncached_decode.int8.onnx"))
            assertTrue(moonshine.cachedDecoder.endsWith("/cached_decode.int8.onnx"))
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
        // SenseVoice and Paraformer have the single model.int8.onnx of a NeMo CTC model.
        for (type in listOf("sense_voice_ctc", "paraformer")) {
            withDir("x", listOf("model.int8.onnx", "tokens.txt"), mapOf("model.int8.onnx" to type)) { dir ->
                assertNull(type, detect(dir))
            }
        }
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

    @Test fun `no tokens means no model`() = withDir("sherpa-onnx-whisper-base", listOf("base-encoder.onnx", "base-decoder.onnx")) { dir ->
        assertNull(detect(dir))
        assertFalse(LocalTranscriber.hasModelFiles(dir))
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

    @Test fun `whisper transcribes in the chosen or detected language instead of translating`() {
        TestModels.withDir("sherpa-onnx-whisper-small", listOf("small-encoder.int8.onnx", "small-decoder.int8.onnx", "small-tokens.txt")) { dir ->
            val auto = LocalTranscriber.detectModelConfig(dir, 2)!!.modelConfig.whisper
            assertEquals("", auto.language)
            assertEquals("transcribe", auto.task)
            assertEquals("de", LocalTranscriber.detectModelConfig(dir, 2, "de")!!.modelConfig.whisper.language)
        }
    }
}
