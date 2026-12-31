package io.github.oorgalorg.budgie

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/** OpenRouter's public model list, filtered by what a model outputs. */
internal object OpenRouter {
    val BASE_URL: String = checkNotNull(CloudProvider.OPENROUTER.fixedBaseUrl)

    /**
     * The IDs in a `/models` listing whose `architecture.output_modalities` holds [outputModality].
     * An entry without that information is kept, so a schema change doesn't empty the list. Null
     * when [json] is no model list.
     */
    fun parseModels(json: String, outputModality: String): List<String>? =
        modelEntries(json)?.let { entries ->
            tidyIds(entries.filter { it.outputs(outputModality) }.map { it.stringOrNull("id") })
        }

    private fun JSONObject.outputs(modality: String): Boolean {
        val outputs = optJSONObject("architecture")?.optJSONArray("output_modalities") ?: return true
        return (0 until outputs.length()).any { (outputs.opt(it) as? String) == modality }
    }

    /** Fetches the public list (no key is sent) and calls [callback] once with the models or a short error. */
    fun listModels(
        outputModality: String, baseClient: OkHttpClient = Http.client, callback: (List<String>?, UiText?) -> Unit,
    ) {
        val url = "$BASE_URL/models?output_modalities=$outputModality"
        val request = buildRequestOrNull { url(url).get() }
        if (request == null) {
            callback(null, UiText.Raw(requestBuildError(url))); return
        }
        fetchModelList(baseClient, request, { parseModels(it, outputModality) }, callback)
    }
}

/** The `/models` list of OpenAI (filtered by ID, since it has no modality) or of a custom server (unfiltered). */
internal object OpenAiModels {
    /** Every non-blank ID of a `/models` listing, sorted, without duplicates; null when [json] is no model list. */
    fun parseIds(json: String): List<String>? =
        modelEntries(json)?.let { entries -> tidyIds(entries.map { it.stringOrNull("id") }) }

    /** The IDs of an OpenAI listing that can do [task] the way Budgie sends it. */
    fun parseModels(json: String, task: CloudTask): List<String>? =
        parseIds(json)?.filter { id ->
            when (task) {
                CloudTask.TRANSCRIPTION -> transcribes(id.lowercase())
                CloudTask.POST_PROCESSING -> chats(id.lowercase())
            }
        }

    /** Diarize models need a `chunking_strategy` that Budgie doesn't send. */
    private fun transcribes(id: String) = ("transcribe" in id || id.startsWith("whisper")) && "diarize" !in id

    private val NOT_FOR_CHAT = listOf(
        "audio", "realtime", "tts", "transcribe", "image", "search", "embedding", "instruct", "moderation",
        // Models that only work with the Responses API.
        "deep-research", "codex",
    )
    private val O_SERIES = Regex("^o\\d")
    /** `o1-pro`, `gpt-5-pro`, `o3-pro-2025-06-10`: Responses-only too. */
    private val PRO_PART = Regex("-pro(-|$)")

    private fun chats(id: String) =
        (id.startsWith("gpt-") || O_SERIES.containsMatchIn(id)) && NOT_FOR_CHAT.none { it in id } &&
            !PRO_PART.containsMatchIn(id)

    /**
     * Fetches `<base>/models` of [target] with its key, if any, and calls [callback] once: the
     * models of [task] (OpenAI's filtered, a custom server's all), or a short error.
     */
    fun listModels(
        target: CloudTarget, task: CloudTask, baseClient: OkHttpClient = Http.client,
        callback: (List<String>?, UiText?) -> Unit,
    ) {
        val url = "${target.baseUrl}/models"
        val request = buildRequestOrNull { url(url).auth(target).get() }
        if (request == null) {
            callback(null, UiText.Raw(requestBuildError(url))); return
        }
        val filtered = target.provider?.modelList == ModelListKind.OPENAI_FILTERED
        fetchModelList(baseClient, request, { if (filtered) parseModels(it, task) else parseIds(it) }, callback)
    }
}

/** The picker shows a spinner meanwhile; a stalled read would otherwise hold it for two minutes. */
private const val MODEL_LIST_TIMEOUT_MS = 15_000L

/** The objects in the `data` array of a model listing, or null when [json] has no such array. */
private fun modelEntries(json: String): List<JSONObject>? {
    val data = jsonObjectOrNull(json)?.opt("data") as? JSONArray ?: return null
    return (0 until data.length()).mapNotNull { data.opt(it) as? JSONObject }
}

private fun tidyIds(ids: List<String?>): List<String> = ids.filterNotNull().filter { it.isNotBlank() }.distinct().sorted()

/**
 * Sends [request] and calls [callback] exactly once, on OkHttp's thread, with what [parse] made of
 * the body; a body that makes parsing throw gives [UNEXPECTED_RESPONSE].
 */
private fun fetchModelList(
    baseClient: OkHttpClient, request: Request, parse: (String) -> List<String>?,
    callback: (List<String>?, UiText?) -> Unit,
) {
    val client = baseClient.newBuilder().callTimeout(MODEL_LIST_TIMEOUT_MS, TimeUnit.MILLISECONDS).build()
    val unreadable: Pair<List<String>?, UiText?> = null to UiText(R.string.unexpected_response)
    client.enqueueRead(request, null, unreadable,
        failed = { e -> null to ErrorMessages.cloud(networkError(e), null) },
        read = { code, body ->
            if (code !in 200..299) null to ErrorMessages.cloud(apiErrorMessage(code, body), code)
            else parse(body)?.let { it to null } ?: unreadable
        },
    ) { (models, error) -> callback(models, error) }
}

/** What the model picker does for a target. */
sealed interface ModelListSource {
    data object PresetsOnly : ModelListSource
    data class Fetch(val kind: ModelListKind) : ModelListSource
    data class Unavailable(val reason: ModelListBlock) : ModelListSource
}

/** Why the picker can't load a list. */
enum class ModelListBlock { NO_PROVIDER, NEEDS_KEY, NEEDS_ADDRESS, NEEDS_HTTPS }

/** Whether the picker for [task] can load [target]'s model list, or why not. */
fun modelListSource(target: CloudTarget, task: CloudTask): ModelListSource {
    val provider = target.provider?.takeIf { it in task.providers }
        ?: return ModelListSource.Unavailable(ModelListBlock.NO_PROVIDER)
    return when (val kind = provider.modelList) {
        ModelListKind.PRESETS -> ModelListSource.PresetsOnly
        ModelListKind.OPENROUTER_PUBLIC -> ModelListSource.Fetch(kind)
        ModelListKind.OPENAI_FILTERED ->
            if (target.apiKey.isBlank()) ModelListSource.Unavailable(ModelListBlock.NEEDS_KEY) else ModelListSource.Fetch(kind)
        ModelListKind.SERVER_UNFILTERED -> when {
            target.baseUrl.toHttpUrlOrNull() == null ->
                ModelListSource.Unavailable(ModelListBlock.NEEDS_ADDRESS)
            target.usesCleartext && typedHostClass(customAddressHost(target.baseUrl).orEmpty()) == HostClass.PUBLIC ->
                ModelListSource.Unavailable(ModelListBlock.NEEDS_HTTPS)
            else -> ModelListSource.Fetch(kind)
        }
    }
}
