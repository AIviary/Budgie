package io.github.oorgalorg.budgie

import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.Closeable
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

// docs/specs/04-models-and-downloads.md, "Fetching one file".

/** Opens one HTTP GET, from a byte offset. [OkHttpFetcher] in the app, a fake in the tests. */
interface RangeFetcher {
    /** GET [url], from byte [from] when > 0. [onCall] receives a cancel action before any blocking read. */
    fun open(url: String, from: Long, onCall: (cancel: () -> Unit) -> Unit): FetchResponse
}

/** A response: [contentLength] is -1 when the server didn't say. Closing it closes [body]. */
class FetchResponse(
    val code: Int,
    val contentRange: String?,
    val contentLength: Long,
    val body: InputStream,
) : Closeable {
    override fun close() = body.close()
}

/** The real fetcher: `Accept-Encoding: identity`, `Range` when [RangeFetcher.open]'s `from` > 0, redirects followed. */
class OkHttpFetcher(private val client: OkHttpClient = Http.client) : RangeFetcher {
    override fun open(url: String, from: Long, onCall: (cancel: () -> Unit) -> Unit): FetchResponse {
        val builder = Request.Builder().url(url)
            // Without compression, offsets and lengths count the bytes of the file itself.
            .header("Accept-Encoding", "identity")
        if (from > 0) builder.header("Range", "bytes=$from-")
        val call = client.newCall(builder.build())
        // Registered before execute, so a cancel also ends a connect or a stalled read.
        onCall { call.cancel() }
        val response = call.execute()
        val body = response.body
        return FetchResponse(response.code, response.header("Content-Range"), body.contentLength(), body.byteStream())
    }
}

/** A parsed `Content-Range: bytes first-last/total`; [total] is null for `*`. */
data class ContentRange(val first: Long, val last: Long, val total: Long?)

private val CONTENT_RANGE = Regex("""bytes\s+(\d+)-(\d+)/(\d+|\*)""", RegexOption.IGNORE_CASE)

/** `bytes a-b/t`, or `bytes a-b/` followed by a star; null for anything else, such as a 416's star-only range. */
fun parseContentRange(header: String?): ContentRange? {
    val match = CONTENT_RANGE.matchEntire(header?.trim() ?: return null) ?: return null
    val (a, b, t) = match.destructured
    val first = a.toLongOrNull() ?: return null
    val last = b.toLongOrNull() ?: return null
    if (first > last) return null
    val total = if (t == "*") null else t.toLongOrNull() ?: return null
    return ContentRange(first, last, total)
}

/** Where a fetch starts: the part's length, or 0 when the part is longer than the file. */
fun startOffset(partLength: Long, size: Long): Long = if (partLength in 0..size) partLength else 0L

/** What [fetchFile] does with a response (the "Response" rules). */
sealed interface ResponsePlan {
    /** 206 with the expected range: append the body to the part. */
    data object Append : ResponsePlan

    /** 200: the body is the whole file. Truncate the part, reset the counter, write from byte 0. */
    data object Restart : ResponsePlan

    /** A range the fetch can't use: drop this response and ask again from 0 without `Range` (no retry wait). */
    data object Refetch : ResponsePlan

    /** 416 while the part already has every byte: go on to verifying it. */
    data object Complete : ResponsePlan

    data class Fail(val failure: DownloadFailure) : ResponsePlan
}

fun planResponse(from: Long, size: Long, code: Int, contentRange: String?, contentLength: Long): ResponsePlan =
    when (code) {
        206 -> {
            val range = parseContentRange(contentRange)
            val expected = range != null && range.first == from && range.last == size - 1 &&
                (range.total == null || range.total == size) &&
                (contentLength < 0 || contentLength == size - from)
            if (expected) ResponsePlan.Append else ResponsePlan.Refetch
        }
        // A whole body of another length is another file: refuse it before writing a byte.
        200 -> if (contentLength >= 0 && contentLength != size) ResponsePlan.Fail(DownloadFailure.Damaged) else ResponsePlan.Restart
        416 -> if (from == size) ResponsePlan.Complete else ResponsePlan.Refetch
        else -> ResponsePlan.Fail(DownloadFailure.Http(code))
    }

/** A SHA-256 and the number of bytes it has seen, so a resumed fetch continues the same hash. */
class Sha256Counter {
    private val digest: MessageDigest = MessageDigest.getInstance("SHA-256")
    private var seen = 0L

