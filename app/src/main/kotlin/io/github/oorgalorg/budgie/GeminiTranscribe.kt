package io.github.oorgalorg.budgie

import android.util.Log
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody
import okhttp3.RequestBody.Companion.toRequestBody
import okio.BufferedSink
import org.json.JSONObject
import java.io.BufferedOutputStream
import java.io.FilterOutputStream
import java.io.IOException
import java.util.Base64
import java.util.concurrent.TimeUnit

/**
 * Gemini speech-to-text through the Interactions API (`POST /v1beta/interactions`)
 * with model [DEFAULT_MODEL]. Inline WAV is used while the JSON request stays under
 * [INLINE_LIMIT_BYTES]. A larger recording is uploaded with the Files API first.
 */
object GeminiTranscribe {
    const val DEFAULT_MODEL = "gemini-transcribe-1"
    /** Audio docs: keep the whole request under 20 MB for inline audio. */
    const val INLINE_LIMIT_BYTES = 20L * 1024 * 1024
    private const val BASE64_BUFFER_BYTES = 32 * 1024
    private const val FILE_POLL_MS = 500L
    private const val FILE_POLL_TRIES = 40
    private val JSON = "application/json".toMediaType()

    data class UploadedFile(val name: String, val uri: String, val state: String)

    fun modelId(model: String): String = model.removePrefix("models/").trim()

    fun inlineRequestBytes(pcmBytes: Int, model: String, language: String): Long {
        val head = interactionHead(model, language) + "\"data\":\""
        val tail = "\",\"mime_type\":\"audio/wav\"}" + interactionTail(language)
        val wavSize = WavWriter.HEADER_SIZE + pcmBytes
        val base64Size = 4L * ((wavSize + 2) / 3)
        return head.toByteArray().size + base64Size + tail.toByteArray().size
    }

    fun needsUpload(pcmBytes: Int, model: String, language: String): Boolean =
        inlineRequestBytes(pcmBytes, model, language) > INLINE_LIMIT_BYTES

    fun transcribe(
        pcm: ByteArray, target: CloudTarget, language: String, handle: Http.CallHandle?,
        baseClient: OkHttpClient = Http.client, callback: (TranscriberClient.Result) -> Unit,
    ) {
        val client = baseClient.newBuilder()
            .callTimeout(TranscriberClient.callTimeoutForPcm(pcm.size), TimeUnit.MILLISECONDS)
            .build()
        if (needsUpload(pcm.size, target.model, language)) {
            uploadThenTranscribe(client, pcm, target, language, handle, callback)
        } else {
            sendInteraction(client, target, inlineBody(pcm, target.model, language), handle, callback)
        }
    }

    fun parseResponse(code: Int, body: String): TranscriberClient.Result =
        if (code in 200..299) parseInteraction(body)
        else TranscriberClient.Result(null, apiErrorMessage(code, body), code)

    fun parseInteraction(json: String): TranscriberClient.Result = try {
        val obj = JSONObject(json)
        when {
            obj.has("error") -> TranscriberClient.Result(
                null, obj.optJSONObject("error")?.stringOrNull("message")?.takeIf { it.isNotBlank() } ?: "API error",
            )
            obj.stringOrNull("status") == "failed" || obj.stringOrNull("status") == "cancelled" ->
                TranscriberClient.Result(null, interactionError(obj) ?: "Gemini transcription failed")
            obj.stringOrNull("status") == "incomplete" ->
                TranscriberClient.Result(null, "The transcript was cut off (too long)")
            else -> {
                val text = transcriptText(obj)
                if (text.isNullOrBlank()) TranscriberClient.Result(null, null)
                else TranscriberClient.Result(text, null)
            }
        }
    } catch (_: Exception) {
        TranscriberClient.Result(null, UNEXPECTED_RESPONSE)
    }

    fun parseUploadedFile(json: String): UploadedFile? = try {
        val obj = JSONObject(json)
        val file = obj.optJSONObject("file") ?: obj
        val name = file.stringOrNull("name")?.takeIf { it.isNotBlank() } ?: return null
        val uri = file.stringOrNull("uri")?.takeIf { it.isNotBlank() } ?: return null
        val state = when (val raw = file.opt("state")) {
            is String -> raw
            is JSONObject -> raw.stringOrNull("name").orEmpty()
            null -> ""
            else -> ""
        }
        UploadedFile(name, uri, state)
    } catch (_: Exception) {
        null
    }

    fun inlineBody(pcm: ByteArray, model: String, language: String): RequestBody {
        val head = interactionHead(model, language) + "\"data\":\""
        val tail = "\",\"mime_type\":\"audio/wav\"}" + interactionTail(language)
        return object : RequestBody() {
            override fun contentType() = JSON
            override fun contentLength() = inlineRequestBytes(pcm.size, model, language)
            override fun writeTo(sink: BufferedSink) {
                sink.writeUtf8(head)
                val keepOpen = object : FilterOutputStream(sink.outputStream()) {
                    override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
                    override fun close() = flush()
                }
                Base64.getEncoder().wrap(BufferedOutputStream(keepOpen, BASE64_BUFFER_BYTES)).use { encoder ->
                    encoder.write(WavWriter.header(pcm.size))
                    encoder.write(pcm)
                }
                sink.writeUtf8(tail)
            }
        }
    }

