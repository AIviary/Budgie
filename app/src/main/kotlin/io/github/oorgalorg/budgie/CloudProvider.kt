package io.github.oorgalorg.budgie

import android.content.SharedPreferences
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONObject

/** How a provider's key goes into a request. */
enum class AuthStyle { BEARER, ANTHROPIC, GOOGLE }

/** The request shape of a transcription. */
enum class TranscriptionWire { OPENAI_MULTIPART, OPENROUTER_JSON, GEMINI_INTERACTIONS }

/** The request shape of a cleanup or translation. */
enum class CleanupWire { CHAT_COMPLETIONS, ANTHROPIC_MESSAGES, GEMINI_GENERATE }

/** Where the model picker gets its list. */
enum class ModelListKind { PRESETS, OPENROUTER_PUBLIC, OPENAI_FILTERED, SERVER_UNFILTERED }

/**
 * What a provider offers for one task: its request shape [wire], the pref holding the chosen
 * model, its default and the presets.
 */
data class ModelOffer<W : Enum<W>>(val wire: W, val modelPref: String, val defaultModel: String, val presets: List<String>)

/** A provider's transcription: its request shape and models. */
typealias TranscriptionOffer = ModelOffer<TranscriptionWire>

/** A provider's cleanup and translation: its request shape and models. */
typealias CleanupOffer = ModelOffer<CleanupWire>

/**
 * Every fact about a cloud provider, in display order. The strings are stored in or read from the
 * prefs of existing installs, so each must stay exactly as it is (CloudProviderTest checks them).
 * [fixedBaseUrl] is null for the custom server, whose address comes from [CUSTOM_BASE_URL_PREF];
 * [cleanupHasDeadline] is false for it too: it may be a slow model on the user's own computer.
 */