    val count: Long get() = seen

    fun update(bytes: ByteArray, offset: Int, length: Int) {
        digest.update(bytes, offset, length)
        seen += length
    }

    /** Lowercase hex of what was seen so far; the counter can still be updated afterwards. */
    fun hex(): String = toHex((digest.clone() as MessageDigest).digest())

    fun reset() {
        digest.reset()
        seen = 0
    }

    /** Hash the first [length] bytes of [file] from scratch. */
    internal fun fillFrom(file: File, length: Long, isCancelled: () -> Boolean) {
        reset()
        if (length <= 0) return
        FileInputStream(file).use { input ->
            val buffer = ByteArray(FETCH_CHUNK)
            while (seen < length) {
                if (isCancelled()) throw DownloadCancelledException()
                val n = input.read(buffer, 0, minOf(buffer.size.toLong(), length - seen).toInt())
                if (n < 0) throw IOException("${file.name} is shorter than $length bytes")
                update(buffer, 0, n)
            }
        }
    }

    companion object Priming {
        /** A counter that has seen the first [length] bytes of [file]; throws [DownloadCancelledException] when [isCancelled]. */
        fun primedFrom(file: File, length: Long, isCancelled: () -> Boolean = { false }): Sha256Counter =
            Sha256Counter().also { it.fillFrom(file, length, isCancelled) }
    }
}

/**
 * The cancel and stop marks of one download, the cancel action of its current request, and the
 * waits between retries. Open so a download can be given a control whose waits return at once.
 */
open class DownloadControl {
    private val lock = ReentrantLock()
    private val woken = lock.newCondition()
    private var request: (() -> Unit)? = null
    @Volatile private var cancelMark = false
    @Volatile private var stopMark: DownloadFailure? = null

    /** Marks the download cancelled, calls the registered request's cancel action and wakes a wait. */
    fun cancel() = end { cancelMark = true }

    /** Like [cancel], but the download ends with [failure] and keeps its data. */
    fun stop(failure: DownloadFailure) = end { if (stopMark == null) stopMark = failure }

    val isCancelled: Boolean get() = cancelMark
    val stopFailure: DownloadFailure? get() = stopMark

    /** True once a cancel or a stop came. */
    internal val isEnded: Boolean get() = cancelMark || stopMark != null

    /** The current request's cancel action; called at once if the download is already cancelled or stopped. */
    fun register(cancelCall: () -> Unit) {
        val now = lock.withLock {
            if (isEnded) true else { request = cancelCall; false }
        }
        if (now) cancelCall()
    }

    /** Waits [ms] unless cancelled or stopped first; false then. */
    open fun await(ms: Long): Boolean = lock.withLock {
        var left = TimeUnit.MILLISECONDS.toNanos(ms)
        while (!isEnded && left > 0) left = woken.awaitNanos(left)
        !isEnded
    }

    /** Throws what ends the download, if anything does: a cancel, or the stop's failure. */
    internal fun throwIfEnded() {
        if (cancelMark) throw DownloadCancelledException()
        stopMark?.let { throw DownloadException(it) }
    }

    /** Sets a mark under the lock, then cancels the request outside it: OkHttp's cancel may block briefly. */
    private fun end(mark: () -> Unit) {
        val pending = lock.withLock {
            mark()
            woken.signalAll()
            request.also { request = null }
        }
        pending?.invoke()
    }
}

object RetryPolicy {
    const val PROGRESS_RESET_BYTES = 1L shl 20

    private val WAITS_MS = longArrayOf(2_000, 5_000, 15_000)

    /** The wait before retry number [attemptsWithoutProgress] (1-based), or null to give up. */
    fun delayMs(attemptsWithoutProgress: Int): Long? = WAITS_MS.getOrNull(attemptsWithoutProgress - 1)

    fun retryable(failure: DownloadFailure): Boolean = when (failure) {
        DownloadFailure.ConnectionLost, DownloadFailure.Offline -> true
        is DownloadFailure.Http -> failure.code == 408 || failure.code == 429 || failure.code in 500..599
        else -> false
    }
}

/** Bytes per read and write: a quarter of the calls 16 KiB took. */
internal const val FETCH_CHUNK = 64 * 1024

private const val FETCH_TAG = "ModelFetch"

