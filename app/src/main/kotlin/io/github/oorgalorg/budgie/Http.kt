package io.github.oorgalorg.budgie

import android.util.Log
import okhttp3.Call
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Callback
import okhttp3.Headers
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit

/** The shared HTTP client, the limits of a response, and the handle that cancels a dictation's requests. */
public object Http {
    /**
     * The client every request goes through: 15 s to connect, 60 s per write, 120 s per read, and
     * no overall deadline. Callers that need one derive a client with `newBuilder()`, which keeps
     * this one's connection pool, dispatcher and threads, so a second request to a provider reuses
     * the open TLS connection.
     */
    val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()

    /**
     * The most [enqueueText] reads of a response. The largest real one is a provider's model list
     * (about a megabyte); a server that keeps sending must not fill the heap.
     */
    const val MAX_BODY_BYTES = 8L * 1024 * 1024

    /**
     * The request (or the requests, when one is repeated, e.g. without a rejected parameter) of
     * one step of a dictation. [cancel] stops whichever is running; one started later is
     * cancelled at once.
     */
    class CallHandle {
        @Volatile private var call: Call? = null
        @Volatile var cancelled = false
            private set

        fun track(call: Call) {
            this.call = call
            if (cancelled) call.cancel()
        }

        fun cancel() {
            cancelled = true
            call?.cancel()
        }
    }
}

/**
 * Sends [request] and reports exactly once: [failed] with the error, or [received] with the
 * status code and body. The body is read inside OkHttp's `onResponse`, where OkHttp only logs an
 * exception (it has already signalled the callback): a read that fails there (the connection
 * drops, a call timeout runs out while the body arrives) must be reported here, or the caller
 * never hears back.
 */
fun OkHttpClient.enqueueText(
    request: Request,
    handle: Http.CallHandle? = null,
    failed: (IOException) -> Unit,
    received: (code: Int, body: String) -> Unit,
) = enqueueReply(request, handle, failed) { code, body, _ -> received(code, body) }

/** [enqueueText] that also hands over the reply's headers (the Files API start reads one). */
internal fun OkHttpClient.enqueueReply(
    request: Request,
    handle: Http.CallHandle?,
    failed: (IOException) -> Unit,
    received: (code: Int, body: String, headers: Headers) -> Unit,
) {
    val call = newCall(request)
    handle?.track(call)
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = guarded { failed(e) }
        override fun onResponse(call: Call, reply: Response) {
            val body = try {
                reply.use {
                    // One byte more than the limit tells a body of exactly that size from a longer one.
                    val head = it.peekBody(Http.MAX_BODY_BYTES + 1)
                    if (head.contentLength() > Http.MAX_BODY_BYTES) throw IOException("The response is too large")
                    head.string()
                }
            } catch (e: IOException) {
                guarded { failed(e) }; return
            } catch (e: Throwable) {
                // An Error here (out of memory while decoding up to 8 MB) would escape onResponse,
                // and OkHttp rethrows it on its own thread, which ends the process with no answer.
                // The fixed message carries no body text.
                Log.w("Http", "Reply body could not be read: ${e.javaClass.name}")
                guarded { failed(IOException(UNREADABLE_BODY)) }; return
            }
            guarded { received(reply.code, body, reply.headers) }
        }
    })
}

/**
 * Sends [request] as [enqueueText] does, in two steps. First [failed] (a failed request or body
 * read) or [read] (a reply) turns the outcome into a value, inside a `catch (Throwable)`: a body
 * that makes parsing throw, even an `Error` (deep nesting overflows the stack, a huge body runs
 * out of memory), gives [unreadable]. Then, outside that catch, [deliver] runs once with the
 * value: it calls the callback or sends the next request. What [deliver] throws is logged, so a
 * callback is never called twice.
 */
internal fun <T> OkHttpClient.enqueueRead(
    request: Request,
    handle: Http.CallHandle?,
    unreadable: T,
    failed: (IOException) -> T,
    read: (code: Int, body: String) -> T,
    deliver: (T) -> Unit,
) = enqueueReadHeaders(request, handle, unreadable, failed, { code, body, _ -> read(code, body) }, deliver)