enum class CloudProvider(
    val prefValue: String,
    val label: String,
    val keyPref: String,
    val keyTitle: String,
    val keyNote: String?,
    /** Where the provider's website makes a key; null for the custom server. */
    val keyUrl: String?,
    val fixedBaseUrl: String?,
    val auth: AuthStyle,
    val keyRequired: Boolean,
    val modelList: ModelListKind,
    val cleanupHasDeadline: Boolean,
    val transcription: TranscriptionOffer?,
    val cleanup: CleanupOffer?,
    /**
     * Bytes one cloud transcription upload may hold, or null when this provider does not transcribe
     * or its limit sits far above the heap ceiling.
     */
    val transcriptionUploadLimitBytes: Long? = null,
) {
    OPENAI(
        prefValue = "openai", label = "OpenAI", keyPref = "api_key", keyTitle = "OpenAI API key", keyNote = null,
        keyUrl = "https://platform.openai.com/api-keys",
        fixedBaseUrl = "https://api.openai.com/v1", auth = AuthStyle.BEARER, keyRequired = true,
        modelList = ModelListKind.OPENAI_FILTERED, cleanupHasDeadline = true,
        transcription = TranscriptionOffer(
            TranscriptionWire.OPENAI_MULTIPART, "openai_transcription_model", "gpt-4o-mini-transcribe",
            listOf("gpt-4o-mini-transcribe", "gpt-4o-transcribe", "whisper-1"),
        ),
        cleanup = CleanupOffer(
            CleanupWire.CHAT_COMPLETIONS, "openai_post_processing_model", "gpt-4o-mini",
            listOf("gpt-4o-mini", "gpt-4.1-mini", "gpt-4.1-nano"),
        ),
        transcriptionUploadLimitBytes = 25_000_000L,
    ),
    OPENROUTER(
        prefValue = "openrouter", label = "OpenRouter", keyPref = "openrouter_api_key", keyTitle = "OpenRouter API key",
        keyNote = null, keyUrl = "https://openrouter.ai/settings/keys",
        fixedBaseUrl = "https://openrouter.ai/api/v1", auth = AuthStyle.BEARER, keyRequired = true,
        modelList = ModelListKind.OPENROUTER_PUBLIC, cleanupHasDeadline = true,
        transcription = TranscriptionOffer(
            TranscriptionWire.OPENROUTER_JSON, "openrouter_transcription_model", "openai/whisper-large-v3",
            listOf(
                "openai/whisper-large-v3", "openai/whisper-large-v3-turbo", "openai/gpt-4o-mini-transcribe",
                "openai/gpt-4o-transcribe", "mistralai/voxtral-mini-transcribe", "google/chirp-3", "elevenlabs/scribe-v2",
            ),
        ),
        cleanup = CleanupOffer(
            CleanupWire.CHAT_COMPLETIONS, "openrouter_post_processing_model", "openai/gpt-4o-mini",
            listOf("openai/gpt-4o-mini", "openai/gpt-4.1-mini", "google/gemini-2.5-flash-lite"),
        ),
        // Multipart is 25 MB; other STT models reject JSON past that same cap.
        transcriptionUploadLimitBytes = 25_000_000L,
    ),
    ANTHROPIC(
        prefValue = "anthropic", label = "Anthropic (Claude)", keyPref = "anthropic_api_key", keyTitle = "Anthropic API key",
        keyNote = "The Anthropic key is for AI cleanup and translation with Claude; it doesn't transcribe. " +
            "Create one in the Claude Console (platform.claude.com) under API keys.",
        keyUrl = "https://platform.claude.com/settings/keys",
        fixedBaseUrl = "https://api.anthropic.com/v1", auth = AuthStyle.ANTHROPIC, keyRequired = true,
        modelList = ModelListKind.PRESETS, cleanupHasDeadline = true,
        transcription = null,
        cleanup = CleanupOffer(
            CleanupWire.ANTHROPIC_MESSAGES, "anthropic_post_processing_model", "claude-haiku-5-5",
            listOf("claude-haiku-5-5", "claude-sonnet-5-5"),
        ),
    ),
    GEMINI(
        prefValue = "gemini", label = "Google (Gemini)", keyPref = "gemini_api_key", keyTitle = "Gemini API key",
        keyNote = "The Gemini key is for transcription, AI cleanup and translation with Google Gemini. " +
            "Create one in Google AI Studio (aistudio.google.com).",
        keyUrl = "https://aistudio.google.com/apikey",
        fixedBaseUrl = "https://generativelanguage.googleapis.com/v1beta", auth = AuthStyle.GOOGLE, keyRequired = true,
        modelList = ModelListKind.PRESETS, cleanupHasDeadline = true,
        transcription = TranscriptionOffer(
            TranscriptionWire.GEMINI_INTERACTIONS, "gemini_transcription_model", GeminiTranscribe.DEFAULT_MODEL,
            listOf(GeminiTranscribe.DEFAULT_MODEL, "gemini-3.5-transcribe"),
        ),
        cleanup = CleanupOffer(
            CleanupWire.GEMINI_GENERATE, "gemini_post_processing_model", "gemini-3.1-flash-lite",
            listOf("gemini-3.1-flash-lite", "gemini-3.5-flash-lite", "gemini-3.8-flash", "gemma-4-26b-a4b-it", "gemma-4-31b-it"),
        ),
    ),
    CUSTOM(
        prefValue = "custom", label = "Custom (OpenAI-compatible)", keyPref = "custom_api_key", keyTitle = "API key (optional)",
        keyNote = "Any OpenAI-compatible server, e.g. Groq (https://api.groq.com/openai/v1) or a Whisper server on " +
            "your computer. Pick \"Custom\" as transcription or cleanup provider to use it.",
        keyUrl = null,
        fixedBaseUrl = null, auth = AuthStyle.BEARER, keyRequired = false,
        modelList = ModelListKind.SERVER_UNFILTERED, cleanupHasDeadline = false,
        transcription = TranscriptionOffer(
            TranscriptionWire.OPENAI_MULTIPART, "custom_transcription_model", "whisper-1",
            listOf("whisper-1", "whisper-large-v3-turbo", "whisper-large-v3"),
        ),
        cleanup = CleanupOffer(CleanupWire.CHAT_COMPLETIONS, "custom_post_processing_model", "gpt-4o-mini", listOf("gpt-4o-mini")),
        // OpenAI-compatible servers, Groq included, commonly refuse more than 25 MB.
        transcriptionUploadLimitBytes = 25_000_000L,
    );

    companion object Stored {
        /** The provider stored as [value], or null for anything else (a newer version's, a typo, nothing). */
        fun fromPrefValue(value: String?): CloudProvider? = entries.firstOrNull { it.prefValue == value }
    }
}