/**
 * Fetch one file into [dir] (as `<fileName>.part`, then `<fileName>`), resuming and retrying as
 * "Fetching one file" says. [onBytes] gets the bytes of this file on disk so far. With
 * [checkFinished] (a download that continues one from earlier), a finished file is hashed once
 * before it is trusted. Throws [DownloadException] or [DownloadCancelledException].
 */
fun fetchFile(
    fetcher: RangeFetcher,
    file: RemoteFile,
    dir: File,
    counter: Sha256Counter,
    control: DownloadControl,
    checkFinished: Boolean = false,
    onBytes: (bytesOfThisFile: Long) -> Unit,
) {
    val finished = File(dir, file.fileName)
    if (finished.isFile && finished.length() == file.size) {
        // This app renames a part only after its hash matched; an older version or another pinned commit may not have.
        if (!checkFinished || matchesPin(finished, file, control)) {
            onBytes(file.size)
            return
        }
        Log.w(FETCH_TAG, "${file.fileName}: a finished file from earlier doesn't match its SHA-256")
    }
    finished.delete()
    if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Can't create ${dir.name}")
    OneFileFetch(fetcher, file, File(dir, file.fileName + ".part"), finished, counter, control, onBytes).run()
}

/** Whether [local] hashes to [file]'s pinned SHA-256; a stop or cancel while it reads ends the download. */
private fun matchesPin(local: File, file: RemoteFile, control: DownloadControl): Boolean {
    val hex = try {
        Sha256Counter.primedFrom(local, file.size) { control.isEnded }.hex()
    } catch (e: DownloadCancelledException) {
        control.throwIfEnded()
        throw e
    }
    return hex.equals(file.sha256, ignoreCase = true)
}

