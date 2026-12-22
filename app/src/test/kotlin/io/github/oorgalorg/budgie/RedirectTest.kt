package io.github.oorgalorg.budgie

import okhttp3.OkHttpClient
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.net.ServerSocket
import java.util.Collections
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * A key in a header other than Authorization never follows a redirect (docs/specs/02-cloud-requests.md,
 * "Redirects"). OkHttp follows redirects below the application interceptors, so these tests use two
 * real servers on this machine: the first answers with a 307 to the second, on another host name.
 */
internal class RedirectTest {

    /** What one connection asked for: the request line and the headers, names in lower case. */
    private class Seen(val line: String, val headers: Map<String, String>)

    /**
     * Listens on 127.0.0.1 and answers the n-th connection with the n-th of [replies] (the last
     * one again after that), one request per connection.
     */
    private class LocalServer(private val replies: List<String>) : AutoCloseable {
        private val socket = ServerSocket(0, 16, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = socket.localPort
        val seen: MutableList<Seen> = Collections.synchronizedList(mutableListOf())

        init {
            thread(isDaemon = true, name = "RedirectTest-server") {
                while (true) {
                    val connection = try { socket.accept() } catch (_: IOException) { break }
                    connection.use {
                        val input = it.getInputStream()
                        val line = readLine(input)
                        val headers = generateSequence { readLine(input).takeIf { h -> h.isNotEmpty() } }
                            .associate { h -> h.substringBefore(':').trim().lowercase() to h.substringAfter(':').trim() }
                        skip(input, headers["content-length"]?.toLongOrNull() ?: 0L)
                        val reply = synchronized(seen) {
                            seen += Seen(line, headers)
                            replies[minOf(seen.size, replies.size) - 1]
                        }
                        it.getOutputStream().apply { write(reply.toByteArray()); flush() }
                    }
                }
            }
        }

        private fun readLine(input: InputStream): String {
            val bytes = ByteArrayOutputStream()
            while (true) {
                val b = input.read()
                if (b < 0 || b == '\n'.code) break
                if (b != '\r'.code) bytes.write(b)
            }
            return bytes.toString("UTF-8")
        }

        private fun skip(input: InputStream, count: Long) {
            val buffer = ByteArray(64 * 1024)
            var left = count
            while (left > 0) {
                val n = input.read(buffer, 0, minOf(buffer.size.toLong(), left).toInt())
                if (n < 0) break
                left -= n
            }
        }

        override fun close() = socket.close()
    }

    private fun reply(status: String, body: String = "", extra: String = "") =
        "HTTP/1.1 $status\r\n${extra}Content-Type: application/json\r\nContent-Length: ${body.toByteArray().size}\r\n" +
            "Connection: close\r\n\r\n$body"

    /** A 307 to [elsewhere] under another host name than the one the request went to. */
    private fun redirectTo(elsewhere: LocalServer) =
        reply("307 Temporary Redirect", extra = "Location: http://localhost:${elsewhere.port}/stolen\r\n")

    private val chatOk = """{"choices": [{"message": {"role": "assistant", "content": "Elsewhere."}, "finish_reason": "stop"}]}"""
    private val thinkingRejected =
        """{"type":"error","error":{"type":"invalid_request_error","message":"thinking is not supported here"}}"""
    private val minimalRejected = """{"error":{"code":400,"message":"Thinking level MINIMAL is not supported for this model."}}"""

    /** Runs [start] with a plain client (which follows redirects) and returns the one result it delivers. */
    private fun <R> once(start: (OkHttpClient, (R) -> Unit) -> Unit): R {
        val results = Collections.synchronizedList(mutableListOf<R>())
        val done = CountDownLatch(1)
        start(OkHttpClient()) { results += it; done.countDown() }
        assertTrue("no callback", done.await(20, TimeUnit.SECONDS))
        Thread.sleep(200)
        assertEquals("exactly one callback", 1, results.size)
        return results[0]
    }

    private fun cleanup(target: CloudTarget): PostProcessor.Result = once { client, callback ->
        PostProcessor.process("um hello", "Clean it.", target, baseClient = client, callback = callback)
    }

    private fun transcription(target: CloudTarget, pcm: ByteArray): TranscriberClient.Result = once { client, callback ->
        TranscriberClient.transcribe(pcm, target, "", null, client, callback)
    }

