package io.github.oorgalorg.budgie

import android.util.Log
import okhttp3.Call
import okhttp3.Dns
import okhttp3.HttpUrl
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
import java.net.InetAddress
import java.net.Socket
import java.security.KeyStore
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.TrustManagerFactory
import javax.net.ssl.X509ExtendedTrustManager
import javax.net.ssl.X509TrustManager

/** The shared HTTP client, the limits of a response, and the handle that cancels a dictation's requests. */
public object Http {
    /**
     * The client every request goes through: 15 s to connect, 60 s per write, 120 s per read, and
     * no overall deadline. Callers that need one derive a client with `newBuilder()`, which keeps
     * this one's connection pool, dispatcher and threads, so a second request to a provider reuses
     * the open TLS connection.
     */
    val client: OkHttpClient = buildHttpClient()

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

/** Marks a request to the custom server, so the Http gate may allow loopback or LAN HTTP. */
internal object CustomServer

private val previousHopClass = ThreadLocal<HostClass?>()

/**
 * The shared client: timeouts, a DNS that tests can replace, the HTTP gate, resolved-IP checks,
 * user CAs for a local peer only, and same-class redirects.
 */
internal fun buildHttpClient(
    dns: Dns = Dns.SYSTEM,
    userTrust: X509TrustManager? = androidUserTrustManager(),
): OkHttpClient {
    val systemTrust = systemTrustManager()
    val trust = LocalTrustManager(systemTrust, userTrust, dns)
    val ssl = SSLContext.getInstance("TLS")
    ssl.init(null, arrayOf(trust), null)
    return OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .dns(dns)
        .sslSocketFactory(ssl.socketFactory, trust)
        .addInterceptor { chain ->
            previousHopClass.remove()
            try {
                val request = chain.request()
                refuseCleartextBeforeConnect(request, dns)
                chain.proceed(request)
            } finally {
                previousHopClass.remove()
            }
        }
        .addNetworkInterceptor { chain -> checkHop(chain, dns) }
        .build()
}

/** Why [url] cannot be a cleartext hop for this request, or null when it may proceed. */
internal fun cleartextRefusal(url: HttpUrl, custom: Boolean, hostClass: HostClass): String? = when {
    url.isHttps -> null
    !custom || !localResolvedClass(hostClass) ->
        if (custom) RESOLVED_PUBLIC_MESSAGE else "CLEARTEXT blocked: plain http is only for the custom server on this phone or the local network"
    else -> null
}

/**
 * Same-class redirects after the resolved-IP check. HTTPS must not become HTTP. A public hop
 * stays HTTPS. An HTTP hop is for the custom server and a local class only.
 */
internal fun redirectAllowed(
    from: HttpUrl, to: HttpUrl, fromClass: HostClass, toClass: HostClass, custom: Boolean,
): Boolean {
    if (from.isHttps && !to.isHttps) return false
    if (toClass == HostClass.PUBLIC && !to.isHttps) return false
    if (!to.isHttps && (!custom || !localResolvedClass(toClass))) return false
    return fromClass == toClass
}

private fun refuseCleartextBeforeConnect(request: Request, dns: Dns) {
    if (request.url.isHttps) return
    val custom = request.tag(CustomServer::class.java) != null
    val host = request.url.host
    val addresses = lookupAddresses(host, dns)
    if (addresses.isEmpty()) return
    if (addresses.all { cleartextRefusal(request.url, custom, resolvedHostClass(host, it)) != null }) {
        throw IOException(cleartextRefusal(request.url, custom, resolvedHostClass(host, addresses.first())))
    }
}

private fun checkHop(chain: okhttp3.Interceptor.Chain, dns: Dns): Response {
    val request = chain.request()
    val custom = request.tag(CustomServer::class.java) != null
    val peer = chain.connection()?.socket()?.inetAddress
        ?: lookupAddresses(request.url.host, dns).firstOrNull()
        ?: throw IOException("Unable to resolve host ${request.url.host}")
    val klass = resolvedHostClass(request.url.host, peer)
    previousHopClass.get()?.let { previous ->
        if (previous != klass) throw IOException("The redirect leaves the allowed host class")
    }
    cleartextRefusal(request.url, custom, klass)?.let { throw IOException(it) }
    previousHopClass.set(klass)
    val response = chain.proceed(request)
    if (!response.isRedirect) {
        previousHopClass.remove()
        return response
    }
    val location = response.header("Location")
    val next = location?.let { request.url.resolve(it) }
    if (next == null) {
        previousHopClass.remove()
        return response
    }
    val nextClass = hopClass(next, dns)
    if (!redirectAllowed(request.url, next, klass, nextClass, custom)) {
        previousHopClass.remove()
        response.close()
        throw IOException(
            if (!next.isHttps && nextClass == HostClass.PUBLIC) RESOLVED_PUBLIC_MESSAGE
            else "The redirect leaves the allowed host class",
        )
    }
    return response
}

private fun hopClass(url: HttpUrl, dns: Dns): HostClass {
    val addresses = lookupAddresses(url.host, dns)
    if (addresses.isEmpty()) return HostClass.PUBLIC
    val classes = addresses.map { resolvedHostClass(url.host, it) }.toSet()
    return classes.singleOrNull() ?: HostClass.PUBLIC
}

private fun lookupAddresses(host: String, dns: Dns): List<InetAddress> = try {
    dns.lookup(host)
} catch (_: Exception) {
    emptyList()
}

private fun systemTrustManager(): X509TrustManager {
    val factory = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm())
    factory.init(null as KeyStore?)
    return factory.trustManagers.filterIsInstance<X509TrustManager>().first()
}

