package io.github.oorgalorg.budgie

import android.util.Log
import okhttp3.Call
import okhttp3.Callback
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONObject
import java.io.IOException
import java.io.InterruptedIOException
import java.util.concurrent.TimeUnit

object Http {
    /**
     * Shared client. OkHttp's 10 s defaults are too short for transcribing longer recordings,
     * slow cleanup models, and large uploads on mobile data.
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
) {
    val call = newCall(request)
    handle?.track(call)
    call.enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) = guarded { failed(e) }
        override fun onResponse(call: Call, response: Response) {
            val body = try {
                response.use {
                    // One byte more than the limit tells a body of exactly that size from a longer one.
                    val head = it.peekBody(Http.MAX_BODY_BYTES + 1)
                    if (head.contentLength() > Http.MAX_BODY_BYTES) throw IOException("The response is too large")
                    head.string()
                }
            } catch (e: IOException) {
                guarded { failed(e) }; return
            }
            guarded { received(response.code, body) }
        }
    })
}

/** What a failed request says: a call timeout reads "Timed out", anything else keeps OkHttp's message. */
internal fun networkError(e: IOException): String =
    if (e is InterruptedIOException) "Timed out" else e.message ?: "Network error"

/**
 * OkHttp rethrows what a callback throws, which ends the process; a bug in one is logged instead,
 * and so is an `Error` (an `OutOfMemoryError` while parsing a response).
 * The callers' watchdogs, or a hold on the button, end a dictation whose callback broke.
 */
private inline fun guarded(block: () -> Unit) {
    try {
        block()
    } catch (e: Throwable) {
        Log.e("Http", "Callback failed", e)
    }
}

/**
 * The string at [name], or null if it is missing, JSON `null` or not a string. Android's
 * org.json turns `null` into the text "null" in `getString` and `optString`.
 */
fun JSONObject.stringOrNull(name: String): String? = opt(name) as? String