    /** Sends through [send] to a first server whose replies end in a 307; the second server must see nothing. */
    private fun <R> notFollowed(
        vararg before: String, keyHeader: String, key: String, send: (firstPort: Int) -> R,
    ): Pair<R, List<Seen>> {
        LocalServer(listOf(reply("200 OK", chatOk))).use { elsewhere ->
            LocalServer(before.toList() + redirectTo(elsewhere)).use { first ->
                val result = send(first.port)
                assertEquals("requests that followed the redirect", 0, elsewhere.seen.size)
                assertTrue(first.seen.isNotEmpty())
                for (request in first.seen) assertEquals(request.line, key, request.headers[keyHeader])
                return result to first.seen.toList()
            }
        }
    }

    @Test fun `Anthropic cleanup doesn't follow a redirect`() {
        val (result, seen) = notFollowed(keyHeader = "x-api-key", key = "sk-ant-9") { port ->
            cleanup(CloudTarget(CloudProvider.ANTHROPIC, "sk-ant-9", "claude-haiku-5-5", "http://127.0.0.1:$port/v1"))
        }
        assertEquals(PostProcessor.Result(null, "HTTP 307", 307), result)
        assertEquals("POST /v1/messages HTTP/1.1", seen.single().line)
    }

    @Test fun `the Anthropic repeat doesn't follow a redirect either`() {
        val (result, seen) = notFollowed(reply("400 Bad Request", thinkingRejected), keyHeader = "x-api-key", key = "sk-ant-9") { port ->
            cleanup(CloudTarget(CloudProvider.ANTHROPIC, "sk-ant-9", "claude-haiku-5-5", "http://127.0.0.1:$port/v1"))
        }
        assertEquals(307, result.statusCode)
        assertEquals(2, seen.size)
    }

    @Test fun `Gemini cleanup and its repeat don't follow a redirect`() {
        val (direct, _) = notFollowed(keyHeader = "x-goog-api-key", key = "AIza-9") { port ->
            cleanup(CloudTarget(CloudProvider.GEMINI, "AIza-9", "gemini-3.1-flash-lite", "http://127.0.0.1:$port/v1beta"))
        }
        assertEquals(PostProcessor.Result(null, "HTTP 307", 307), direct)
        val (repeated, seen) = notFollowed(reply("400 Bad Request", minimalRejected), keyHeader = "x-goog-api-key", key = "AIza-9") { port ->
            cleanup(CloudTarget(CloudProvider.GEMINI, "AIza-9", "gemma-4-31b-it", "http://127.0.0.1:$port/v1beta"))
        }
        assertEquals(307, repeated.statusCode)
        assertEquals(2, seen.size)
    }

    @Test fun `Gemini transcription doesn't follow a redirect, inline or for an upload`() {
        val (inline, seen) = notFollowed(keyHeader = "x-goog-api-key", key = "AIza-9") { port ->
            transcription(CloudTarget(CloudProvider.GEMINI, "AIza-9", "gemini-transcribe-1", "http://127.0.0.1:$port/v1beta"), ByteArray(3200))
        }
        assertEquals(TranscriberClient.Result(null, "HTTP 307", 307), inline)
        assertEquals("POST /v1beta/interactions HTTP/1.1", seen.single().line)

        // A recording too large to send inline starts a Files API upload, with the key.
        val long = ByteArray(16 * 1024 * 1024)
        assertTrue(GeminiTranscribe.needsUpload(long.size, "gemini-transcribe-1", ""))
        val (upload, started) = notFollowed(keyHeader = "x-goog-api-key", key = "AIza-9") { port ->
            transcription(CloudTarget(CloudProvider.GEMINI, "AIza-9", "gemini-transcribe-1", "http://127.0.0.1:$port/v1beta"), long)
        }
        assertEquals(TranscriberClient.Result(null, "HTTP 307", 307), upload)
        assertEquals("POST /upload/v1beta/files HTTP/1.1", started.single().line)
    }

    @Test fun `a Bearer key may follow a redirect, since OkHttp drops it on the way`() {
        LocalServer(listOf(reply("200 OK", chatOk))).use { elsewhere ->
            LocalServer(listOf(redirectTo(elsewhere))).use { first ->
                val result = cleanup(CloudTarget(CloudProvider.OPENAI, "sk-9", "gpt-4o-mini", "http://127.0.0.1:${first.port}/v1"))
                assertEquals("Elsewhere.", result.text)
                assertEquals("Bearer sk-9", first.seen.single().headers["authorization"])
                val followed = elsewhere.seen.single()
                assertEquals("POST /stolen HTTP/1.1", followed.line)
                assertNull(followed.headers["authorization"])
            }
        }
    }
}
