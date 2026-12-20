package io.github.oorgalorg.budgie

import okhttp3.*
import org.json.JSONObject

object OpenRouter {
    const val BASE_URL = "https://openrouter.ai/api/v1"

    /**
     * Model IDs whose output modalities include [outputModality] ("transcription" or "text"), sorted.
     * Entries without architecture info are kept so a schema change doesn't empty the list.
     */
    fun parseModels(json: String, outputModality: String): List<String> {
        val data = JSONObject(json).getJSONArray("data")
        return (0 until data.length()).mapNotNull { i ->
            val model = data.getJSONObject(i)
            val modalities = model.optJSONObject("architecture")?.optJSONArray("output_modalities")
            val matches = modalities == null ||
                (0 until modalities.length()).any { modalities.opt(it) == outputModality }
            model.stringOrNull("id")?.takeIf { matches && it.isNotBlank() }
        }.distinct().sorted()
    }

    /** Fetch available models. The endpoint is public, no API key needed. Callback fires on a background thread. */
    fun listModels(outputModality: String, callback: (List<String>?, String?) -> Unit) {
        val url = "$BASE_URL/models?output_modalities=$outputModality"
        fetch(Request.Builder().url(url).build(), callback) { parseModels(it, outputModality) }
    }
}

object OpenAiModels {
    private val NOT_CHAT = listOf("audio", "realtime", "tts", "transcribe", "image", "search", "embedding", "instruct", "moderation")
    private val O_SERIES = Regex("^o\\d")

    /**
     * OpenAI's `/v1/models` has no modality info, so filter by ID: speech-to-text models for
     * [CloudTask.TRANSCRIPTION], chat models (gpt-*, o-series) for [CloudTask.POST_PROCESSING].
     * The diarize models are left out: they need a `chunking_strategy` that Budgie doesn't send.
     */
    fun parseModels(json: String, task: CloudTask): List<String> {
        val data = JSONObject(json).getJSONArray("data")
        return (0 until data.length()).mapNotNull { data.getJSONObject(it).stringOrNull("id") }
            .filter { id ->
                when (task) {
                    CloudTask.TRANSCRIPTION -> ("transcribe" in id || id.startsWith("whisper")) && "diarize" !in id
                    CloudTask.POST_PROCESSING ->
                        (id.startsWith("gpt-") || O_SERIES.containsMatchIn(id)) && NOT_CHAT.none { it in id }
                }
            }
            .distinct().sorted()
    }

    /**
     * `/models` of OpenAI (needs the API key) or of a custom OpenAI-compatible server. Custom
     * servers name models freely, so their list isn't filtered. Callback fires on a background thread.
     */
    fun listModels(target: CloudTarget, task: CloudTask, callback: (List<String>?, String?) -> Unit) {
        val request = try {
            Request.Builder().url("${target.baseUrl}/models").auth(target).build()
        } catch (e: IllegalArgumentException) {
            callback(null, "Invalid API address"); return
        }
        fetch(request, callback) {
            if (target.provider == CloudProvider.CUSTOM) parseIds(it) else parseModels(it, task)
        }
    }

    fun parseIds(json: String): List<String> {
        val data = JSONObject(json).getJSONArray("data")
        return (0 until data.length()).mapNotNull { data.getJSONObject(it).stringOrNull("id") }
            .filter { it.isNotBlank() }.distinct().sorted()
    }
}

/** The picker waits for the list with a spinner: without a deadline a stalled read holds it for 120 s. */
private const val MODEL_LIST_TIMEOUT_S = 15L
private val modelListClient by lazy {
    Http.client.newBuilder().callTimeout(MODEL_LIST_TIMEOUT_S, java.util.concurrent.TimeUnit.SECONDS).build()
}

private fun fetch(request: Request, callback: (List<String>?, String?) -> Unit, parse: (String) -> List<String>) {
    modelListClient.enqueueText(request,
        failed = { e -> callback(null, if (e is java.io.InterruptedIOException) "Timed out" else e.message ?: "Network error") },
        received = { code, body ->
            if (code !in 200..299) callback(null, apiErrorMessage(code, body))
            else {
                val models = try { parse(body) } catch (e: Exception) { callback(null, e.message ?: "Parse error"); null }
                if (models != null) callback(models, null)
            }
        },
    )
}
