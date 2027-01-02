package io.github.oorgalorg.budgie

import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger

/** Transcription requests and replies (docs/specs/02-cloud-requests.md). */
internal class TranscriberClientTest {

    // --- Reading a reply ---

    @Test fun `a reply's text is the transcript`() {
        assertEquals(TranscriberClient.Result("Ask not what your country can do.", null),
            TranscriberClient.parseResponse("""{"text": "Ask not what your country can do.", "usage": {"seconds": 3}}"""))
        assertEquals(TranscriberClient.Result("", null), TranscriberClient.parseResponse("""{"text": ""}"""))
    }

    @Test fun `null or non-string text means nothing was recognized`() {
        for (body in listOf("""{"text": null}""", """{"text": 42}""", """{"text": {"value": "x"}}""")) {
            assertEquals(body, TranscriberClient.Result(null, null), TranscriberClient.parseResponse(body))
        }
    }

    @Test fun `error text in a successful reply is the error`() {
        assertEquals(TranscriberClient.Result(null, "Invalid file format"),
            TranscriberClient.parseResponse("""{"error": {"message": "Invalid file format", "type": "invalid_request_error"}}"""))
        // A plain string error, as some servers send it with status 200.
        assertEquals(TranscriberClient.Result(null, "model is still loading"),
            TranscriberClient.parseResponse("""{"error": "model is still loading"}"""))
        assertEquals(TranscriberClient.Result(null, "Audio too short"), TranscriberClient.parseResponse("""{"detail": "Audio too short"}"""))
    }

    @Test fun `a reply that can't be read is an unexpected response`() {
        for (body in listOf("""{"foo": "bar"}""", "not json", "", "[\"text\"]", """{"error": {"message": null}}""", """{"detail": []}""")) {
            assertEquals(body, TranscriberClient.Result(null, UNEXPECTED_RESPONSE), TranscriberClient.parseResponse(body))
        }
    }

    @Test fun `with a status, only 2xx bodies are read as transcripts`() {
        assertEquals(TranscriberClient.Result("Hi.", null), TranscriberClient.parseResponse(201, """{"text": "Hi."}"""))
        assertEquals(TranscriberClient.Result(null, "File is empty", 400),
            TranscriberClient.parseResponse(400, """{"error": {"message": "File is empty"}}"""))
        assertEquals(TranscriberClient.Result(null, "HTTP 504", 504), TranscriberClient.parseResponse(504, "<html>Gateway Timeout</html>"))
        assertEquals(TranscriberClient.Result(null, "HTTP 500", 500), TranscriberClient.parseResponse(500, """{"text": "not this"}"""))
    }

    // --- The multipart body (OpenAI and custom servers) ---

    private fun partName(part: MultipartBody.Part) = part.headers!!["Content-Disposition"]!!
    private fun bytesOf(body: okhttp3.RequestBody) = Buffer().also { body.writeTo(it) }.readByteArray()

    @Test fun `the multipart body has its parts in order`() {
        val pcm = ByteArray(1001) { (it * 13).toByte() }
        val body = TranscriberClient.openAiBody(pcm, "whisper-large-v3", "de")
        assertEquals("multipart/form-data", "${body.type.type}/${body.type.subtype}")
        assertEquals(
            listOf(
                "form-data; name=\"model\"", "form-data; name=\"response_format\"", "form-data; name=\"language\"",
                "form-data; name=\"file\"; filename=\"audio.wav\"",
            ),
            body.parts.map(::partName),
        )
        assertEquals("whisper-large-v3", String(bytesOf(body.part(0).body)))
        assertEquals("json", String(bytesOf(body.part(1).body)))
        assertEquals("de", String(bytesOf(body.part(2).body)))
        val file = body.part(3).body
        assertEquals("audio/wav", file.contentType().toString())
        assertArrayEquals(WavWriter.header(pcm.size) + pcm, bytesOf(file))
        // The declared length is what is written: no chunked upload.
        assertEquals(body.contentLength(), bytesOf(body).size.toLong())
    }