/** A cloud task: the pref naming its provider and the output OpenRouter's model list is filtered by. */
enum class CloudTask(val providerPref: String, val outputModality: String) {
    TRANSCRIPTION(providerPref = "transcription_provider", outputModality = "transcription"),
    POST_PROCESSING(providerPref = "post_processing_provider", outputModality = "text");

    /** The provider of a fresh install, whose provider pref is absent or blank. */
    val defaultProvider: CloudProvider get() = CloudProvider.OPENAI

    /** The providers that offer this task, in display order. */
    val providers: List<CloudProvider> get() = CloudProvider.entries.filter { offerOf(it) != null }

    fun modelPref(provider: CloudProvider): String = offered(provider).modelPref
    fun defaultModel(provider: CloudProvider): String = offered(provider).defaultModel
    fun presets(provider: CloudProvider): List<String> = offered(provider).presets

    private fun offerOf(provider: CloudProvider): ModelOffer<*>? = when (this) {
        TRANSCRIPTION -> provider.transcription
        POST_PROCESSING -> provider.cleanup
    }

    private fun offered(provider: CloudProvider): ModelOffer<*> =
        requireNotNull(offerOf(provider)) { "${provider.label} doesn't offer $name" }
}

/** The pref holding the custom server address as typed; it is normalized when read. */
const val CUSTOM_BASE_URL_PREF: String = "custom_base_url"

/** What every parser reports for a body it can't read. */
const val UNEXPECTED_RESPONSE = "Unexpected response from the server"

/**
 * Where one task's requests go. A null [provider] means the stored one is unknown or doesn't offer
 * the task: such a target has no key, model or address and is never sent.
 */
data class CloudTarget(val provider: CloudProvider?, val apiKey: String, val model: String, val baseUrl: String = provider?.fixedBaseUrl ?: "") {
    val keyRequired: Boolean get() = provider?.keyRequired ?: true

    /** A plain-http custom address. Public hosts still need https; loopback and LAN may use http. */
    val usesCleartext: Boolean get() = baseUrl.startsWith("http://", ignoreCase = true)

    /** What is still needed, as in "Set the … in Budgie"; null when requests can be sent. */
    val missingSetup: String?
        get() {
            val chosen = provider ?: return "cloud provider"
            if (chosen == CloudProvider.CUSTOM) {
                if (baseUrl.toHttpUrlOrNull() == null) return "custom server address"
                if (usesCleartext && typedHostClass(customAddressHost(baseUrl).orEmpty()) == HostClass.PUBLIC) {
                    return "https address for the custom server"
                }
            }
            return if (chosen.keyRequired && apiKey.isBlank()) "${chosen.label} API key" else null
        }

    val isConfigured: Boolean get() = missingSetup == null
}

/** The target of [task] from prefs: its provider, that provider's cleaned key, the trimmed model and the address. */
fun SharedPreferences.cloudTarget(task: CloudTask): CloudTarget {
    val stored = getString(task.providerPref, null)
    val provider = if (stored.isNullOrBlank()) task.defaultProvider
        else CloudProvider.fromPrefValue(stored)?.takeIf { it in task.providers }
    if (provider == null) return CloudTarget(null, apiKey = "", model = "", baseUrl = "")
    val model = getString(task.modelPref(provider), null)?.trim().orEmpty().ifEmpty { task.defaultModel(provider) }
    val address = provider.fixedBaseUrl ?: normalizeBaseUrl(getString(CUSTOM_BASE_URL_PREF, null).orEmpty())
    return CloudTarget(provider, cleanApiKey(getString(provider.keyPref, null).orEmpty()), model, address)
}

fun SharedPreferences.transcriptionTarget(): CloudTarget = cloudTarget(CloudTask.TRANSCRIPTION)
fun SharedPreferences.postProcessingTarget(): CloudTarget = cloudTarget(CloudTask.POST_PROCESSING)

// --- The custom server address ---

/** The endpoints a pasted address may end in; the base is what comes before them. */
private val ENDPOINT_SUFFIXES = listOf("/audio/transcriptions", "/chat/completions", "/models")

