package com.evilknivel.phonewhisper

import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.io.InterruptedIOException
import java.util.Base64
import java.util.concurrent.TimeUnit

object TranscriberClient {
    /** [statusCode] is the HTTP status of a failed request, null for network errors and successes. */
    data class Result(val text: String?, val error: String?, val statusCode: Int? = null)

    /** A `text` of JSON `null` means nothing was recognized, like an empty one. */
    fun parseResponse(json: String): Result = try {
        val obj = JSONObject(json)
        when {
            obj.has("text") -> Result(obj.stringOrNull("text"), null)
            obj.has("error") -> Result(null, obj.optJSONObject("error")?.stringOrNull("message") ?: "API error")
            else -> Result(null, "Unknown response")
        }
    } catch (e: Exception) {
        Result(null, e.message ?: "Parse error")
    }

    /** Successful bodies are parsed; error bodies give the API's message, or `HTTP <code>` if they have none. */
    fun parseResponse(code: Int, body: String): Result =
        if (code in 200..299) parseResponse(body) else Result(null, apiErrorMessage(code, body), code)

    /**
     * The whole request, upload included, must finish within this: a minute and a half plus
     * the upload at about 400 kbit/s, so slow mobile data still works but nothing waits forever.
     */
    fun callTimeoutMs(wavBytes: Int): Long = 90_000L + wavBytes / 50L

    /**
     * [language] is an ISO 639-1 code; "" lets the provider detect it. [handle] can cancel the
     * request. [callback] is called exactly once.
     */
    fun transcribe(
        wavData: ByteArray, target: CloudTarget, language: String = "", handle: Http.CallHandle? = null,
        callback: (Result) -> Unit,
    ) {
        if (target.baseUrl.isBlank()) { callback(Result(null, "Set the custom API address in Budgie")); return }
        val request = try {
            when (target.provider) {
                CloudProvider.OPENAI, CloudProvider.CUSTOM -> openAiRequest(wavData, target, language)
                CloudProvider.OPENROUTER -> openRouterRequest(wavData, target, language)
                // cloudTarget never picks it for transcription.
                CloudProvider.ANTHROPIC -> throw IllegalArgumentException("Anthropic doesn't transcribe audio")
            }
        } catch (e: IllegalArgumentException) {
            callback(Result(null, "Invalid API address: ${e.message}")); return
        }

        val client = Http.client.newBuilder().callTimeout(callTimeoutMs(wavData.size), TimeUnit.MILLISECONDS).build()
        client.enqueueText(request, handle,
            failed = { e -> callback(Result(null, networkError(e))) },
            received = { code, body -> callback(parseResponse(code, body)) },
        )
    }

    /** A call timeout reads "timeout"; anything else keeps OkHttp's message. */
    internal fun networkError(e: IOException): String =
        if (e is InterruptedIOException) "Timed out" else e.message ?: "Network error"

    private fun openAiRequest(wavData: ByteArray, target: CloudTarget, language: String): Request {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("model", target.model)
            .addFormDataPart("response_format", "json")
            .apply { if (language.isNotEmpty()) addFormDataPart("language", language) }
            .addFormDataPart("file", "audio.wav", wavData.toRequestBody("audio/wav".toMediaType()))
            .build()

        return Request.Builder()
            .url("${target.baseUrl}/audio/transcriptions")
            .auth(target)
            .post(body)
            .build()
    }

    /** OpenRouter's STT endpoint also takes multipart now, but JSON with base64 audio is its documented main format. */
    private fun openRouterRequest(wavData: ByteArray, target: CloudTarget, language: String): Request =
        Request.Builder()
            .url("${target.baseUrl}/audio/transcriptions")
            .auth(target)
            .post(openRouterBody(wavData, target.model, language).toRequestBody("application/json".toMediaType()))
            .build()

    fun openRouterBody(wavData: ByteArray, model: String, language: String = ""): String = JSONObject().apply {
        put("model", model)
        if (language.isNotEmpty()) put("language", language)
        put("input_audio", JSONObject().apply {
            put("data", Base64.getEncoder().encodeToString(wavData))
            put("format", "wav")
        })
    }.toString()
}