    @Test fun `the multipart body names a language only when one is set`() {
        val body = TranscriberClient.openAiBody(ByteArray(8), "gpt-4o-mini-transcribe")
        assertEquals(
            listOf("form-data; name=\"model\"", "form-data; name=\"response_format\"", "form-data; name=\"file\"; filename=\"audio.wav\""),
            body.parts.map(::partName),
        )
        assertEquals(3, TranscriberClient.openAiBody(ByteArray(8), "m", "").size)
    }

    // --- Sending, against canned replies ---

    private class Sent(val url: String, val headers: okhttp3.Headers, val contentType: String?, val body: ByteArray, val timeoutMs: Long)

    private fun clientAnswering(sent: MutableList<Sent>, status: Int, reply: String): OkHttpClient =
        OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val body = request.body?.let { b -> Buffer().also { b.writeTo(it) }.readByteArray() } ?: ByteArray(0)
            sent += Sent(
                request.url.toString(), request.headers, request.body?.contentType()?.toString(), body,
                TimeUnit.NANOSECONDS.toMillis(chain.call().timeout().timeoutNanos()),
            )
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(status).message("x")
                .body(ResponseBody.create(null, reply)).build()
        }.build()

    private fun transcribe(
        target: CloudTarget, pcm: ByteArray, language: String = "", status: Int = 200, reply: String = """{"text": "Hi there."}""",
    ): Pair<TranscriberClient.Result, List<Sent>> {
        val sent = Collections.synchronizedList(mutableListOf<Sent>())
        val results = Collections.synchronizedList(mutableListOf<TranscriberClient.Result>())
        val done = CountDownLatch(1)
        TranscriberClient.transcribe(pcm, target, language, baseClient = clientAnswering(sent, status, reply)) {
            results += it; done.countDown()
        }
        assertTrue("no callback", done.await(10, TimeUnit.SECONDS))
        Thread.sleep(50)
        assertEquals("exactly one callback", 1, results.size)
        return results[0] to sent.toList()
    }

    private val pcm = ByteArray(32_000) { (it % 251).toByte() }

    @Test fun `OpenAI gets the multipart upload with its key`() {
        val target = CloudTarget(CloudProvider.OPENAI, "sk-3", "gpt-4o-transcribe")
        val (result, sent) = transcribe(target, pcm, "fr")
        assertEquals(TranscriberClient.Result("Hi there.", null), result)
        val request = sent.single()
        assertEquals("https://api.openai.com/v1/audio/transcriptions", request.url)
        assertEquals("Bearer sk-3", request.headers["Authorization"])
        assertTrue(request.contentType!!.startsWith("multipart/form-data"))
        val expected = TranscriberClient.openAiBody(pcm, "gpt-4o-transcribe", "fr")
        assertEquals(expected.contentLength(), request.body.size.toLong())
        assertEquals(TranscriberClient.callTimeoutFor(expected, pcm.size), request.timeoutMs)
        val text = String(request.body, Charsets.ISO_8859_1)
        assertTrue(text.contains("name=\"language\"") && text.contains("\r\n\r\nfr\r\n"))
    }

    @Test fun `a custom server without a key gets no Authorization, and keeps its deadline`() {
        val target = CloudTarget(CloudProvider.CUSTOM, "", "Systran/faster-whisper-small", "https://pc.example:8000/v1")
        val (result, sent) = transcribe(target, pcm)
        assertEquals("Hi there.", result.text)
        val request = sent.single()
        assertEquals("https://pc.example:8000/v1/audio/transcriptions", request.url)
        assertNull(request.headers["Authorization"])
        val expected = TranscriberClient.openAiBody(pcm, "Systran/faster-whisper-small")
        assertEquals(TranscriberClient.callTimeoutFor(expected, pcm.size), request.timeoutMs)
        assertTrue(request.timeoutMs >= TranscriberClient.callTimeoutMs(0))
        assertFalse(String(request.body, Charsets.ISO_8859_1).contains("name=\"language\""))
    }

    @Test fun `OpenRouter gets JSON with the base64 WAV`() {
        val target = CloudTarget(CloudProvider.OPENROUTER, "sk-or-3", "openai/whisper-large-v3")
        val (result, sent) = transcribe(target, pcm, "it")
        assertEquals("Hi there.", result.text)
        val request = sent.single()
        assertEquals("https://openrouter.ai/api/v1/audio/transcriptions", request.url)
        assertEquals("Bearer sk-or-3", request.headers["Authorization"])
        val json = JSONObject(String(request.body))
        assertEquals("openai/whisper-large-v3", json.getString("model"))
        assertEquals("it", json.getString("language"))
        assertEquals("wav", json.getJSONObject("input_audio").getString("format"))
        assertArrayEquals(WavWriter.header(pcm.size) + pcm,
            java.util.Base64.getDecoder().decode(json.getJSONObject("input_audio").getString("data")))
        val expected = TranscriberClient.openRouterBody(pcm, "openai/whisper-large-v3", "it")
        assertEquals(TranscriberClient.callTimeoutFor(expected, pcm.size), request.timeoutMs)
    }

    @Test fun `Gemini is sent inline to the Interactions API`() {
        val target = CloudTarget(CloudProvider.GEMINI, "AIza-3", "gemini-transcribe-1")
        val (result, sent) = transcribe(target, pcm, reply = """{"status": "completed", "output_text": "Hi there."}""")
        assertEquals(TranscriberClient.Result("Hi there.", null), result)
        val request = sent.single()
        assertEquals("https://generativelanguage.googleapis.com/v1beta/interactions", request.url)
        assertEquals("AIza-3", request.headers["x-goog-api-key"])
        assertNull(request.headers["Authorization"])
        assertEquals(TranscriberClient.callTimeoutForPcm(pcm.size), request.timeoutMs)
    }

    @Test fun `an error status reaches the callback with its code`() {
        val target = CloudTarget(CloudProvider.OPENAI, "sk-bad", "whisper-1")
        val (result, _) = transcribe(target, pcm, status = 401, reply = """{"error": {"message": "Incorrect API key provided: sk-b***"}}""")
        assertEquals(TranscriberClient.Result(null, "Incorrect API key provided: sk-b***", 401), result)
    }

    // --- Refusals before any request: exactly one callback, on this thread ---

    private fun transcribeUnsent(target: CloudTarget, callback: (TranscriberClient.Result) -> Unit = {}): List<TranscriberClient.Result> {
        val sent = Collections.synchronizedList(mutableListOf<Sent>())
        val results = mutableListOf<TranscriberClient.Result>()
        try {
            TranscriberClient.transcribe(pcm, target, "", null, clientAnswering(sent, 500, "{}")) { results += it; callback(it) }
        } finally {
            Thread.sleep(50)
            assertEquals("requests sent", 0, sent.size)
        }
        return results
    }

    @Test fun `a target that isn't set up sends nothing`() {
        assertEquals(listOf(TranscriberClient.Result(null, NOT_SET_UP)), transcribeUnsent(CloudTarget(null, "", "")))
        assertEquals(
            listOf(TranscriberClient.Result(null, NOT_SET_UP)),
            transcribeUnsent(CloudTarget(CloudProvider.CUSTOM, "", "whisper-1", "")),
        )
        assertEquals(
            listOf(TranscriberClient.Result(null, NOT_SET_UP)),
            transcribeUnsent(CloudTarget(CloudProvider.GEMINI, "", "gemini-transcribe-1")),
        )
    }

    @Test fun `a request that can't be built calls back once, also when the callback throws`() {
        val badHost = "https://bad host.example/v1"
        for (target in listOf(
            CloudTarget(CloudProvider.OPENAI, "sk", "whisper-1", badHost),
            CloudTarget(CloudProvider.OPENROUTER, "sk-or", "openai/whisper-large-v3", badHost),
            CloudTarget(CloudProvider.GEMINI, "AIza", "gemini-transcribe-1", badHost),
        )) {
            assertEquals(target.toString(), listOf(TranscriberClient.Result(null, "Invalid server address")), transcribeUnsent(target))
            val calls = AtomicInteger()
            val thrown = runCatching {
                transcribeUnsent(target) { calls.incrementAndGet(); throw IllegalArgumentException("thrown by the callback") }
            }.exceptionOrNull()
            assertEquals(target.toString(), "thrown by the callback", thrown?.message)
            assertEquals(target.toString(), 1, calls.get())
        }
        assertEquals(
            listOf(TranscriberClient.Result(null, "The API key contains invalid characters")),
            transcribeUnsent(CloudTarget(CloudProvider.OPENAI, "sk\u0000x", "whisper-1")),
        )
    }

    // --- Deadlines and the OpenRouter body (kept) ---

    @Test fun `the call deadline grows with the upload`() {
        val empty = TranscriberClient.callTimeoutMs(0)
        val small = TranscriberClient.callTimeoutMs(1_000)
        val large = TranscriberClient.callTimeoutMs(1_000_000)
        assertTrue(empty > 0)
        assertTrue(small >= empty)
        assertTrue(large > small)
    }

    @Test fun `the deadline follows what is uploaded, base64 included`() {
        val pcm = ByteArray(3_000_000)
        val wav = WavWriter.requestBody(pcm)
        val base64 = TranscriberClient.openRouterBody(pcm, "openai/whisper-large-v3")
        assertEquals(TranscriberClient.callTimeoutMs(wav.contentLength()), TranscriberClient.callTimeoutFor(wav, pcm.size))
        assertEquals(TranscriberClient.callTimeoutMs(base64.contentLength()), TranscriberClient.callTimeoutFor(base64, pcm.size))
        // Base64 is a third larger, and so is its upload allowance.
        val floor = TranscriberClient.callTimeoutMs(0)
        val wavExtra = TranscriberClient.callTimeoutFor(wav, pcm.size) - floor
        val base64Extra = TranscriberClient.callTimeoutFor(base64, pcm.size) - floor
        assertTrue(wavExtra > 0)
        assertTrue(base64Extra > wavExtra)
        // The watchdog's figure is not shorter than either request's deadline (but for the JSON around the audio).
        val watchdog = TranscriberClient.callTimeoutForPcm(pcm.size)
        assertTrue(watchdog >= TranscriberClient.callTimeoutFor(wav, pcm.size))
        assertTrue(watchdog + 10 >= TranscriberClient.callTimeoutFor(base64, pcm.size))
        // Without a body the recording's size stands in.
        assertEquals(watchdog, TranscriberClient.callTimeoutFor(null, pcm.size))
    }

    @Test fun `a buffered base64 body has exactly its content length`() {
        // Sizes around the encoder's buffer, with 0, 1 and 2 bytes left for the last base64 group.
        for (size in listOf(0, 1, 2, 3, 32 * 1024 - 44, 32 * 1024, 100_000, 100_001, 100_002)) {
            val pcm = ByteArray(size) { (it * 31).toByte() }
            val body = TranscriberClient.openRouterBody(pcm, "m", "de")
            val buffer = okio.Buffer().also { body.writeTo(it) }
            assertEquals("size $size", body.contentLength(), buffer.size)
            val json = org.json.JSONObject(buffer.readUtf8())
            val audio = java.util.Base64.getDecoder().decode(json.getJSONObject("input_audio").getString("data"))
            assertArrayEquals("size $size", WavWriter.header(size) + pcm, audio)
            assertEquals("wav", json.getJSONObject("input_audio").getString("format"))
            assertEquals("de", json.getString("language"))
        }
    }

    @Test fun `the OpenRouter body carries a language only when one is set`() {
        fun json(language: String) = JSONObject(
            okio.Buffer().also { TranscriberClient.openRouterBody(ByteArray(4), "m", language).writeTo(it) }.readUtf8()
        )
        assertEquals("de", json("de").getString("language"))
        assertFalse(json("").has("language"))
        assertFalse("a code a service may refuse is left out", json("yue").has("language"))
        // A model name with quotes stays one JSON string.
        val quoted = JSONObject(okio.Buffer().also { TranscriberClient.openRouterBody(ByteArray(5), "a/\"b\"").writeTo(it) }.readUtf8())
        assertEquals("a/\"b\"", quoted.getString("model"))
    }
}
