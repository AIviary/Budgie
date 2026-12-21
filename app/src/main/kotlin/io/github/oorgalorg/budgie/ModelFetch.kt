package io.github.oorgalorg.budgie

import java.io.Closeable
import java.io.File
import java.io.InputStream

// PR 4 (docs/specs/04-models-and-downloads.md, "Fetching one file"): written from the description.
// Only the interface is left here; bodies are TODO("PR 4").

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
class OkHttpFetcher(private val client: okhttp3.OkHttpClient = Http.client) : RangeFetcher {
    override fun open(url: String, from: Long, onCall: (cancel: () -> Unit) -> Unit): FetchResponse = TODO("PR 4")
}

/** A parsed `Content-Range: bytes first-last/total`; [total] is null for `*`. */
data class ContentRange(val first: Long, val last: Long, val total: Long?)

/** `bytes a-b/t`, or `bytes a-b/` followed by a star; null for anything else, such as a 416's star-only range. */
fun parseContentRange(header: String?): ContentRange? = TODO("PR 4")

/** Where a fetch starts: the part's length, or 0 when the part is longer than the file. */
fun startOffset(partLength: Long, size: Long): Long = TODO("PR 4")

/** What [fetchFile] does with a response (the "Response" rules). */
sealed interface ResponsePlan {
    /** 206 with the expected range: append the body to the part. */
    data object Append : ResponsePlan

    /** 200: the body is the whole file. Truncate the part, reset the counter, write from byte 0. */
    data object Restart : ResponsePlan

    /** (tests prep) A range the fetch can't use: drop this response and ask again from 0 without `Range`. */
    data object Refetch : ResponsePlan

    /** 416 while the part already has every byte: go on to verifying it. */
    data object Complete : ResponsePlan

    data class Fail(val failure: DownloadFailure) : ResponsePlan
}

fun planResponse(from: Long, size: Long, code: Int, contentRange: String?, contentLength: Long): ResponsePlan =
    TODO("PR 4")

/** A SHA-256 and the number of bytes it has seen, so a resumed fetch continues the same hash. */
class Sha256Counter {
    val count: Long get() = TODO("PR 4")

    fun update(bytes: ByteArray, offset: Int, length: Int): Unit = TODO("PR 4")

    /** Lowercase hex of what was seen so far; the counter can still be updated afterwards. */
    fun hex(): String = TODO("PR 4")

    fun reset(): Unit = TODO("PR 4")

    companion object Priming {
        /** A counter that has seen the first [length] bytes of [file]; throws [DownloadCancelledException] when [isCancelled]. */
        fun primedFrom(file: File, length: Long, isCancelled: () -> Boolean = { false }): Sha256Counter = TODO("PR 4")
    }
}

/**
 * The cancel and stop marks of one download, the cancel action of its current request, and the
 * waits between retries. Open so tests can record and skip the waits (tests prep).
 */
open class DownloadControl {
    /** Marks the download cancelled, calls the registered request's cancel action and wakes a wait. */
    fun cancel(): Unit = TODO("PR 4")

    /** Like [cancel], but the download ends with [failure] and keeps its data. */
    fun stop(failure: DownloadFailure): Unit = TODO("PR 4")

    val isCancelled: Boolean get() = TODO("PR 4")
    val stopFailure: DownloadFailure? get() = TODO("PR 4")

    /** (tests prep) The current request's cancel action; called at once if the download is already cancelled or stopped. */
    fun register(cancelCall: () -> Unit): Unit = TODO("PR 4")

    /** Waits [ms] unless cancelled or stopped first; false then. */
    open fun await(ms: Long): Boolean = TODO("PR 4")
}

object RetryPolicy {
    const val PROGRESS_RESET_BYTES = 1L shl 20

    /** The wait before retry number [attemptsWithoutProgress] (1-based), or null to give up. */
    fun delayMs(attemptsWithoutProgress: Int): Long? = TODO("PR 4")

    fun retryable(failure: DownloadFailure): Boolean = TODO("PR 4")
}

/**
 * Fetch one file into [dir] (as `<fileName>.part`, then `<fileName>`), resuming and retrying as
 * "Fetching one file" says. [onBytes] gets the bytes of this file on disk so far. Throws
 * [DownloadException] or [DownloadCancelledException].
 */
fun fetchFile(
    fetcher: RangeFetcher,
    file: RemoteFile,
    dir: File,
    counter: Sha256Counter,
    control: DownloadControl,
    onBytes: (bytesOfThisFile: Long) -> Unit,
): Unit = TODO("PR 4")