/** A scheme at the start ("https://", "ftp://"); without one, https is assumed. */
private val SCHEME_PREFIX = Regex("^[A-Za-z][A-Za-z0-9+.-]*://")

/** What the user typed, parsed as an http(s) URL (https when no scheme is given), or null. */
private fun parseAddress(raw: String): HttpUrl? {
    val text = raw.trim()
    if (text.isEmpty()) return null
    return (if (SCHEME_PREFIX.containsMatchIn(text)) text else "https://$text").toHttpUrlOrNull()
}

/**
 * The base URL the endpoints are added to, from an address as typed: https when no scheme is
 * given; no user name, password, query or fragment; a host alone gets `/v1`; a full endpoint
 * address is cut back to what precedes the endpoint (`/v1` when nothing does); any other path is
 * kept as entered. "" for anything that isn't an http(s) URL. An http address stays http, so it
 * can be refused with a clear message. Normalizing the result again changes nothing.
 */
fun normalizeBaseUrl(raw: String): String {
    val url = parseAddress(raw) ?: return ""
    var path = url.encodedPath.trimEnd('/')
    while (true) {
        val endpoint = ENDPOINT_SUFFIXES.firstOrNull { path.endsWith(it, ignoreCase = true) } ?: break
        path = path.dropLast(endpoint.length).trimEnd('/')
    }
    val origin = url.newBuilder().username("").password("").encodedPath("/").query(null).fragment(null).build()
    return origin.toString().removeSuffix("/") + path.ifEmpty { "/v1" }
}

/** Why a user name and password in an address are refused: OkHttp never sends them. */
const val USERINFO_ADDRESS_MESSAGE =
    "Leave out the user name and password: Budgie doesn't send them. Put a key under API key instead."

/** Why [raw] can't be saved as the custom server address, or null when it can (blank clears it). */
fun customAddressError(raw: String): String? {
    if (raw.isBlank()) return null
    val url = parseAddress(raw) ?: return "Not a valid address"
    return when {
        url.username.isNotEmpty() || url.password.isNotEmpty() -> USERINFO_ADDRESS_MESSAGE
        !url.isHttps && typedHostClass(url.host) == HostClass.PUBLIC -> CLEARTEXT_ADDRESS_MESSAGE
        else -> null
    }
}

/** The host of a custom address as typed, or null when it is blank or no URL. */
fun customAddressHost(raw: String): String? = parseAddress(raw)?.host

/**
 * Whether to ask before saving [newRaw] over [oldRaw]: a custom key is saved for the old server,
 * and the new address names another host (the port doesn't count) or none at all.
 */
fun customKeyNeedsConfirmation(oldRaw: String, newRaw: String, keySaved: Boolean): Boolean {
    if (!keySaved) return false
    val before = customAddressHost(oldRaw) ?: return false
    return !before.equals(customAddressHost(newRaw), ignoreCase = true)
}

/**
 * For an address stored before user names and passwords were refused: its normalized form, which
 * has none, or null when nothing needs to change.
 */
fun migrateCustomAddress(raw: String?): String? {
    if (raw == null) return null
    val url = parseAddress(raw) ?: return null
    return if (url.username.isEmpty() && url.password.isEmpty()) null else normalizeBaseUrl(raw)
}

/**
 * The error text of an API body: OpenAI's and Anthropic's `error.message`, a plain string `error`,
 * or FastAPI's string `detail`; the first that isn't blank. Strings only: a validation list isn't text.
 */
fun apiErrorText(obj: JSONObject): String? = sequenceOf(
    { obj.optJSONObject("error")?.stringOrNull("message") },
    { obj.stringOrNull("error") },
    { obj.stringOrNull("detail") },
).mapNotNull { it() }.firstOrNull { it.isNotBlank() }

/** Loopback, LAN, or a public host. Save-time uses the typed name; a connection uses the resolved IP. */
enum class HostClass { LOOPBACK, LAN, PUBLIC }

private val LAN_NAME_SUFFIXES = listOf(".local", ".lan", ".home", ".home.arpa", ".internal", ".ts.net")

