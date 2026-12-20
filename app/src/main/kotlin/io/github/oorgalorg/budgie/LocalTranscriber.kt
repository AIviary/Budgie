package io.github.oorgalorg.budgie

import android.content.Context
import android.util.Log
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineMoonshineModelConfig
import com.k2fsa.sherpa.onnx.OfflineNemoEncDecCtcModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTransducerModelConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import java.io.File

/**
 * Local on-device transcription via sherpa-onnx.
 * Models are loaded from the app's files/models/ dir. Not thread-safe: callers must not
 * [release] while [transcribe] is running.
 */
class LocalTranscriber private constructor(
    private val recognizer: OfflineRecognizer,
    private val config: OfflineRecognizerConfig,
) {
    /** Only Whisper can translate, and only into English. */
    val canTranslateToEnglish by lazy { isMultilingualWhisper(config) }

    /** Whisper Base drops later sentences in a long window; audio is decoded in [WhisperChunks]. */
    val isWhisper get() = config.modelConfig.whisper.encoder.isNotEmpty()

    /** The language Whisper was loaded with ("" = detect); the other models ignore it. */
    val language get() = config.modelConfig.whisper.language

    /**
     * Transcribe raw PCM float samples. Blocking — call from background thread. With
     * [translateToEnglish], a multilingual Whisper model translates instead of transcribing.
     */
    fun transcribe(samples: FloatArray, sampleRate: Int = Audio.SAMPLE_RATE, translateToEnglish: Boolean = false): String {
        val translate = translateToEnglish && canTranslateToEnglish
        try {
            if (translate) recognizer.setConfig(withTask("translate"))
            val pieces = if (isWhisper) WhisperChunks.pieces(samples, sampleRate) else listOf(samples.indices)
            if (pieces.size == 1 && pieces[0] == samples.indices) return decode(samples, sampleRate)
            Log.i(TAG, "Whisper: ${samples.size / sampleRate}s of audio in ${pieces.size} pieces")
            return LiveSegmenter.joinParts(pieces.map { decode(samples.copyOfRange(it.first, it.last + 1), sampleRate) })
        } finally {
            // Restored even if switching or decoding failed, so the next dictation transcribes.
            if (translate) recognizer.setConfig(config)
        }
    }

    private fun decode(samples: FloatArray, sampleRate: Int): String {
        val stream = recognizer.createStream()
        try {
            stream.acceptWaveform(samples, sampleRate)
            recognizer.decode(stream)
            return recognizer.getResult(stream).text.trim()
        } finally {
            stream.release()
        }
    }

    private fun withTask(task: String) = config.copy(
        modelConfig = config.modelConfig.copy(whisper = config.modelConfig.whisper.copy(task = task))
    )

    /** Free the native recognizer. A model like Parakeet Ultra holds several hundred MB. */
    fun release() = recognizer.release()

    companion object {
        private const val TAG = "LocalTranscriber"

        /**
         * Fallback CPU threads for an existing install that never stored `num_threads`:
         * 4, or fewer on phones with fewer cores.
         */
        val DEFAULT_THREADS get() = Runtime.getRuntime().availableProcessors().coerceIn(1, 4)

        /**
         * Thread count written on a fresh install: half the cores, at least 1 and at most 4.
         * Odd core counts round half down.
         */
        fun defaultThreadsForInstall(cores: Int = Runtime.getRuntime().availableProcessors()): Int =
            (cores / 2).coerceIn(1, 4)

        fun modelsDir(ctx: Context) = File(ctx.filesDir, "models")

        /**
         * What [scan] found, and the folders (name and modification time) it looked at. Adding or
         * removing a model, or a file in one, changes a modification time, so the next call scans
         * again; otherwise the folders aren't read again (that took a while on the main thread).
         */
        private class Scan(val key: List<Pair<String, Long>>, val models: List<String>, val translators: List<String>)
        @Volatile private var lastScan: Scan? = null

        private fun scan(ctx: Context): Scan {
            val dirs = modelsDir(ctx).listFiles()?.filter { it.isDirectory }?.sortedBy { it.name }.orEmpty()
            val key = dirs.map { it.name to it.lastModified() }
            lastScan?.takeIf { it.key == key }?.let { return it }
            val configs = dirs.mapNotNull { dir -> detectModelConfig(dir, 1)?.let { dir.name to it } }
            val translators = configs.filter { isMultilingualWhisper(it.second) }.map { it.first }
                .sortedByDescending { if (it.contains("small")) 1 else 0 }
            return Scan(key, configs.map { it.first }, translators).also { lastScan = it }
        }

        /** Model dir names under files/models/ that contain a recognizable model. */
        fun availableModels(ctx: Context): List<String> = scan(ctx).models

        fun hasModelFiles(dir: File) = detectModelConfig(dir, 1) != null

        /** The files the recognizer loads from [dir], or null if it holds no recognizable model. */
        fun usedFiles(dir: File): List<File>? {
            val c = detectModelConfig(dir, 1)?.modelConfig ?: return null
            return listOf(
                c.tokens,
                c.transducer.encoder, c.transducer.decoder, c.transducer.joiner,
                c.whisper.encoder, c.whisper.decoder,
                c.moonshine.preprocessor, c.moonshine.encoder, c.moonshine.uncachedDecoder, c.moonshine.cachedDecoder,
                c.nemo.model,
            ).filter { it.isNotEmpty() }.map(::File)
        }

        /**
         * Create a LocalTranscriber for the given model directory. Returns null on failure.
         * [language] ("" = detect) only matters for multilingual Whisper models.
         */
        fun create(modelDir: File, numThreads: Int, language: String = ""): LocalTranscriber? {
            if (!modelDir.isDirectory) {
                Log.e(TAG, "Model dir not found: $modelDir")
                return null
            }

            val config = detectModelConfig(modelDir, numThreads, language) ?: run {
                Log.e(TAG, "Could not detect model type in $modelDir")
                return null
            }

            return try {
                val recognizer = OfflineRecognizer(assetManager = null, config = config)
                Log.i(TAG, "Loaded model: ${modelDir.name} ($numThreads threads)")
                LocalTranscriber(recognizer, config)
            } catch (e: Exception) {
                Log.e(TAG, "Failed to load model: ${e.message}")
                null
            }
        }

        /** Installed multilingual Whisper models, the larger (better translating) first. */
        fun whisperTranslators(ctx: Context): List<String> = scan(ctx).translators

        /**
         * English-only Whisper models (`base.en`) cannot translate. The encoder says which it is
         * (`is_multilingual`, "1" or "0", in the metadata sherpa-onnx's Whisper export writes);
         * the file and folder names decide only when that entry can't be read, since a model
         * copied over by hand can have any name.
         */
        fun isMultilingualWhisper(config: OfflineRecognizerConfig): Boolean {
            val encoder = config.modelConfig.whisper.encoder
            if (encoder.isEmpty()) return false
            val file = File(encoder)
            when (OnnxMetadata.read(file)?.get("is_multilingual")) {
                "1" -> return true
                "0" -> return false
            }
            return !file.name.contains(".en-") && file.parentFile?.name?.endsWith(".en") != true
        }

        /**
         * The recognizer config for the model in [dir], or null if Budgie doesn't know how to load
         * it. The folder is listed once. A catalog model (the folder is named after its archive)
         * is configured as its [Model.family] says. Any other folder, such as one copied over with
         * `make push-model`, must match one of the known layouts exactly, and its `model_type`
         * ([OnnxMetadata]) must say the same: SenseVoice, Paraformer and Moonshine v2, for example,
         * share file names with these but need settings Budgie doesn't have, so they are refused
         * instead of being loaded wrongly.
         */
        fun detectModelConfig(dir: File, numThreads: Int, language: String = ""): OfflineRecognizerConfig? {
            val names = dir.list()?.toList() ?: return null
            val tokens = pickTokens(names) ?: return null
            val family = MODEL_CATALOG.firstOrNull { it.archive == dir.name }?.family
                ?: detectFamily(dir, names)
                ?: return null
            fun path(part: String) = pick(names, part)?.let { File(dir, it).absolutePath }
            val modelConfig = when (family) {
                ModelFamily.MOONSHINE -> OfflineModelConfig(
                    moonshine = OfflineMoonshineModelConfig(
                        preprocessor = path("preprocess") ?: return null,
                        encoder = path("encode") ?: return null,
                        uncachedDecoder = path("uncached_decode") ?: return null,
                        cachedDecoder = path("cached_decode") ?: return null,
                    ),
                )
                ModelFamily.WHISPER -> OfflineModelConfig(
                    // sherpa-onnx defaults to language "en", which makes a multilingual Whisper
                    // translate other languages into English. "" detects the language.
                    whisper = OfflineWhisperModelConfig(
                        encoder = path("encoder") ?: return null,
                        decoder = path("decoder") ?: return null,
                        language = language,
                        task = "transcribe",
                        // With the default 1000, Whisper Base drops the last sentence of a recording.
                        tailPaddings = 2000,
                    ),
                    modelType = "whisper",
                )
                ModelFamily.NEMO_TRANSDUCER -> OfflineModelConfig(
                    transducer = OfflineTransducerModelConfig(
                        encoder = path("encoder") ?: return null,
                        decoder = path("decoder") ?: return null,
                        joiner = path("joiner") ?: return null,
                    ),
                    modelType = "nemo_transducer",
                )
                ModelFamily.NEMO_CTC -> OfflineModelConfig(
                    nemo = OfflineNemoEncDecCtcModelConfig(model = path("model") ?: return null),
                )
            }
            return OfflineRecognizerConfig(
                modelConfig = modelConfig.copy(tokens = File(dir, tokens).absolutePath, numThreads = numThreads),
            )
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
                encoder && decoder -> ModelFamily.WHISPER.takeIf { type("encoder").startsWith("whisper") }
                pick(names, "model") != null ->
                    type("model").let { t -> ModelFamily.NEMO_CTC.takeIf { t.startsWith("EncDec") && "CTC" in t } }
                else -> null
            }
            if (family == null) Log.w(TAG, "Unknown model layout in ${dir.name}: ${names.sorted()}")
            return family
        }

        /** `tokens.txt`, or `<name>-tokens.txt` as in the sherpa-onnx Whisper archives. */
        private fun pickTokens(names: List<String>): String? =
            names.filter { it == "tokens.txt" || TOKENS.matches(it) }.minByOrNull { it.length }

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
