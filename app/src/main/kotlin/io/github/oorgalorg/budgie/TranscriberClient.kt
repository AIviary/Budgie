package io.github.oorgalorg.budgie

import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okio.BufferedSink
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.io.InterruptedIOException
import java.util.Base64
import java.util.concurrent.TimeUnit

object TranscriberClient {
    /** [statusCode] is the HTTP status of a failed request, null for network errors and successes. */
    data class Result(val text: String?, val error: String?, val statusCode: Int? = null)

    private const val BASE64_BUFFER_BYTES = 32 * 1024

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
    fun callTimeoutMs(uploadBytes: Long): Long = 90_000L + uploadBytes / 50L

    /**
     * The longest [callTimeoutMs] a recording of [pcmBytes] gets from any provider, for the
     * service's watchdog: that of the base64 WAV OpenRouter is sent, a third more than the WAV.
     */
    fun callTimeoutForPcm(pcmBytes: Int): Long = callTimeoutMs(base64Size(WavWriter.HEADER_SIZE + pcmBytes))

    /** The deadline of one request: by the size of what is uploaded, [body], when it is known. */
    internal fun callTimeoutFor(body: RequestBody?, pcmBytes: Int): Long {
        val bytes = try { body?.contentLength() ?: -1L } catch (_: IOException) { -1L }
        return if (bytes >= 0) callTimeoutMs(bytes) else callTimeoutForPcm(pcmBytes)
    }

    private fun base64Size(bytes: Int): Long = 4L * ((bytes + 2) / 3)

    /**
     * Sends 16 kHz mono PCM16 [pcm] as a WAV file. [language] is an ISO 639-1 code; "" lets the
     * provider detect it. [handle] can cancel the request. [callback] is called exactly once.
     */
    fun transcribe(
        pcm: ByteArray, target: CloudTarget, language: String = "", handle: Http.CallHandle? = null,
        callback: (Result) -> Unit,
    ) {
        if (target.baseUrl.isBlank()) { callback(Result(null, "Set the custom API address in Budgie")); return }
        val request = try {
            when (target.provider) {
                CloudProvider.OPENAI, CloudProvider.CUSTOM -> openAiRequest(pcm, target, language)
                CloudProvider.OPENROUTER -> openRouterRequest(pcm, target, language)
                // cloudTarget never picks it for transcription.
                CloudProvider.ANTHROPIC -> throw IllegalArgumentException("Anthropic doesn't transcribe audio")
                CloudProvider.GEMINI -> throw IllegalArgumentException("Gemini does not transcribe audio")
            }
        } catch (_: IllegalArgumentException) {
            // Not the exception's message: for a refused key header it ends with the key.
            callback(Result(null, requestBuildError(target.baseUrl))); return
        }

        val client = Http.client.newBuilder()
            .callTimeout(callTimeoutFor(request.body, pcm.size), TimeUnit.MILLISECONDS).build()
        client.enqueueText(request, handle,
            failed = { e -> callback(Result(null, networkError(e))) },
            received = { code, body -> callback(parseResponse(code, body)) },
        )
    }

    /** A call timeout reads "Timed out"; anything else keeps OkHttp's message. */
    internal fun networkError(e: IOException): String =
        if (e is InterruptedIOException) "Timed out" else e.message ?: "Network error"

    private fun openAiRequest(pcm: ByteArray, target: CloudTarget, language: String): Request {
        val body = MultipartBody.Builder()
            .setType(MultipartBody.FORM)
            .addFormDataPart("model", target.model)
            .addFormDataPart("response_format", "json")
            .apply { if (language.isNotEmpty()) addFormDataPart("language", language) }
            .addFormDataPart("file", "audio.wav", WavWriter.requestBody(pcm))
            .build()

        return Request.Builder()
            .url("${target.baseUrl}/audio/transcriptions")
            .auth(target)
            .post(body)
            .build()
    }

    /** OpenRouter's STT endpoint also takes multipart now, but JSON with base64 audio is its documented main format. */
    private fun openRouterRequest(pcm: ByteArray, target: CloudTarget, language: String): Request =
        Request.Builder()
            .url("${target.baseUrl}/audio/transcriptions")
            .auth(target)
            .post(openRouterBody(pcm, target.model, language))
            .build()

    /**
     * `{"model", "language"?, "input_audio": {"data": <base64 WAV>, "format": "wav"}}`. The base64
     * is written straight to the connection: building it as a string first held the recording
     * four or five times over (the WAV, its base64, the JSON text and its bytes).
     */
    fun openRouterBody(pcm: ByteArray, model: String, language: String = ""): RequestBody {
        val head = buildString {
            append("{\"model\":").append(JSONObject.quote(model))
            if (language.isNotEmpty()) append(",\"language\":").append(JSONObject.quote(language))
            append(",\"input_audio\":{\"data\":\"")
        }.toByteArray()
        val tail = "\",\"format\":\"wav\"}}".toByteArray()
        val wavSize = WavWriter.HEADER_SIZE + pcm.size
        val base64Size = base64Size(wavSize)
        return object : RequestBody() {
            override fun contentType() = "application/json".toMediaType()
            override fun contentLength() = head.size + base64Size + tail.size
            override fun writeTo(sink: BufferedSink) {
                sink.write(head)
                // Closing the encoder writes its padding; the connection itself stays open.
                val keepOpen = object : FilterOutputStream(sink.outputStream()) {
                    override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
                    override fun close() = flush()
                }
                // Buffered: before Android 13 the encoder writes its output one byte at a time,
                // about 25 million calls into the connection for a 10-minute recording. Closing
                // flushes the buffer, so the body still has exactly contentLength bytes.
                Base64.getEncoder().wrap(BufferedOutputStream(keepOpen, BASE64_BUFFER_BYTES)).use { encoder ->
                    encoder.write(WavWriter.header(pcm.size))
                    encoder.write(pcm)
                }
                sink.write(tail)
            }
        }
    }
}