/** The state of [fetchFile] across its attempts. */
private class OneFileFetch(
    private val fetcher: RangeFetcher,
    private val file: RemoteFile,
    private val part: File,
    private val finished: File,
    private val counter: Sha256Counter,
    private val control: DownloadControl,
    private val onBytes: (Long) -> Unit,
) {
    private val size = file.size

    /** The part holds bytes from an earlier attempt or from more than one response. */
    private var mixedSources = part.length() > 0
    private var responsesInPart = 0
    private var refetched = false
    private var fetchedAgainAfterMismatch = false
    private var failuresWithoutProgress = 0

    /**
     * The longest the part has been in this fetch. Progress is getting past it: a server that
     * ignores `Range` restarts from 0 every time and must not keep the retries going forever.
     */
    private var furthest = part.length().coerceIn(0, size)

    fun run() {
        while (true) {
            control.throwIfEnded()
            val failure = try {
                if (attempt()) return
                continue
            } catch (e: Exception) {
                // A cancelled call fails with its own IOException: the marks say what it was.
                control.throwIfEnded()
                if (e is DownloadCancelledException) throw e
                val kind = DownloadFailure.of(e)
                if (!RetryPolicy.retryable(kind)) {
                    // A part goes only where its own bytes were found bad (verify, append); a
                    // response refused before writing (a 200 of the wrong length) keeps it.
                    throw e as? DownloadException ?: DownloadException(kind, e)
                }
                kind
            }
            val reached = part.length()
            if (reached - furthest >= RetryPolicy.PROGRESS_RESET_BYTES) failuresWithoutProgress = 0
            furthest = maxOf(furthest, reached)
            failuresWithoutProgress++
            val wait = RetryPolicy.delayMs(failuresWithoutProgress) ?: run {
                Log.w(FETCH_TAG, "${file.fileName}: $failure, giving up after ${failuresWithoutProgress - 1} retries")
                throw DownloadException(failure)
            }
            Log.w(FETCH_TAG, "${file.fileName}: $failure at ${part.length()} bytes, retry $failuresWithoutProgress in $wait ms")
            if (!control.await(wait)) control.throwIfEnded()
        }
    }

    /** One request, or none for a complete part. True when the file is verified and renamed. */
    private fun attempt(): Boolean {
        var from = startOffset(part.length(), size)
        if (from == 0L && part.exists()) {
            // A part longer than the file is a deliberate start from 0: progress is counted from
            // there again. An empty part changes nothing.
            if (part.length() > size) furthest = 0
            dropPart()
        }
        if (counter.count != from) {
            // A new process, or a write that failed between writing and hashing a chunk.
            counter.fillFrom(part, from) { control.isEnded }
        }
        onBytes(from)
        if (from == size) return verify()

        Log.i(FETCH_TAG, "Fetching ${file.url} from byte $from")
        fetcher.open(file.url, from) { cancel -> control.register(cancel) }.use { response ->
            control.throwIfEnded()
            when (val plan = planResponse(from, size, response.code, response.contentRange, response.contentLength)) {
                ResponsePlan.Append -> Unit
                ResponsePlan.Restart -> {
                    if (from > 0) Log.i(FETCH_TAG, "${file.fileName}: the server sent the whole file again")
                    dropPart()
                    from = 0
                }
                ResponsePlan.Complete -> return verify()
                ResponsePlan.Refetch -> {
                    Log.w(FETCH_TAG, "${file.fileName}: HTTP ${response.code} with an unusable range")
                    if (refetched) throw DownloadException(DownloadFailure.Damaged)
                    refetched = true
                    dropPart()
                    furthest = 0
                    return false
                }
                is ResponsePlan.Fail -> {
                    Log.w(FETCH_TAG, "${file.fileName}: HTTP ${response.code}")
                    throw DownloadException(plan.failure)
                }
            }
            append(response.body, from)
        }
        // The body ended before the file did: a dropped connection, which resumes.
        if (part.length() < size) throw DownloadException(DownloadFailure.ConnectionLost)
        return verify()
    }

    /** Appends [body] to the part, which holds [from] bytes, and hashes it as it goes. */
    private fun append(body: InputStream, from: Long) {
        var length = from
        var tooLong = false
        // Unbuffered, so the bytes on disk and the bytes hashed stay the same.
        FileOutputStream(part, true).use { out ->
            val buffer = ByteArray(FETCH_CHUNK)
            var counted = false
            while (true) {
                control.throwIfEnded()
                val n = try {
                    body.read(buffer)
                } catch (e: IOException) {
                    // A body that breaks off (a reset HTTP/2 stream, say) resumes; run() still tells a cancel apart.
                    throw DownloadException(DownloadFailure.ConnectionLost, e)
                }
                if (n < 0) break
                if (n == 0) continue
                if (length + n > size) {
                    Log.w(FETCH_TAG, "${file.fileName}: the body is longer than $size bytes")
                    tooLong = true
                    break
                }
                out.write(buffer, 0, n)
                counter.update(buffer, 0, n)
                if (!counted) { responsesInPart++; counted = true }
                length += n
                onBytes(length)
            }
        }
        if (tooLong) {
            // The bytes written from this body can't be trusted either.
            dropDamagedPart()
            throw DownloadException(DownloadFailure.Damaged)
        }
    }

    /** At full size: sync, compare the hash, then rename, or start over once. */
    private fun verify(): Boolean {
        RandomAccessFile(part, "rw").use { it.fd.sync() }
        if (counter.hex().equals(file.sha256, ignoreCase = true)) {
            if (!part.renameTo(finished)) throw IOException("Can't rename the part of ${file.fileName}")
            return true
        }
        val resumed = mixedSources || responsesInPart > 1
        Log.w(FETCH_TAG, "${file.fileName}: SHA-256 mismatch (resumed: $resumed)")
        dropPart()
        // A resumed part can hold bytes a power cut never wrote; one more fetch from 0 settles it.
        if (!resumed || fetchedAgainAfterMismatch) throw DownloadException(DownloadFailure.Damaged)
        fetchedAgainAfterMismatch = true
        furthest = 0
        return false
    }

    /** [dropPart] on the way out of a damaged fetch; a delete that fails leaves the part to the next try. */
    private fun dropDamagedPart() {
        try {
            dropPart()
        } catch (e: IOException) {
            Log.w(FETCH_TAG, "${file.fileName}: ${e.message}")
        }
    }

    private fun dropPart() {
        if (part.exists() && !part.delete()) throw IOException("Can't delete the part of ${file.fileName}")
        counter.reset()
        mixedSources = false
        responsesInPart = 0
    }
}

private val HEX_DIGITS = "0123456789abcdef".toCharArray()

/** Lowercase hex of [bytes]. */
internal fun toHex(bytes: ByteArray): String {
    val chars = CharArray(bytes.size * 2)
    for ((i, b) in bytes.withIndex()) {
        val v = b.toInt() and 0xFF
        chars[2 * i] = HEX_DIGITS[v ushr 4]
        chars[2 * i + 1] = HEX_DIGITS[v and 0x0F]
    }
    return String(chars)
}