/** The class of a host as typed, with no DNS. `.ts.net` counts as LAN here; a connection checks the IP. */
fun typedHostClass(host: String): HostClass {
    val name = host.removeSurrounding("[", "]").lowercase()
    if (name.isEmpty()) return HostClass.PUBLIC
    if (name == "localhost") return HostClass.LOOPBACK
    ipLiteral(name)?.let { return typedIpClass(it) }
    // `192` has no dot, so it is a LAN name. `192.` is not a complete IP and is not a public host yet.
    if (incompleteIpv4(name)) return HostClass.LAN
    return if (lanStyleName(name)) HostClass.LAN else HostClass.PUBLIC
}

/**
 * The class of the address this hop actually uses. A `.ts.net` name is LAN only for Tailscale
 * space. Any other name that resolves to `100.64/10` is PUBLIC. A typed IP needs no name rule.
 */
fun resolvedHostClass(host: String, address: java.net.InetAddress): HostClass {
    val name = host.removeSurrounding("[", "]").lowercase()
    if (ipLiteral(name) != null) return typedIpClass(address)
    if (name.endsWith(".ts.net")) return if (tailscaleAddress(address)) HostClass.LAN else HostClass.PUBLIC
    if (cgnatAddress(address)) return HostClass.PUBLIC
    return typedIpClass(address)
}

/** True when the resolved class may use a user-installed CA or plain HTTP on the custom server. */
fun localResolvedClass(hostClass: HostClass): Boolean = hostClass != HostClass.PUBLIC

/** The LAN HTTP warning for a typed or saved address, or null when none applies. */
fun lanHttpWarning(raw: String): String? {
    val url = normalizeBaseUrl(raw).toHttpUrlOrNull() ?: return null
    if (url.isHttps) return null
    return if (typedHostClass(url.host) == HostClass.LAN) LAN_HTTP_WARNING else null
}

private fun lanStyleName(host: String): Boolean =
    '.' !in host || LAN_NAME_SUFFIXES.any { host.endsWith(it) }

/** True for a dotted IPv4 that is still being typed, such as `192.` or `10.0.0`. */
private fun incompleteIpv4(host: String): Boolean {
    if ('.' !in host || host.any { it != '.' && it !in '0'..'9' }) return false
    val parts = host.split('.')
    if (parts.size !in 2..4) return false
    if (parts.any { it.isNotEmpty() && (it.toIntOrNull() ?: 256) !in 0..255 }) return false
    return parts.size < 4 || parts.any { it.isEmpty() }
}

private fun ipLiteral(host: String): java.net.InetAddress? {
    val numeric = ':' in host || (host.isNotEmpty() && host.all { it.isDigit() || it == '.' } && host.count { it == '.' } == 3)
    if (!numeric) return null
    return try {
        java.net.InetAddress.getByName(host)
    } catch (_: Exception) {
        null
    }
}

private fun typedIpClass(address: java.net.InetAddress): HostClass = when {
    address.isLoopbackAddress -> HostClass.LOOPBACK
    lanAddress(address) -> HostClass.LAN
    else -> HostClass.PUBLIC
}

private fun lanAddress(address: java.net.InetAddress): Boolean {
    if (address is java.net.Inet4Address) {
        val b = address.address
        val a = b[0].toInt() and 0xff
        val second = b[1].toInt() and 0xff
        return a == 10 || (a == 172 && second in 16..31) || (a == 192 && second == 168) || (a == 169 && second == 254)
    }
    val b = address.address
    if (b.size != 16) return false
    val first = b[0].toInt() and 0xff
    val second = b[1].toInt() and 0xff
    val ula = first == 0xfc || first == 0xfd
    val link = first == 0xfe && second in 0x80..0xbf
    return ula || link
}

private fun cgnatAddress(address: java.net.InetAddress): Boolean {
    if (address !is java.net.Inet4Address) return false
    val b = address.address
    val a = b[0].toInt() and 0xff
    val second = b[1].toInt() and 0xff
    return a == 100 && second in 64..127
}

private fun tailscaleAddress(address: java.net.InetAddress): Boolean {
    if (cgnatAddress(address)) return true
    val b = address.address
    if (b.size != 16) return false
    return (b[0].toInt() and 0xff) == 0xfd && (b[1].toInt() and 0xff) == 0x7a &&
        (b[2].toInt() and 0xff) == 0x11 && (b[3].toInt() and 0xff) == 0x5c &&
        (b[4].toInt() and 0xff) == 0xa1 && (b[5].toInt() and 0xff) == 0xe0
}

