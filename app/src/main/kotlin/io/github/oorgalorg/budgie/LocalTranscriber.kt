package io.github.oorgalorg.budgie

import android.content.Context
import android.util.Log
import com.k2fsa.sherpa.onnx.OfflineCanaryModelConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineQwen3AsrModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import java.io.File
import java.util.Locale

// docs/specs/04-models-and-downloads.md, "Loading a model".

/** A loaded sherpa-onnx recognizer. Not thread-safe: the service serializes every call. */
class LocalTranscriber private constructor(
    private val recognizer: OfflineRecognizer,
    private val config: OfflineRecognizerConfig,
    /** The user's language as Qwen3-ASR's prompt names it, or null to detect it. */
    private val qwenLanguage: String?,
) {

    /** A multilingual Whisper, which can translate into English; computed once, on first use. */
    val canTranslateToEnglish: Boolean by lazy { isMultilingualWhisper(config) }

    /**
     * The longest piece the model decodes well, or null for a model that takes any length. Canary
     * makes many more mistakes in 7 s pieces and says things twice in 15 s ones; Qwen3-ASR's 512
     * tokens hold a piece and its text up to about 20 s.
     */
    private val maxPieceS: Float? = config.modelConfig.run {
        when {
            whisper.encoder.isNotEmpty() || senseVoice.model.isNotEmpty() -> WhisperChunks.MAX_S
            canary.encoder.isNotEmpty() -> 12f
            qwen3Asr.encoder.isNotEmpty() -> 20f
            else -> null
        }
    }

    /** Loaded with the user's language: Whisper, SenseVoice, Canary and Qwen3-ASR, the models that need pieces too. */
    val usesLanguage: Boolean get() = maxPieceS != null

    /** Blocking. Audio for a model with a [maxPieceS] is decoded in [WhisperChunks] pieces. */
    fun transcribe(samples: FloatArray, sampleRate: Int = Audio.SAMPLE_RATE, translateToEnglish: Boolean = false): String {
        val translating = translateToEnglish && canTranslateToEnglish
        try {
            // Inside the try: a switch that throws half-way is still switched back below.
            if (translating) recognizer.setConfig(withWhisperTask(config, "translate"))
            val ranges = maxPieceS?.let { WhisperChunks.pieces(samples, sampleRate, it) } ?: listOf(samples.indices)
            val whole = ranges.singleOrNull()?.let { it.first == 0 && it.last == samples.lastIndex } == true
            if (whole) return decode(samples, sampleRate)
            val seconds = samples.size.toFloat() / sampleRate
            Log.i(TAG, "Decoding ${"%.1f".format(java.util.Locale.ROOT, seconds)}s of audio in ${ranges.size} pieces")
            return LiveSegmenter.joinParts(ranges.map { decode(samples.copyOfRange(it.first, it.last + 1), sampleRate) })
        } finally {
            // Also after a failed decode: the next dictation must transcribe, not translate.
            if (translating) recognizer.setConfig(config)
        }
    }

    /** One decode of [samples]; the native stream is freed whatever happens. */
    private fun decode(samples: FloatArray, sampleRate: Int): String {
        val stream = recognizer.createStream()
        try {
            stream.acceptWaveform(samples, sampleRate)
            qwenLanguage?.let { stream.setOption("language", it) }
            recognizer.decode(stream)
            return recognizer.getResult(stream).text.trim()
        } finally {
            stream.release()
        }
    }

    /** Frees the native recognizer. */
    fun release() = recognizer.release()

    companion object Loader {
        private const val TAG: String = "LocalTranscriber"

        /** The thread count for an install that never stored `num_threads`: the cores, 1 to 4. */
        val DEFAULT_THREADS: Int get() = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)

        /**
         * Thread count written on a fresh install: half the cores, at least 1 and at most 4.
         * Odd core counts round half down.
         */
        fun defaultThreadsForInstall(cores: Int = Runtime.getRuntime().availableProcessors()): Int =
            (cores / 2).coerceIn(1, 4)

        /** `files/models`. */
        fun modelsDir(ctx: Context): File = File(ctx.filesDir, "models")

        /** Folder names under [modelsDir] holding a recognisable model, sorted by name (cached scan). */
        fun availableModels(ctx: Context): List<String> = cachedScan(modelsDir(ctx)).models

        /** The multilingual Whisper folders among [availableModels], "small" first (cached scan). */
        fun whisperTranslators(ctx: Context): List<String> = cachedScan(modelsDir(ctx)).translators

        /** A scan and what it was made from: each entry's name and modification time. */
        private class Scan(val stamp: List<Pair<String, Long>>, val models: List<String>, val translators: List<String>)

        /** One value, replaced whole, so any thread sees a consistent scan. */
        @Volatile private var lastScan: Scan? = null

        /** The last scan while no folder under [dir] was added, removed or changed; else a new one. */
        private fun cachedScan(dir: File): Scan {
            val stamp = dir.listFiles().orEmpty().map { it.name to it.lastModified() }.sortedBy { it.first }
            lastScan?.takeIf { it.stamp == stamp }?.let { return it }
            val (models, translators) = scanModels(dir)
            return Scan(stamp, models, translators).also { lastScan = it }
        }

        /** The scan's pure core: (models, translators) of [modelsDir], without the cache. */
        fun scanModels(modelsDir: File): Pair<List<String>, List<String>> {
            val models = mutableListOf<String>()
            val translators = mutableListOf<String>()
            val folders = modelsDir.listFiles().orEmpty().filter { it.isDirectory }.sortedBy { it.name }
            for (folder in folders) {
                val config = detectModelConfig(folder, 1) ?: continue
                models += folder.name
                if (isMultilingualWhisper(config)) translators += folder.name
            }
            // The larger Whisper translates better.
            translators.sortWith(compareBy<String>({ !it.contains("small") }, { it }))
            return models to translators
        }

        /**
         * Whether [dir] holds a model Budgie can load. [archive] names it, also when [dir] has another
         * name (`unpacked/`, a staging root), so a catalog model is checked by its family.
         */
        internal fun hasModelFiles(dir: File, archive: String): Boolean = configFor(dir, 1, "", archive) != null

        /** The files the recognizer loads from [dir], named [archive] as for [hasModelFiles], or null if it holds no model. */
        internal fun usedFiles(dir: File, archive: String): List<File>? {
            val model = configFor(dir, 1, "", archive)?.modelConfig ?: return null
            val paths = listOf(
                model.tokens,
                model.whisper.encoder, model.whisper.decoder,
                model.transducer.encoder, model.transducer.decoder, model.transducer.joiner,
                model.moonshine.preprocessor, model.moonshine.encoder,
                model.moonshine.uncachedDecoder, model.moonshine.cachedDecoder,
                model.nemo.model,
                model.senseVoice.model,
                model.canary.encoder, model.canary.decoder,
                // The tokenizer is a folder.
                model.qwen3Asr.convFrontend, model.qwen3Asr.encoder, model.qwen3Asr.decoder, model.qwen3Asr.tokenizer,
            )
            return paths.filter { it.isNotEmpty() }.distinct().map(::File)
        }

        /** A recognizer for [modelDir], or null (logged) when it can't be loaded. */
        fun create(modelDir: File, numThreads: Int, language: String = ""): LocalTranscriber? {
            if (!modelDir.isDirectory) {
                Log.w(TAG, "No model folder ${modelDir.name}")
                return null
            }
            val config = detectModelConfig(modelDir, numThreads, language) ?: run {
                Log.w(TAG, "${modelDir.name} holds no model Budgie can load")
                return null
            }
            // An Error (out of memory, no native library) is left to ModelHolder.loadKey.
            val recognizer = try {
                OfflineRecognizer(assetManager = null, config = config)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load model: ${e.message}")
                return null
            }
            Log.i(TAG, "Loaded model: ${modelDir.name} ($numThreads threads)")
            val qwenLanguage = language.takeIf { config.modelConfig.qwen3Asr.encoder.isNotEmpty() && it in ModelLanguages.QWEN.codes }
            return LocalTranscriber(recognizer, config, qwenLanguage?.let(::qwenName))
        }

        /** The name Qwen3-ASR was trained with, where it isn't the one of [Prefs.LANGUAGES]. */
        private fun qwenName(code: String): String = when (code) {
            "zh" -> "Chinese"
            "tl" -> "Filipino"
            else -> Translation.languageName(code)
        }

        fun isMultilingualWhisper(config: OfflineRecognizerConfig): Boolean {
            val path = config.modelConfig.whisper.encoder
            if (path.isEmpty()) return false
            val encoder = File(path)
            return when (OnnxMetadata.read(encoder)?.get("is_multilingual")) {
                "1" -> true
                "0" -> false
                // No entry: the names of English-only Whisper builds say ".en".
                else -> ".en-" !in encoder.name && encoder.parentFile?.name?.endsWith(".en") != true
            }
        }

        /** The recognizer config for the model in [dir], or null if Budgie doesn't know how to load it. */
        fun detectModelConfig(dir: File, numThreads: Int, language: String = ""): OfflineRecognizerConfig? =
            configFor(dir, numThreads, language, dir.name)

        /** [detectModelConfig], with the family of the catalog model [archive] when it is one. */
        private fun configFor(dir: File, numThreads: Int, language: String, archive: String): OfflineRecognizerConfig? {
            val names = dir.list()?.asList() ?: return null
            // A catalog model is configured by its family, without reading any file.
            val family = MODEL_CATALOG.firstOrNull { it.archive == archive }?.family ?: detectFamily(dir, names) ?: return null
            fun path(part: String): String? = pick(names, part)?.let { File(dir, it).absolutePath }
            val tokens = if (family == ModelFamily.QWEN) "" else File(dir, pickTokens(names) ?: return null).absolutePath
            val model = OfflineModelConfig(tokens = tokens, numThreads = numThreads)
            when (family) {
                ModelFamily.MOONSHINE -> model.moonshine = OfflineMoonshineModelConfig(
                    preprocessor = path("preprocess") ?: return null,
                    encoder = path("encode") ?: return null,
                    uncachedDecoder = path("uncached_decode") ?: return null,
                    cachedDecoder = path("cached_decode") ?: return null,
                )
                ModelFamily.WHISPER -> {
                    model.whisper = OfflineWhisperModelConfig(
                        encoder = path("encoder") ?: return null,
                        decoder = path("decoder") ?: return null,
                        // "" detects; sherpa-onnx's own default "en" makes a multilingual Whisper translate.
                        // Any other code (Cantonese) would end the process in sherpa-onnx.
                        language = language.takeIf { it in ModelLanguages.WHISPER.codes }.orEmpty().let { if (it == "jv") "jw" else it },
                        task = "transcribe",
                        // With 1000, Whisper Base drops the last sentence.
                        tailPaddings = 2000,
                    )
                    model.modelType = "whisper"
                }
                ModelFamily.NEMO_TRANSDUCER -> {
                    model.transducer = OfflineTransducerModelConfig(
                        encoder = path("encoder") ?: return null,
                        decoder = path("decoder") ?: return null,
                        joiner = path("joiner") ?: return null,
                    )
                    model.modelType = "nemo_transducer"
                }
                ModelFamily.NEMO_CTC -> model.nemo = OfflineNemoEncDecCtcModelConfig(model = path("model") ?: return null)
                ModelFamily.SENSE_VOICE -> model.senseVoice = OfflineSenseVoiceModelConfig(
                    model = path("model") ?: return null,
                    // sherpa-onnx refuses any other language; "" detects.
                    language = language.takeIf { it in ModelLanguages.SENSE_VOICE.codes }.orEmpty(),
                )
                ModelFamily.CANARY -> {
                    // It can't detect the language: the user's, else the phone's, else English.
                    val spoken = listOf(language, dictationLanguage(Locale.getDefault())).firstOrNull { it in ModelLanguages.CANARY.codes } ?: "en"
                    model.canary = OfflineCanaryModelConfig(
                        encoder = path("encoder") ?: return null,
                        decoder = path("decoder") ?: return null,
                        srcLang = spoken,
                        // Any other target makes it translate.
                        tgtLang = spoken,
                    )
                }
                ModelFamily.QWEN -> {
                    val tokenizer = File(dir, "tokenizer")
                    // sherpa-onnx may end the process over a missing one.
                    if (QWEN_TOKENIZER.any { !File(tokenizer, it).isFile }) return null
                    model.qwen3Asr = OfflineQwen3AsrModelConfig(
                        convFrontend = path("conv_frontend") ?: return null,
                        encoder = path("encoder") ?: return null,
                        decoder = path("decoder") ?: return null,
                        tokenizer = tokenizer.absolutePath,
                        // The default 128 cuts off 20 s of Thai or Hindi.
                        maxNewTokens = 256,
                    )
                }
            }
            return OfflineRecognizerConfig(modelConfig = model)
        }

        private val QWEN_TOKENIZER = listOf("vocab.json", "merges.txt", "tokenizer_config.json")

        /** [config] with Whisper's task set to [task]; the copies leave [config] itself as it was. */
        private fun withWhisperTask(config: OfflineRecognizerConfig, task: String): OfflineRecognizerConfig {
            val model = config.modelConfig
            return config.copy(modelConfig = model.copy(whisper = model.whisper.copy(task = task)))
        }

        /** The family of a model folder that isn't from the catalog, or null if it is unknown. */
        private fun detectFamily(dir: File, names: List<String>): ModelFamily? {
            fun type(part: String) = pick(names, part)?.let { OnnxMetadata.modelType(File(dir, it)) }.orEmpty()
            val encoder = pick(names, "encoder") != null
            val decoder = pick(names, "decoder") != null
            val family = when {
                pick(names, "preprocess") != null -> ModelFamily.MOONSHINE
                encoder && decoder && pick(names, "joiner") != null ->
                    ModelFamily.NEMO_TRANSDUCER.takeIf { type("encoder").startsWith("EncDec") }
                pick(names, "conv_frontend") != null -> ModelFamily.QWEN
                encoder && decoder -> type("encoder").let { t ->
                    when {
                        t.startsWith("whisper") -> ModelFamily.WHISPER
                        t == "EncDecMultiTaskModel" -> ModelFamily.CANARY
                        else -> null
                    }
                }
                pick(names, "model") != null ->
                    type("model").let { t ->
                        when {
                            t == "sense_voice_ctc" -> ModelFamily.SENSE_VOICE
                            t.startsWith("EncDec") && "CTC" in t -> ModelFamily.NEMO_CTC
                            else -> null
                        }
                    }
                else -> null
            }
            if (family == null) Log.w(TAG, "Unknown model layout in ${dir.name}: ${names.sorted()}")
            return family
        }

        /** The tokens file: `tokens.txt` or `<name>-tokens.txt`, the shortest match. */
        private fun pickTokens(names: List<String>): String? =
            names.filter { it == "tokens.txt" || TOKENS.matches(it) }.minWithOrNull(compareBy<String>({ it.length }, { it }))

        private val TOKENS = Regex("^[\\w.-]+-tokens\\.txt$")

        /**
         * The file `<part>.onnx` or `<part>.int8.onnx`, optionally with a `<name>-`
         * prefix as in the Whisper archives (`base.en-encoder.int8.onnx`); int8 preferred. Nothing
         * else matches, so `encoder-epoch-99-avg-1.onnx` or `encoder_model.ort` are not taken for
         * an `encoder`. ORT-format files (`.ort`) are left out: [detectFamily] checks the
         * `model_type` with [OnnxMetadata], which reads ONNX protobuf, not ORT's FlatBuffers.
         */
        private fun pick(names: List<String>, part: String): String? {
            val pattern = PART_PATTERNS.getOrPut(part) {
                Regex("^(?:[\\w.-]+-)?${Regex.escape(part)}(?:\\.int8)?\\.onnx$")
            }
            val matches = names.filter { pattern.matches(it) }.sorted()
            return matches.firstOrNull { it.contains(".int8.") } ?: matches.firstOrNull()
        }

        /** [pick]'s pattern per part: a handful of names, asked for several times per folder and scan. */
        private val PART_PATTERNS = java.util.concurrent.ConcurrentHashMap<String, Regex>()
    }
}
