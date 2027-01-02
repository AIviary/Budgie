package io.github.oorgalorg.budgie

import androidx.annotation.StringRes

// docs/specs/04-models-and-downloads.md, "The catalog". Each size and SHA-256 below is the
// published file's, pinned to a commit, so a download can be checked byte for byte. ModelCatalogTest
// checks the catalog's structure; app/src/test/resources/model_catalog.txt lists the same downloads
// for CI fixture fetch.

/** One loose file of a model on Hugging Face: its name (or `folder/name`), byte size and pinned SHA-256. */
data class ModelFile(val name: String, val size: Long, val sha256: String)

/** Where a model's files come from. */
sealed interface ModelSource {
    /** Loose files under [baseUrl], which is pinned to a commit (`…/resolve/<40 hex>`). */
    data class Files(val baseUrl: String, val files: List<ModelFile>) : ModelSource

    /** One `<archive>.tar.bz2` from the sherpa-onnx `asr-models` release. */
    data class Archive(val url: String, val size: Long, val sha256: String) : ModelSource
}

/** How sherpa-onnx loads a model; an installed catalog model is configured by this. */
enum class ModelFamily { NEMO_CTC, NEMO_TRANSDUCER, WHISPER, MOONSHINE, SENSE_VOICE, CANARY, QWEN }

/** How accurate a model is, best first: its line in a model row, and the sentence of the assistant's offline choice. */
enum class Accuracy(@StringRes val text: Int, @StringRes val offline: Int) {
    EXCELLENT(R.string.accuracy_excellent, R.string.offline_accuracy_excellent),
    GOOD(R.string.accuracy_good, R.string.offline_accuracy_good),
    FAIR(R.string.accuracy_fair, R.string.offline_accuracy_fair),
    BASIC(R.string.accuracy_basic, R.string.offline_accuracy_basic),
}

/** The languages a model understands ([Prefs.LANGUAGES] codes); [including] names one of them. */
enum class ModelLanguages(val codes: Set<String>, @StringRes val text: Int, @StringRes val including: Int? = null) {
    ENGLISH(setOf("en"), R.string.languages_english),
    EUROPEAN(
        setOf(
            "bg", "hr", "cs", "da", "nl", "en", "et", "fi", "fr", "de", "el", "hu", "it",
            "lv", "lt", "mt", "pl", "pt", "ro", "ru", "sk", "sl", "es", "sv", "uk",
        ),
        R.string.languages_european, R.string.languages_european_including,
    ),
    WHISPER(
        Prefs.LANGUAGES.map { it.first }.toSet() - setOf("", "yue"),
        R.string.languages_whisper, R.string.languages_whisper_including,
    ),
    SENSE_VOICE(setOf("zh", "yue", "ja", "ko", "en"), R.string.languages_sense_voice),
    CANARY(setOf("en", "de", "fr", "es"), R.string.languages_canary),
    QWEN(
        setOf(
            "zh", "en", "yue", "ar", "de", "fr", "es", "pt", "id", "it", "ko", "ru", "th", "vi", "ja",
            "tr", "hi", "ms", "nl", "sv", "da", "fi", "pl", "cs", "tl", "fa", "el", "hu", "mk", "ro",
        ),
        R.string.languages_qwen, R.string.languages_qwen_including,
    ),
}

/**
 * A model Budgie offers. [archive] names the install folder under `files/models/` and is the
 * value stored in `model_name`; [sizeMb] is the installed size in decimal MB. A [legacy] model is
 * no longer offered and is listed only while installed.
 */
data class Model(val name: String, val archive: String, val sizeMb: Int, val accuracy: Accuracy, val languages: ModelLanguages,
                 val family: ModelFamily, val source: ModelSource, val legacy: Boolean = false)

/** One file to fetch for a model. */
data class RemoteFile(val url: String, val fileName: String, val size: Long, val sha256: String)

/** The files to fetch, in order: `"$baseUrl/$name"` per loose file, or the one archive. */
val Model.downloads: List<RemoteFile>
    get() = when (val from = source) {
        is ModelSource.Files -> from.files.map { f ->
            RemoteFile(url = "${from.baseUrl}/${f.name}", fileName = f.name, size = f.size, sha256 = f.sha256)
        }
        is ModelSource.Archive ->
            listOf(RemoteFile(url = from.url, fileName = "$archive.tar.bz2", size = from.size, sha256 = from.sha256))
    }