    fun uriBody(model: String, language: String, uri: String): String =
        interactionHead(model, language) + "\"uri\":" + JSONObject.quote(uri) +
            ",\"mime_type\":\"audio/wav\"}" + interactionTail(language)

    private fun interactionHead(model: String, language: String): String = buildString {
        append("{\"model\":").append(JSONObject.quote(modelId(model)))
        append(",\"store\":false")
        append(",\"input\":[{\"type\":\"audio\",")
    }

    private fun interactionTail(language: String): String = buildString {
        append("]")
        append(",\"generation_config\":{\"transcription_config\":{\"mode\":\"verbatim\"")
        if (language.isNotEmpty()) {
            append(",\"language_codes\":[").append(JSONObject.quote(language)).append(']')
        }
        append("}}}")
    }

    private fun transcriptText(obj: JSONObject): String? {
        obj.stringOrNull("output_text")?.let { return it }
        val steps = obj.optJSONArray("steps") ?: return null
        return buildString {
            for (i in 0 until steps.length()) {
                val content = steps.optJSONObject(i)?.optJSONArray("content") ?: continue
                for (j in 0 until content.length()) {
                    val part = content.optJSONObject(j) ?: continue
                    if (part.stringOrNull("type") == "text" || part.has("text")) {
                        part.stringOrNull("text")?.let(::append)
                    }
                }
            }
        }
    }

    private fun interactionError(obj: JSONObject): String? =
        obj.optJSONObject("error")?.stringOrNull("message")?.takeIf { it.isNotBlank() }
            ?: obj.stringOrNull("error")?.takeIf { it.isNotBlank() }

    private fun sendInteraction(
        client: OkHttpClient, target: CloudTarget, body: RequestBody, handle: Http.CallHandle?,
        callback: (TranscriberClient.Result) -> Unit, uploaded: UploadedFile? = null,
    ) {
        val request = try {
            Request.Builder()
                .url("${target.baseUrl}/interactions")
                .auth(target)
                .post(body)
                .build()
        } catch (_: IllegalArgumentException) {
            deleteQuietly(client, target, uploaded)
            callback(TranscriberClient.Result(null, requestBuildError(target.baseUrl))); return
        }
        client.enqueueText(request, handle,
            failed = { e ->
                deleteQuietly(client, target, uploaded)
                callback(TranscriberClient.Result(null, networkError(e)))
            },
            received = { code, responseBody ->
                deleteQuietly(client, target, uploaded)
                callback(parseResponse(code, responseBody))
            },
        )
    }

    private fun uploadThenTranscribe(
        client: OkHttpClient, pcm: ByteArray, target: CloudTarget, language: String,
        handle: Http.CallHandle?, callback: (TranscriberClient.Result) -> Unit,
    ) {
        val wav = WavWriter.requestBody(pcm)
        val origin = target.baseUrl.removeSuffix("/v1beta").removeSuffix("/")
        val start = try {
            Request.Builder()
                .url("$origin/upload/v1beta/files")
                .auth(target)
                .header("X-Goog-Upload-Protocol", "resumable")
                .header("X-Goog-Upload-Command", "start")
                .header("X-Goog-Upload-Header-Content-Length", wav.contentLength().toString())
                .header("X-Goog-Upload-Header-Content-Type", "audio/wav")
                .post("""{"file":{"display_name":"audio.wav"}}""".toRequestBody(JSON))
                .build()
        } catch (_: IllegalArgumentException) {
            callback(TranscriberClient.Result(null, requestBuildError(target.baseUrl))); return
        }
        enqueue(client, start, handle,
            failed = { e -> callback(TranscriberClient.Result(null, networkError(e))) },
            received = { code, body, headers ->
                if (code !in 200..299) {
                    callback(TranscriberClient.Result(null, apiErrorMessage(code, body), code)); return@enqueue
                }
                val uploadUrl = headers["X-Goog-Upload-URL"] ?: headers["x-goog-upload-url"]
                if (uploadUrl.isNullOrBlank()) {
                    callback(TranscriberClient.Result(null, "Gemini file upload did not start")); return@enqueue
                }
                finishUpload(client, uploadUrl, wav, target, language, handle, callback)
            },
        )
    }