/**
 * Whether a custom server address points into the local network, which apps targeting Android 17
 * may only reach with `ACCESS_LOCAL_NETWORK`: a private, link-local or Tailscale (100.64/10) IP,
 * a name without a dot, or a local or Tailscale name. A public name that resolves to a home IP
 * isn't recognised; the network error says so then.
 */
fun looksLikeLocalNetwork(baseUrl: String): Boolean {
    // Parsed, not cut out of the text: "https://user:pw@host" has its host after the "@".
    val host = baseUrl.toHttpUrlOrNull()?.host?.removeSurrounding("[", "]")?.lowercase() ?: return false
    if (host.isEmpty() || host == "localhost") return false
    if (':' in host) return host.startsWith("fe8") || host.startsWith("fe9") || host.startsWith("fea") ||
        host.startsWith("feb") || host.startsWith("fc") || host.startsWith("fd")
    val ip = host.split('.').mapNotNull { it.toIntOrNull() }.takeIf { it.size == 4 && host.all { c -> c.isDigit() || c == '.' } }
    if (ip != null) {
        val (a, b) = ip
        return a == 10 || (a == 172 && b in 16..31) || (a == 192 && b == 168) || (a == 169 && b == 254) ||
            (a == 100 && b in 64..127)
    }
    return '.' !in host || listOf(".local", ".lan", ".home", ".home.arpa", ".internal", ".ts.net").any { host.endsWith(it) }
}

/** Shown when a public plain-http custom address is entered; requests to it would be refused. */
const val CLEARTEXT_ADDRESS_MESSAGE = "Use an https address: plain http is only for this phone and the local network"

/** Shown under a LAN `http://` address. Loopback HTTP gets no warning. */
const val LAN_HTTP_WARNING = "Plain HTTP is not encrypted. Others on this network can see your text and API key."

/** Shown when a name that looked local resolves to a public address. */
const val RESOLVED_PUBLIC_MESSAGE = "This name resolves to a public address. Use https."

/**
 * A stored API key as it can go into a request header: without whitespace and without anything
 * outside printable ASCII. A key pasted with a newline, a zero-width space or a smart quote would
 * otherwise make OkHttp's `header()` throw (its message ends with the header value).
 */
fun cleanApiKey(raw: String): String = raw.filter { it in '\u0021'..'\u007e' }

/**
 * What to tell the user when building a request to [url] threw `IllegalArgumentException`: the
 * address doesn't parse ([addressMessage]), or else a header value was refused. Never the
 * exception's own message: for a key header it ends with the key.
 */
fun requestBuildError(url: String, addressMessage: String = "Invalid server address"): String =
    if (url.toHttpUrlOrNull() == null) addressMessage else "The API key contains invalid characters"

/**
 * The key header of the target's provider ([CloudProvider.auth]): `Authorization: Bearer`,
 * Anthropic's `x-api-key` with the API version, or Gemini's `x-goog-api-key`. Nothing without a
 * key (a custom server may run without one) or without a provider, so no header is ever empty.
 */
fun Request.Builder.auth(target: CloudTarget): Request.Builder {
    if (target.provider == CloudProvider.CUSTOM) tag(CustomServer::class.java, CustomServer)
    val key = target.apiKey
    val style = target.provider?.auth
    if (style == null || key.isBlank()) return this
    return when (style) {
        AuthStyle.BEARER -> header("Authorization", "Bearer $key")
        AuthStyle.ANTHROPIC -> header("x-api-key", key).header("anthropic-version", ANTHROPIC_VERSION)
        AuthStyle.GOOGLE -> header("x-goog-api-key", key)
    }
}

const val ANTHROPIC_VERSION = "2026-10-21"

/**
 * Error message from an OpenAI-style (`{"error": {"message": ...}}`) or Anthropic-style
 * (`{"type": "error", "error": {"message": ...}}`) error body, or from the plain
 * `{"error": "..."}` and FastAPI's `{"detail": "..."}` of custom servers, else `HTTP <code>`.
 */
fun apiErrorMessage(code: Int, body: String): String =
    jsonObjectOrNull(body)?.let(::apiErrorText) ?: "HTTP $code"
