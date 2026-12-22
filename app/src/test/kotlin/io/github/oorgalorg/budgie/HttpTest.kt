package io.github.oorgalorg.budgie

import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException
import java.net.ServerSocket
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlin.concurrent.thread

class HttpTest {

    /** A one-shot server that answers the first request with [response] and closes the connection. */
    private fun serve(response: String): ServerSocket {
        val server = ServerSocket(0)
        thread(isDaemon = true) {
            // A test that never connects closes the socket under accept(), and a client that stops
            // reading breaks the write. Left uncaught, either lands in a later test's handler.
            try {
                server.accept().use { socket ->
                    val input = socket.getInputStream().bufferedReader()
                    while (input.readLine().orEmpty().isNotEmpty()) { /* request headers */ }
                    socket.getOutputStream().apply { write(response.toByteArray()); flush() }
                }
            } catch (_: IOException) {
            }
        }
        return server
    }

    private fun send(server: ServerSocket, handle: Http.CallHandle? = null): Pair<IOException?, String?> {
        val done = CountDownLatch(1)
        val calls = AtomicInteger()
        val error = AtomicReference<IOException?>()
        val body = AtomicReference<String?>()
        val client = OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS).build()
        client.enqueueText(
            Request.Builder().url("http://127.0.0.1:${server.localPort}/").build(), handle,
            failed = { calls.incrementAndGet(); error.set(it); done.countDown() },
            received = { _, text -> calls.incrementAndGet(); body.set(text); done.countDown() },
        )
        assertTrue("no callback", done.await(10, TimeUnit.SECONDS))
        Thread.sleep(100)
        assertEquals("exactly one callback", 1, calls.get())
        return error.get() to body.get()
    }

    @Test fun `a body cut short is reported as a failure`() {
        // Headers promise 100 bytes, the connection closes after 5: OkHttp alone would only log this.
        val server = serve("HTTP/1.1 200 OK\r\nContent-Length: 100\r\nConnection: close\r\n\r\nhello")
        server.use {
            val (error, body) = send(it)
            assertNotNull(error)
            assertNull(body)
        }
    }

    @Test fun `a complete body is received`() {
        serve("HTTP/1.1 200 OK\r\nContent-Length: 5\r\nConnection: close\r\n\r\nhello").use {
            val (error, body) = send(it)
            assertNull(error)
            assertEquals("hello", body)
        }
    }

    @Test fun `a body at the size limit is received and a longer one is a failure`() {
        fun response(bytes: Long) =
            "HTTP/1.1 200 OK\r\nContent-Length: $bytes\r\nConnection: close\r\n\r\n" + "a".repeat(bytes.toInt())
        serve(response(Http.MAX_BODY_BYTES)).use {
            val (error, body) = send(it)
            assertNull(error)
            assertEquals(Http.MAX_BODY_BYTES, body?.length?.toLong())
        }
        serve(response(Http.MAX_BODY_BYTES + 1)).use {
            val (error, body) = send(it)
            assertNotNull(error)
            assertNull(body)
        }
    }

    @Test fun `an Error thrown by a callback does not reach OkHttp's thread`() {
        val uncaught = AtomicReference<Throwable?>()
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught.set(e) }
        try {
            serve("HTTP/1.1 200 OK\r\nContent-Length: 5\r\nConnection: close\r\n\r\nhello").use { server ->
                val called = CountDownLatch(1)
                OkHttpClient.Builder().readTimeout(5, TimeUnit.SECONDS).build().enqueueText(
                    Request.Builder().url("http://127.0.0.1:${server.localPort}/").build(),
                    failed = { called.countDown() },
                    received = { _, _ -> called.countDown(); throw OutOfMemoryError("test") },
                )
                assertTrue("no callback", called.await(10, TimeUnit.SECONDS))
                Thread.sleep(200)
                assertNull(uncaught.get())
            }
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
    }

    @Test fun `a handle cancelled before the request starts cancels it`() {
        serve("HTTP/1.1 200 OK\r\nContent-Length: 5\r\nConnection: close\r\n\r\nhello").use {
            val handle = Http.CallHandle().apply { cancel() }
            val (error, body) = send(it, handle)
            assertNotNull(error)
            assertNull(body)
        }
    }

    @Test fun `stringOrNull reads JSON null as null`() {
        val obj = JSONObject("""{"a": null, "b": "x", "c": 3}""")
        assertNull(obj.stringOrNull("a"))
        assertEquals("x", obj.stringOrNull("b"))
        assertNull(obj.stringOrNull("c"))
        assertNull(obj.stringOrNull("missing"))
    }

    @Test fun `an error body with a null message gives the status`() {
        assertEquals("HTTP 400", apiErrorMessage(400, """{"error": {"message": null}}"""))
    }

    // --- Reading a reply apart from delivering it (review round 1) ---

    /**
     * Runs [enqueueRead] against an interceptor that answers 200 with [reply] (or fails with
     * [failure]) and returns what was delivered, after checking nothing reached OkHttp's thread.
     */
    private fun readThrough(
        reply: String = "[[[[[[", failure: IOException? = null,
        failed: (IOException) -> String = { "failed: ${it.message}" },
        read: (Int, String) -> String,
        deliver: (String) -> Unit = {},
    ): List<String> {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            if (failure != null) throw failure
            okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(200).message("OK")
                .body(okhttp3.ResponseBody.create(null, reply)).build()
        }.build()
        val delivered = java.util.Collections.synchronizedList(mutableListOf<String>())
        val done = CountDownLatch(1)
        val uncaught = AtomicReference<Throwable?>()
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught.set(e) }
        try {
            client.enqueueRead(
                Request.Builder().url("https://api.example.test/v1/x").build(), null, UNEXPECTED_RESPONSE,
                failed = failed, read = read,
            ) { value -> delivered += value; done.countDown(); deliver(value) }
            assertTrue("nothing delivered", done.await(10, TimeUnit.SECONDS))
            Thread.sleep(150)
            assertNull(uncaught.get())
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
        return delivered.toList()
    }

    @Test fun `a parser that throws, even an Error, delivers one unexpected response`() {
        for (thrown in listOf(StackOverflowError(), OutOfMemoryError("parse"), org.json.JSONException("deep"), IllegalStateException())) {
            assertEquals(thrown.toString(), listOf(UNEXPECTED_RESPONSE), readThrough(read = { _, _ -> throw thrown }))
        }
    }

    @Test fun `what the parser returns is delivered once`() {
        assertEquals(listOf("200 [[[[[["), readThrough(read = { code, body -> "$code $body" }))
    }

    @Test fun `a deliver step that throws is not run again`() {
        val runs = AtomicInteger()
        val delivered = readThrough(read = { _, _ -> "parsed" }) { runs.incrementAndGet(); throw StackOverflowError() }
        assertEquals(listOf("parsed"), delivered)
        assertEquals(1, runs.get())
    }

    @Test fun `a failed request is delivered once, and a failure mapping that throws is unexpected`() {
        assertEquals(listOf("failed: refused"), readThrough(failure = IOException("refused"), read = { _, _ -> "never" }))
        assertEquals(
            listOf(UNEXPECTED_RESPONSE),
            readThrough(failure = IOException("refused"), failed = { throw OutOfMemoryError() }, read = { _, _ -> "never" }),
        )
    }

    @Test fun `an Error while reading the body is one failed delivery, and nothing reaches OkHttp's thread`() {
        // A body whose source throws an Error, as decoding a body of nearly 8 MB can run out of memory.
        val failing = object : okhttp3.ResponseBody() {
            override fun contentType(): okhttp3.MediaType? = null
            override fun contentLength() = -1L
            override fun source(): okio.BufferedSource = throw OutOfMemoryError("body")
        }
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(200).message("OK")
                .body(failing).build()
        }.build()
        val delivered = java.util.Collections.synchronizedList(mutableListOf<String>())
        val done = CountDownLatch(1)
        val uncaught = AtomicReference<Throwable?>()
        val before = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { _, e -> uncaught.set(e) }
        try {
            client.enqueueRead(
                Request.Builder().url("https://api.example.test/v1/x").build(), null, UNEXPECTED_RESPONSE,
                failed = { "failed: ${it.message}" }, read = { _, _ -> "never" },
            ) { value -> delivered += value; done.countDown() }
            assertTrue("nothing delivered", done.await(10, TimeUnit.SECONDS))
            Thread.sleep(150)
            assertNull(uncaught.get())
        } finally {
            Thread.setDefaultUncaughtExceptionHandler(before)
        }
        assertEquals(listOf("failed: $UNREADABLE_BODY"), delivered.toList())
    }
}