    private fun finishUpload(
        client: OkHttpClient, uploadUrl: String, wav: RequestBody, target: CloudTarget, language: String,
        handle: Http.CallHandle?, callback: (TranscriberClient.Result) -> Unit,
    ) {
        // The address comes from the server's reply: one that is no URL must not throw here.
        val request = try {
            Request.Builder()
                .url(uploadUrl)
                .header("X-Goog-Upload-Offset", "0")
                .header("X-Goog-Upload-Command", "upload, finalize")
                .post(wav)
                .build()
        } catch (_: IllegalArgumentException) {
            callback(TranscriberClient.Result(null, "Gemini file upload did not start")); return
        }
        client.enqueueText(request, handle,
            failed = { e -> callback(TranscriberClient.Result(null, networkError(e))) },
            received = { code, body ->
                if (code !in 200..299) {
                    callback(TranscriberClient.Result(null, apiErrorMessage(code, body), code)); return@enqueueText
                }
                val file = parseUploadedFile(body)
                if (file == null) {
                    callback(TranscriberClient.Result(null, "Gemini file upload returned no file")); return@enqueueText
                }
                waitUntilReady(client, file, target, language, handle, callback, triesLeft = FILE_POLL_TRIES)
            },
        )
    }

    private fun waitUntilReady(
        client: OkHttpClient, file: UploadedFile, target: CloudTarget, language: String,
        handle: Http.CallHandle?, callback: (TranscriberClient.Result) -> Unit, triesLeft: Int,
    ) {
        if (handle?.cancelled == true) {
            deleteQuietly(client, target, file)
            callback(TranscriberClient.Result(null, "Canceled")); return
        }
        when (file.state.uppercase()) {
            "", "ACTIVE", "STATE_ACTIVE" -> {
                val body = uriBody(target.model, language, file.uri).toRequestBody(JSON)
                sendInteraction(client, target, body, handle, callback, file)
            }
            "FAILED", "STATE_FAILED" -> {
                deleteQuietly(client, target, file)
                callback(TranscriberClient.Result(null, "Gemini could not process the recording"))
            }
            else -> {
                if (triesLeft <= 0) {
                    deleteQuietly(client, target, file)
                    callback(TranscriberClient.Result(null, "Gemini file upload timed out")); return
                }
                Thread {
                    try {
                        Thread.sleep(FILE_POLL_MS)
                    } catch (_: InterruptedException) {
                        Thread.currentThread().interrupt()
                    }
                    guarded { pollFile(client, file, target, language, handle, callback, triesLeft - 1) }
                }.start()
            }
        }
    }

    private fun pollFile(
        client: OkHttpClient, file: UploadedFile, target: CloudTarget, language: String,
        handle: Http.CallHandle?, callback: (TranscriberClient.Result) -> Unit, triesLeft: Int,
    ) {
        val origin = target.baseUrl.removeSuffix("/v1beta").removeSuffix("/")
        val request = try {
            Request.Builder()
                .url("$origin/v1beta/${file.name}")
                .auth(target)
                .get()
                .build()
        } catch (_: IllegalArgumentException) {
            callback(TranscriberClient.Result(null, "Gemini file upload returned no file")); return
        }
        client.enqueueText(request, handle,
            failed = { e ->
                deleteQuietly(client, target, file)
                callback(TranscriberClient.Result(null, networkError(e)))
            },
            received = { code, body ->
                if (code !in 200..299) {
                    deleteQuietly(client, target, file)
                    callback(TranscriberClient.Result(null, apiErrorMessage(code, body), code)); return@enqueueText
                }
                val latest = parseUploadedFile(body) ?: file
                waitUntilReady(client, latest, target, language, handle, callback, triesLeft)
            },
        )
    }

    private fun deleteQuietly(client: OkHttpClient, target: CloudTarget, file: UploadedFile?) {
        if (file == null) return
        val origin = target.baseUrl.removeSuffix("/v1beta").removeSuffix("/")
        val request = try {
            Request.Builder().url("$origin/v1beta/${file.name}").auth(target).delete().build()
        } catch (_: IllegalArgumentException) {
            return
        }
        client.enqueueText(request, handle = null, failed = {}, received = { _, _ -> })
    }

    private fun enqueue(
        client: OkHttpClient, request: Request, handle: Http.CallHandle?,
        failed: (IOException) -> Unit,
        received: (code: Int, body: String, headers: Map<String, String>) -> Unit,
    ) {
        val call = client.newCall(request)
        handle?.track(call)
        call.enqueue(object : okhttp3.Callback {
            override fun onFailure(call: okhttp3.Call, e: IOException) = guarded { failed(e) }
            override fun onResponse(call: okhttp3.Call, response: okhttp3.Response) {
                val headers = response.headers.names().associateWith { response.header(it).orEmpty() }
                val body = try {
                    response.use {
                        val head = it.peekBody(Http.MAX_BODY_BYTES + 1)
                        if (head.contentLength() > Http.MAX_BODY_BYTES) throw IOException("The response is too large")
                        head.string()
                    }
                } catch (e: IOException) {
                    guarded { failed(e) }; return
                }
                guarded { received(response.code, body, headers) }
            }
        })
    }

    /**
     * As in [enqueueText]: OkHttp rethrows what a callback throws, and so does a plain thread,
     * which ends the process and the accessibility service with it. Log it instead; the
     * service's watchdog, or a hold on the button, ends the dictation.
     */
    private inline fun guarded(block: () -> Unit) {
        try {
            block()
        } catch (e: Throwable) {
            Log.e("GeminiTranscribe", "Callback failed", e)
        }
    }
}
