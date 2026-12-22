package io.github.oorgalorg.budgie

import java.io.IOException
import java.io.InputStream
import java.net.SocketException
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

/**
 * How the fake answers one request. Every null or false field means "as a server that honours
 * `Range` would" (206 for a request from a byte > 0, else 200, with the right headers).
 */
internal data class Reply(
    val code: Int? = null,
    /** Send [contentRange] (null included) instead of the right header. */
    val replaceRange: Boolean = false,
    val contentRange: String? = null,
    val contentLength: Long? = null,
    /** The body to send instead of the file's bytes from the requested offset. */
    val body: ByteArray? = null,
    /** End the body after this many bytes: with a SocketException, or cleanly with [cutCleanly]. */
    val cutAfter: Long? = null,
    val cutCleanly: Boolean = false,
    /** At [cutAfter], block (a stalled connection) until the request's cancel action runs. */
    val stall: Boolean = false,
    /** Thrown by open itself, before any response. */
    val failOpen: IOException? = null,
    /** At [cutAfter], the body throws this instead of a SocketException. */
    val cutWith: IOException? = null,
)

/**
 * A [RangeFetcher] over a map from URL to bytes. Records the `from` of every request, hands
 * each request a cancel action that makes its body fail like a cancelled OkHttp call, and
 * answers from a per-URL script of [Reply]s, then from [always], then normally.
 */
internal class FakeFetcher : RangeFetcher {
    val files = ConcurrentHashMap<String, ByteArray>()
    val ignoresRange: MutableSet<String> = ConcurrentHashMap.newKeySet()
    val always = ConcurrentHashMap<String, Reply>()
    val requests = CopyOnWriteArrayList<Pair<String, Long>>()
    val cancelCalls = AtomicInteger()
    /** Released once each time a body stalls. */
    val stalled = Semaphore(0)
    /** Runs at the start of each request, before the response is built. */
    @Volatile var onOpen: ((url: String, from: Long) -> Unit)? = null
    private val scripts = ConcurrentHashMap<String, ArrayDeque<Reply>>()

    fun serve(url: String, bytes: ByteArray) { files[url] = bytes }

    fun script(url: String, vararg replies: Reply) {
        synchronized(scripts) { scripts.getOrPut(url) { ArrayDeque() }.addAll(replies) }
    }

    fun fromsOf(url: String): List<Long> = requests.filter { it.first == url }.map { it.second }

    fun awaitStall(seconds: Long = 5): Boolean = stalled.tryAcquire(seconds, TimeUnit.SECONDS)

    override fun open(url: String, from: Long, onCall: (cancel: () -> Unit) -> Unit): FetchResponse {
        requests += url to from
        onOpen?.invoke(url, from)
        val cancelled = AtomicBoolean()
        onCall { cancelled.set(true); cancelCalls.incrementAndGet() }
        val reply = synchronized(scripts) { scripts[url]?.removeFirstOrNull() } ?: always[url] ?: Reply()
        reply.failOpen?.let { throw it }
        val data = files[url] ?: return FetchResponse(404, null, 0, ByteArray(0).inputStream())
        val ranged = from > 0 && url !in ignoresRange
        var payload = if (ranged) data.copyOfRange(from.toInt(), data.size) else data
        if (reply.body != null) payload = reply.body
        val code = reply.code ?: if (ranged) 206 else 200
        val range = if (reply.replaceRange) reply.contentRange else if (ranged) "bytes $from-${data.size - 1}/${data.size}" else null
        val length = reply.contentLength ?: payload.size.toLong()
        return FetchResponse(code, range, length, FakeBody(payload, reply, cancelled))
    }

    private inner class FakeBody(
        private val data: ByteArray,
        private val reply: Reply,
        private val cancelled: AtomicBoolean,
    ) : InputStream() {
        private var position = 0

        override fun read(): Int {
            val one = ByteArray(1)
            return if (read(one, 0, 1) == -1) -1 else one[0].toInt() and 0xFF
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            if (cancelled.get()) throw IOException("Canceled")
            val cut = reply.cutAfter
            if (cut != null && position >= cut) {
                if (reply.stall) {
                    stalled.release()
                    val until = System.nanoTime() + TimeUnit.SECONDS.toNanos(5)
                    while (!cancelled.get() && System.nanoTime() < until) Thread.sleep(2)
                    if (cancelled.get()) throw IOException("Canceled")
                    throw SocketException("stalled for 5 s and nobody cancelled it")
                }
                if (reply.cutCleanly) return -1
                throw reply.cutWith ?: SocketException("Connection reset")
            }
            if (position >= data.size) return -1
            val limit = if (cut != null) minOf(cut, data.size.toLong()).toInt() else data.size
            val n = minOf(len, limit - position)
            System.arraycopy(data, position, b, off, n)
            position += n
            return n
        }
    }
}

/** A control whose retry waits return at once and are recorded. A cancel or stop still ends a wait. */
internal class InstantControl : DownloadControl() {
    val waits = CopyOnWriteArrayList<Long>()

    override fun await(ms: Long): Boolean {
        waits += ms
        return !isCancelled && stopFailure == null
    }
}

/** [size] bytes that differ per [seed] and don't repeat within 251 bytes. */
internal fun testBytes(size: Int, seed: Int = 1): ByteArray = ByteArray(size) { ((it * 7 + seed * 13) % 251).toByte() }

internal fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