/** [enqueueRead] whose [read] step also sees the reply's headers. */
internal fun <T> OkHttpClient.enqueueReadHeaders(
    request: Request,
    handle: Http.CallHandle?,
    unreadable: T,
    failed: (IOException) -> T,
    read: (code: Int, body: String, headers: Headers) -> T,
    deliver: (T) -> Unit,
) = enqueueReply(
    request, handle,
    failed = { e -> deliver(readOr(unreadable) { failed(e) }) },
    received = { code, body, headers -> deliver(readOr(unreadable) { read(code, body, headers) }) },
)

/** What [step] gives, or [unreadable] when it throws anything at all. Only the type is logged, never the body. */
private inline fun <T> readOr(unreadable: T, step: () -> T): T =
    try {
        step()
    } catch (e: Throwable) {
        Log.w("Http", "Reply could not be read: ${e.javaClass.name}")
        unreadable
    }

/**
 * [this] client, or for a provider whose key travels in a header other than `Authorization`
 * (any [AuthStyle] but [AuthStyle.BEARER]) a client derived from it that follows no redirect.
 * OkHttp drops only `Authorization` when a redirect leaves the host, and a 307 or 308 keeps the
 * body: `x-api-key` or `x-goog-api-key` would go to the new host with the transcript or the
 * recording. A 3xx is then an ordinary error reply. Bearer requests keep OkHttp's default.
 */
internal fun OkHttpClient.forKeyOf(target: CloudTarget): OkHttpClient {
    val style = target.provider?.auth ?: return this
    if (style == AuthStyle.BEARER || (!followRedirects && !followSslRedirects)) return this
    return newBuilder().followRedirects(false).followSslRedirects(false).build()
}

/** The failure reported when reading a reply's body throws something other than an [IOException]. */
internal const val UNREADABLE_BODY = "The response could not be read"

/** What a failed request says: a call timeout reads "Timed out", anything else keeps OkHttp's message. */
internal fun networkError(e: IOException): String =
    if (e is InterruptedIOException) "Timed out" else e.message ?: "Network error"

/**
 * OkHttp rethrows what a callback throws, which ends the process; a bug in one is logged instead,
 * and so is an `Error` (an `OutOfMemoryError` while parsing a response). A plain thread that
 * carries a request's next step (`GeminiTranscribe`'s file poll) uses it for the same reason.
 * The callers' watchdogs, or a hold on the button, end a dictation whose callback broke.
 */
internal inline fun guarded(block: () -> Unit) {
    try {
        block()
    } catch (e: Throwable) {
        Log.e("Http", "Callback failed", e)
    }
}

/**
 * The request [setup] describes, or null when OkHttp refuses it: an address that doesn't parse, or
 * a header value it won't send (a key with a control character). The exception's message is
 * dropped on purpose: for a header it ends with the value, which may be a key. Callers report
 * [requestBuildError] instead.
 */
internal inline fun buildRequestOrNull(setup: Request.Builder.() -> Request.Builder): Request? =
    try {
        Request.Builder().setup().build()
    } catch (_: IllegalArgumentException) {
        null
    }

private val JSON_MEDIA_TYPE = "application/json".toMediaType()

/** A POST of [json] to [url] with [target]'s key, or null when it can't be built ([buildRequestOrNull]). */
internal fun jsonPost(url: String, target: CloudTarget, json: String): Request? =
    buildRequestOrNull { url(url).auth(target).post(json.toRequestBody(JSON_MEDIA_TYPE)) }

/**
 * [text] as a JSON object, or null when it is no JSON or another JSON value. A parser reports
 * [UNEXPECTED_RESPONSE] then, never the JSON library's message: Android's quotes the whole input.
 */
fun jsonObjectOrNull(text: String): JSONObject? =
    try {
        JSONObject(text)
    } catch (_: JSONException) {
        null
    }

/**
 * The string at [name], or null if it is missing, JSON `null` or not a string. Android's
 * org.json turns `null` into the text "null" in `getString` and `optString`.
 */
fun JSONObject.stringOrNull(name: String): String? = opt(name) as? String