/** User-installed CAs from AndroidCAStore, or null on the JVM or when none are installed. */
internal fun androidUserTrustManager(): X509TrustManager? = try {
    val store = KeyStore.getInstance("AndroidCAStore")
    store.load(null)
    val user = KeyStore.getInstance(KeyStore.getDefaultType())
    user.load(null)
    var count = 0
    val aliases = store.aliases()
    while (aliases.hasMoreElements()) {
        val alias = aliases.nextElement()
        if (alias.startsWith("user:")) {
            user.setCertificateEntry(alias, store.getCertificate(alias))
            count++
        }
    }
    if (count == 0) null
    else TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply { init(user) }
        .trustManagers.filterIsInstance<X509TrustManager>().first()
} catch (_: Exception) {
    null
}

/**
 * System CAs always. User CAs only when the peer address is loopback or LAN after the name rule.
 */
internal class LocalTrustManager(
    private val system: X509TrustManager,
    private val user: X509TrustManager?,
    private val dns: Dns,
) : X509ExtendedTrustManager() {
    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) =
        system.checkClientTrusted(chain, authType)

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket) =
        checkClientTrusted(chain, authType)

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine) =
        checkClientTrusted(chain, authType)

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        if (chain.isEmpty() || authType.isEmpty()) throw CertificateException("The server certificate is not trusted")
        system.checkServerTrusted(chain, authType)
    }

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, socket: Socket) {
        if (chain.isEmpty() || authType.isEmpty()) throw CertificateException("The server certificate is not trusted")
        checkPeer(chain, authType, peerHost(socket), socket.inetAddress)
    }

    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String, engine: SSLEngine) {
        if (chain.isEmpty() || authType.isEmpty()) throw CertificateException("The server certificate is not trusted")
        val host = engine.peerHost.orEmpty()
        val address = lookupAddresses(host, dns).firstOrNull()
        checkPeer(chain, authType, host, address)
    }

    override fun getAcceptedIssuers(): Array<X509Certificate> = system.acceptedIssuers

    private fun checkPeer(chain: Array<X509Certificate>, authType: String, host: String, address: InetAddress?) {
        try {
            system.checkServerTrusted(chain, authType)
            return
        } catch (systemFailure: CertificateException) {
            val local = address != null && localResolvedClass(resolvedHostClass(host, address))
            if (!local || user == null) throw systemFailure
            user.checkServerTrusted(chain, authType)
        }
    }

    private fun peerHost(socket: Socket): String =
        (socket as? SSLSocket)?.handshakeSession?.peerHost
            ?: (socket as? SSLSocket)?.session?.peerHost
            ?: socket.inetAddress?.hostAddress.orEmpty()
}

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
