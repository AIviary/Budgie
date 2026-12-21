package io.github.oorgalorg.budgie

import okhttp3.OkHttpClient

// PR 2 (docs/specs/02-cloud-requests.md, "Model lists for the picker"): rewritten from the
// description. Only the interface is left here; bodies are TODO("PR 2").

object OpenRouter {
    val BASE_URL: String get() = TODO("PR 2")

    fun parseModels(json: String, outputModality: String): List<String>? = TODO("PR 2")

    fun listModels(
        outputModality: String, baseClient: OkHttpClient = Http.client, callback: (List<String>?, String?) -> Unit,
    ): Unit = TODO("PR 2")
}

object OpenAiModels {
    fun parseModels(json: String, task: CloudTask): List<String>? = TODO("PR 2")

    fun parseIds(json: String): List<String>? = TODO("PR 2")

    fun listModels(
        target: CloudTarget, task: CloudTask, baseClient: OkHttpClient = Http.client,
        callback: (List<String>?, String?) -> Unit,
    ): Unit = TODO("PR 2")
}

/** What the model picker does for a target. */
sealed interface ModelListSource {
    data object PresetsOnly : ModelListSource
    data class Fetch(val kind: ModelListKind) : ModelListSource
    data class Unavailable(val reason: ModelListBlock) : ModelListSource
}

/** Why the picker can't load a list. */
enum class ModelListBlock { NO_PROVIDER, NEEDS_KEY, NEEDS_ADDRESS, NEEDS_HTTPS }

fun modelListSource(target: CloudTarget, task: CloudTask): ModelListSource = TODO("PR 2")
