package io.github.oorgalorg.budgie

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.RequestBody
import okio.BufferedSink
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit

/** Cloud transcription: the request for each provider's shape, its deadline, and reading the reply. */
public object TranscriberClient {
    /**
     * A transcript or a cleaned text ([text]), or why there is none ([error]). Both null: nothing
     * was recognized. [statusCode] is the HTTP status of a request the server refused; null otherwise.
     * [PostProcessor] uses this same type.
     */
    data class Result(
        val text: String?,
        val error: String?,
        val statusCode: Int? = null,
    )

    private const val BASE64_BUFFER_BYTES = 32 * 1024
    private val JSON_TYPE = "application/json".toMediaType()

    /**
     * A 2xx body: its `text` (no text and no error when that is JSON `null` or no string), else the
     * error text it carries, else [UNEXPECTED_RESPONSE].
     */
    fun parseResponse(json: String): Result {
        val reply = jsonObjectOrNull(json) ?: return Result(null, UNEXPECTED_RESPONSE)
        if (reply.has("text")) return Result(reply.stringOrNull("text"), null)
        return Result(null, apiErrorText(reply) ?: UNEXPECTED_RESPONSE)
    }

    /** A reply with its status: a 2xx body is read by [parseResponse], anything else is the API's error. */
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
    fun callTimeoutForPcm(pcmBytes: Int): Long = callTimeoutMs(base64WavSize(pcmBytes))

    /** The deadline of one request: by the size of what is uploaded, [body], when it is known. */
    internal fun callTimeoutFor(body: RequestBody?, pcmBytes: Int): Long {
        val bytes = try { body?.contentLength() ?: -1L } catch (_: IOException) { -1L }
        return if (bytes >= 0) callTimeoutMs(bytes) else callTimeoutForPcm(pcmBytes)
    }

    private fun base64Size(bytes: Int): Long = 4L * ((bytes + 2) / 3)

    /**
     * Sends [pcm] (16 kHz mono PCM16) as a WAV in the request shape of [target]'s provider and
     * calls [callback] exactly once: at once on this thread when nothing can be sent (not set up,
     * or a request OkHttp refuses), else on OkHttp's thread. [language] is an ISO 639-1 code; ""
     * lets the provider detect it. [pcm] must not change while the request runs.
     */
    fun transcribe(
        pcm: ByteArray, target: CloudTarget, language: String = "", handle: Http.CallHandle? = null,
        baseClient: OkHttpClient = Http.client, callback: (Result) -> Unit,
    ) {
        val missing = target.missingSetup
        val offer = target.provider?.transcription
        if (missing != null || offer == null) {
            callback(Result(null, "Set the ${missing ?: "cloud provider"} in Budgie")); return
        }
        val upload: RequestBody = when (offer.wire) {
            TranscriptionWire.OPENAI_MULTIPART -> openAiBody(pcm, target.model, language)
            TranscriptionWire.OPENROUTER_JSON -> openRouterBody(pcm, target.model, language)
            TranscriptionWire.GEMINI_INTERACTIONS -> {
                GeminiTranscribe.transcribe(pcm, target, language, handle, baseClient, callback); return
            }
        }
        val url = "${target.baseUrl}/audio/transcriptions"
        val request = buildRequestOrNull { url(url).auth(target).post(upload) }
        if (request == null) {
            callback(Result(null, requestBuildError(url))); return
        }
        // The deadline grows with what is uploaded: base64 for OpenRouter is a third larger.
        val client = baseClient.forKeyOf(target).newBuilder()
            .callTimeout(callTimeoutFor(upload, pcm.size), TimeUnit.MILLISECONDS)
            .build()
        client.enqueueRead(request, handle, Result(null, UNEXPECTED_RESPONSE),
            failed = { e -> Result(null, networkError(e)) },
            read = { code, body -> parseResponse(code, body) },
            deliver = callback,
        )
    }

    /**
     * The languages sent to a cloud service: those OpenAI has long documented for transcription.
     * A service may refuse the code of any other, which would lose the dictation, so it detects them.
     */
    val CLOUD_LANGUAGES: Set<String> = setOf(
        "af", "ar", "hy", "az", "be", "bs", "bg", "ca", "zh", "hr", "cs", "da", "nl", "en", "et", "fi", "fr", "gl", "de",
        "el", "he", "hi", "hu", "is", "id", "it", "ja", "kn", "kk", "ko", "lv", "lt", "mk", "ms", "mr", "mi", "ne", "no",
        "fa", "pl", "pt", "ro", "ru", "sr", "sk", "sl", "es", "sw", "sv", "tl", "ta", "th", "tr", "uk", "ur", "vi", "cy",
    )

    /**
     * The multipart form OpenAI and custom servers get: model, response_format, language (if set),
     * and the WAV as `audio.wav`, written from [pcm] itself with an exact length.
     */
    fun openAiBody(pcm: ByteArray, model: String, language: String = ""): MultipartBody =
        MultipartBody.Builder().setType(MultipartBody.FORM).apply {
            addFormDataPart("model", model)
            addFormDataPart("response_format", "json")
            if (language in CLOUD_LANGUAGES) addFormDataPart("language", language)
            addFormDataPart("file", "audio.wav", WavWriter.requestBody(pcm))
        }.build()

    /**
     * `{"model", "language"?, "input_audio": {"data": <base64 WAV>, "format": "wav"}}`, through
     * [base64WavJson].
     */
    fun openRouterBody(pcm: ByteArray, model: String, language: String = ""): RequestBody {
        val head = buildString {
            append("{\"model\":").append(JSONObject.quote(model))
            if (language in CLOUD_LANGUAGES) append(",\"language\":").append(JSONObject.quote(language))
            append(",\"input_audio\":{\"data\":\"")
        }
        return base64WavJson(head, pcm, "\",\"format\":\"wav\"}}")
    }

    /** The length of the WAV of [pcmBytes] of PCM in base64. */
    internal fun base64WavSize(pcmBytes: Int): Long = base64Size(WavWriter.HEADER_SIZE + pcmBytes)

    /**
     * A JSON body: [head], the WAV of [pcm] in base64, then [tail], with an exact length. The base64
     * is written straight to the connection: building it as a string first held the recording four
     * or five times over (the WAV, its base64, the JSON text and its bytes). The body writes from
     * [pcm] each time, so OkHttp may send it twice.
     */
    internal fun base64WavJson(head: String, pcm: ByteArray, tail: String): RequestBody {
        val headBytes = head.toByteArray()
        val tailBytes = tail.toByteArray()
        // Built once, on the caller's thread: a size the header refuses fails here, not on OkHttp's.
        val wavHeader = WavWriter.header(pcm.size)
        return object : RequestBody() {
            override fun contentType() = JSON_TYPE
            override fun contentLength() = headBytes.size + base64WavSize(pcm.size) + tailBytes.size
            override fun writeTo(sink: BufferedSink) {
                sink.write(headBytes)
                // Closing the encoder writes its padding; the connection itself stays open.
                val keepOpen = object : FilterOutputStream(sink.outputStream()) {
                    override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
                    override fun close() = flush()
                }
                // Buffered: before Android 13 the encoder writes its output one byte at a time,
                // about 25 million calls into the connection for a 10-minute recording. Closing
                // flushes the buffer, so the body still has exactly contentLength bytes.
                Base64.getEncoder().wrap(BufferedOutputStream(keepOpen, BASE64_BUFFER_BYTES)).use { encoder ->
                    encoder.write(wavHeader)
                    encoder.write(pcm)
                }
                sink.write(tailBytes)
            }
        }
    }
}
