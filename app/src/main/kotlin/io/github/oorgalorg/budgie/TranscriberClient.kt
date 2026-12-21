package io.github.oorgalorg.budgie

import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okio.BufferedSink
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit

object TranscriberClient {
    /** [statusCode] is the HTTP status of a failed request, null for network errors and successes. */
    data class Result(val text: String?, val error: String?, val statusCode: Int? = null)

    private const val BASE64_BUFFER_BYTES = 32 * 1024

    fun parseResponse(json: String): Result = TODO("PR 2")

    fun parseResponse(code: Int, body: String): Result = TODO("PR 2")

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

    fun transcribe(
        pcm: ByteArray, target: CloudTarget, language: String = "", handle: Http.CallHandle? = null,
        baseClient: OkHttpClient = Http.client, callback: (Result) -> Unit,
    ): Unit = TODO("PR 2")

    /** The multipart form OpenAI and custom servers get: model, response_format, language (if set), file. */
    fun openAiBody(pcm: ByteArray, model: String, language: String = ""): MultipartBody = TODO("PR 2")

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