private const val HUGGING_FACE = "https://huggingface.co"
private const val ASR_MODELS_RELEASE = "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models"

/** Loose files of the Hugging Face repository [repo] at [commit]. */
private fun huggingFace(repo: String, commit: String, vararg files: ModelFile): ModelSource =
    ModelSource.Files(baseUrl = "$HUGGING_FACE/$repo/resolve/$commit", files = files.toList())

/** In list order: English-only models, then multilingual ones, then the legacy ones. */
val MODEL_CATALOG: List<Model> = listOf(
    Model(
        name = "Parakeet 110M",
        archive = "sherpa-onnx-nemo-parakeet_tdt_ctc_110m-en-36000-int8",
        sizeMb = 132,
        accuracy = Accuracy.GOOD,
        languages = ModelLanguages.ENGLISH,
        family = ModelFamily.NEMO_CTC,
        // No complete mirror of this model exists, so it comes as the release archive.
        source = ModelSource.Archive(
            url = "$ASR_MODELS_RELEASE/sherpa-onnx-nemo-parakeet_tdt_ctc_110m-en-36000-int8.tar.bz2",
            size = 104_337_827L,
            sha256 = "17f945007b52ccd8b7200ffc7c5652e9e8e961dfdf479cefcabd06cf5703630b",
        ),
    ),
    Model(
        name = "Whisper Base",
        archive = "sherpa-onnx-whisper-base",
        sizeMb = 161,
        accuracy = Accuracy.BASIC,
        languages = ModelLanguages.WHISPER,
        family = ModelFamily.WHISPER,
        source = huggingFace(
            repo = "csukuangfj/sherpa-onnx-whisper-base",
            commit = "bb53ee204431c90d314c1cc08d28d23e5b7927cc",
            ModelFile(name = "base-encoder.int8.onnx", size = 29_120_534L,
                sha256 = "0b8fb1304b6109976038efff5ace81720e00386f3ff6b54ee8c75291ca0a1e11"),
            ModelFile(name = "base-decoder.int8.onnx", size = 130_672_026L,
                sha256 = "9759d217388a01b3a4c7c15533201067b48ae819c4daafc8624e64b9409dc02d"),
            ModelFile(name = "base-tokens.txt", size = 816_730L,
                sha256 = "b34b360dbb493e781e479794586d661700670d65564001f23024971d1f2fa126"),
        ),
    ),
    Model(
        name = "Whisper Small",
        archive = "sherpa-onnx-whisper-small",
        sizeMb = 375,
        accuracy = Accuracy.FAIR,
        languages = ModelLanguages.WHISPER,
        family = ModelFamily.WHISPER,
        source = huggingFace(
            repo = "csukuangfj/sherpa-onnx-whisper-small",
            commit = "8f3c18b358db4d1f2fc1eae49d75cd20989e4309",
            ModelFile(name = "small-encoder.int8.onnx", size = 112_442_483L,
                sha256 = "4cbe7b22fa9026b843b60a68640c747de05bafb1a11b57edc0e66c232d9f33a9"),
            ModelFile(name = "small-decoder.int8.onnx", size = 262_226_114L,
                sha256 = "acad50b5c782696e91b55914cc5ab4f756f1532f76e22aa6fc615f39fb69a8ee"),
            ModelFile(name = "small-tokens.txt", size = 816_730L,
                sha256 = "b34b360dbb493e781e479794586d661700670d65564001f23024971d1f2fa126"),
        ),
    ),
    Model(
        name = "SenseVoice Small",
        archive = "sherpa-onnx-sense-voice-zh-en-ja-ko-yue-int8-2024-07-17",
        sizeMb = 240,
        accuracy = Accuracy.GOOD,
        languages = ModelLanguages.SENSE_VOICE,
        family = ModelFamily.SENSE_VOICE,
        // Not the 2025-09-09 pack: that one is a Cantonese fine-tune, which garbles Japanese and Korean.
        source = huggingFace(
            repo = "csukuangfj/sherpa-onnx-sense-voice-zh-en-ja-ko-yue-2024-07-17",
            commit = "2365baeacb507f821a0c8120fcee3d484dba7a07",
            ModelFile(name = "model.int8.onnx", size = 239_233_841L,
                sha256 = "c71f0ce00bec95b07744e116345e33d8cbbe08cef896382cf907bf4b51a2cd51"),
            ModelFile(name = "tokens.txt", size = 315_894L,
                sha256 = "f449eb28dc567533d7fa59be34e2abca8784f771850c78a47fb731a31429a1dc"),
        ),
    ),
    Model(
        name = "Parakeet Ultra",
        archive = "sherpa-onnx-parakeet-ultra-int8",
        sizeMb = 672,
        accuracy = Accuracy.EXCELLENT,
        languages = ModelLanguages.EUROPEAN,
        family = ModelFamily.NEMO_TRANSDUCER,
        source = huggingFace(
            repo = "csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-ultra-int8",
            commit = "4b0343cafa24552cee726dedd0c36d7aaf97d87d",
            ModelFile(name = "encoder.int8.onnx", size = 653_312_951L,
                sha256 = "11c856ea0e80397aeff33bdb14ff80e7adf67d331da1797626a9c57b16aa1250"),
            ModelFile(name = "decoder.int8.onnx", size = 11_845_274L,
                sha256 = "1fab98fe6c12aded87d2da66272cc9e148d0a0044ce3850a12fe56302ec4a922"),
            ModelFile(name = "joiner.int8.onnx", size = 6_355_277L,
                sha256 = "8a71aaccfdba3d451775507a889afd2257d2e754463fd81095a8c8f290f924c2"),
            ModelFile(name = "tokens.txt", size = 93_939L,
                sha256 = "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d"),
        ),
    ),
    Model(
        name = "Canary 180M Flash",
        archive = "sherpa-onnx-nemo-canary-180m-flash-en-es-de-fr-int8",
        sizeMb = 207,
        accuracy = Accuracy.GOOD,
        languages = ModelLanguages.CANARY,
        family = ModelFamily.CANARY,
        source = huggingFace(
            repo = "csukuangfj/sherpa-onnx-nemo-canary-180m-flash-en-es-de-fr-int8",
            commit = "9077164e0d3dd1d5353743e89ceaa1d3a770838c",
            ModelFile(name = "encoder.int8.onnx", size = 132_678_643L,
                sha256 = "7a75b4e2a5857a6dcc0819503bbe3fad66943db4a3ccf21d3f27c633667d303f"),
            ModelFile(name = "decoder.int8.onnx", size = 74_437_848L,
                sha256 = "e41a2ab9c0c2fe81a1e8ade5a45fb02a74bc4db7d1f91b89a54a25e2cf79cba2"),
            ModelFile(name = "tokens.txt", size = 53_555L,
                sha256 = "2dae6fc7815f9640645e0c765522b278ee0cef49b482d91f6913e334628d3e77"),
        ),
    ),
    Model(
        name = "Qwen3-ASR 0.6B",
        archive = "sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25",
        sizeMb = 987,
        accuracy = Accuracy.GOOD,
        languages = ModelLanguages.QWEN,
        family = ModelFamily.QWEN,
        source = huggingFace(
            repo = "csukuangfj2/sherpa-onnx-qwen3-asr-0.6B-int8-2026-03-25",
            commit = "68818b2313fe77bd06f6a7c5068ff3ef59d02b8a",
            ModelFile(name = "conv_frontend.onnx", size = 44_148_281L,
                sha256 = "d22dc4423e0940e49884e903d2ea2f7e5567c14fc1aed97e4e26d6b8f208ef9e"),
            ModelFile(name = "encoder.int8.onnx", size = 182_491_662L,
                sha256 = "60748d3e6744a57c9c91e1b17424a6c2990567e8adceb0783940c03ed98fa9d9"),
            ModelFile(name = "decoder.int8.onnx", size = 755_914_231L,
                sha256 = "4f6885be5959ae26af3089d38ee7972c5fafbeeb1cf8d5e76eab6d8b61ca5771"),
            ModelFile(name = "tokenizer/merges.txt", size = 1_671_853L,
                sha256 = "8831e4f1a044471340f7c0a83d7bd71306a5b867e95fd870f74d0c5308a904d5"),
            ModelFile(name = "tokenizer/tokenizer_config.json", size = 12_487L,
                sha256 = "4942d005604266809309cabc9f4e9cb89ce855d59b14681fdc0e1cc62ea26c4c"),
            ModelFile(name = "tokenizer/vocab.json", size = 2_776_833L,
                sha256 = "ca10d7e9fb3ed18575dd1e277a2579c16d108e32f27439684afa0e10b1440910"),
        ),
    ),
    // Parakeet Ultra replaced it; kept so existing installs can use or delete it.
    Model(
        name = "Parakeet 0.6B v3",
        archive = "sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8",
        sizeMb = 671,
        accuracy = Accuracy.EXCELLENT,
        languages = ModelLanguages.EUROPEAN,
        family = ModelFamily.NEMO_TRANSDUCER,
        source = huggingFace(
            repo = "csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8",
            commit = "2bda32ec70b097a55adaa07d9a7173915b43cc78",
            ModelFile(name = "encoder.int8.onnx", size = 652_184_281L,
                sha256 = "acfc2b4456377e15d04f0243af540b7fe7c992f8d898d751cf134c3a55fd2247"),
            ModelFile(name = "decoder.int8.onnx", size = 11_845_275L,
                sha256 = "179e50c43d1a9de79c8a24149a2f9bac6eb5981823f2a2ed88d655b24248db4e"),
            ModelFile(name = "joiner.int8.onnx", size = 6_355_277L,
                sha256 = "3164c13fc2821009440d20fcb5fdc78bff28b4db2f8d0f0b329101719c0948b3"),
            ModelFile(name = "tokens.txt", size = 93_939L,
                sha256 = "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d"),
        ),
        legacy = true,
    ),
    // Parakeet 110M replaced it; kept so existing installs can use or delete it.
    Model(
        name = "Moonshine Tiny",
        archive = "sherpa-onnx-moonshine-tiny-en-int8",
        sizeMb = 124,
        accuracy = Accuracy.FAIR,
        languages = ModelLanguages.ENGLISH,
        family = ModelFamily.MOONSHINE,
        source = huggingFace(
            repo = "csukuangfj/sherpa-onnx-moonshine-tiny-en-int8",
            commit = "bf2b762c076d8ea61e2af0b3851c9564fb77552e",
            ModelFile(name = "preprocess.onnx", size = 6_800_738L,
                sha256 = "f33addce61a143460fe753b5ee5b7db255e5140b5b779c065b94f6c83ff0bf4e"),
            ModelFile(name = "encode.int8.onnx", size = 18_249_187L,
                sha256 = "8774dfba578de027ec6595c2c654a0836434489bc963a0db124a7f181f571acb"),
            ModelFile(name = "uncached_decode.int8.onnx", size = 53_216_096L,
                sha256 = "216737000dd5881a17aa043f6bbd286add33e4c3b0ae257153e2ec15438bdc41"),
            ModelFile(name = "cached_decode.int8.onnx", size = 45_264_830L,
                sha256 = "2aff28bba6a03d8dcf5c9feac45462629bae37317442299f28115ad09da773f6"),
            ModelFile(name = "tokens.txt", size = 436_688L,
                sha256 = "1165c2aeb9f72f457a83be2d459a09054f27490acd9b41bd43794dfd25e296ea"),
        ),
        legacy = true,
    ),
    // The multilingual Whisper Base replaced it; kept so existing installs can use or delete it.
    Model(
        name = "Whisper Base (English, older)",
        archive = "sherpa-onnx-whisper-base.en",
        sizeMb = 161,
        accuracy = Accuracy.BASIC,
        languages = ModelLanguages.ENGLISH,
        family = ModelFamily.WHISPER,
        source = huggingFace(
            repo = "csukuangfj/sherpa-onnx-whisper-base.en",
            commit = "59eea950fc76df2453efb57e6c0fd334548e8ffe",
            ModelFile(name = "base.en-encoder.int8.onnx", size = 29_120_534L,
                sha256 = "ef6b936f4c9b1d90a3b68634b60c4ed8576b26172b33c2535ec0e933c9edb823"),
            ModelFile(name = "base.en-decoder.int8.onnx", size = 130_669_978L,
                sha256 = "f7162ad6db2dbef16cfaeaa7f945b9d7dd9c1b8d472f6aca82f2273d185e4d41"),
            ModelFile(name = "base.en-tokens.txt", size = 835_554L,
                sha256 = "306cd27f03c1a714eca7108e03d66b7dc042abe8c258b44c199a7ed9838dd930"),
        ),
        legacy = true,
    ),
)
