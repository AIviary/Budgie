package io.github.oorgalorg.budgie

import android.content.SharedPreferences
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONObject

// PR 2 (docs/specs/02-cloud-requests.md): the provider table, targets and custom addresses are
// rewritten from the description. Only the interface is left here; bodies are TODO("PR 2").

/** How a provider's key goes into a request. */
enum class AuthStyle { BEARER, ANTHROPIC, GOOGLE }

/** The request shape of a transcription. */
enum class TranscriptionWire { OPENAI_MULTIPART, OPENROUTER_JSON, GEMINI_INTERACTIONS }

/** The request shape of a cleanup or translation. */
enum class CleanupWire { CHAT_COMPLETIONS, ANTHROPIC_MESSAGES, GEMINI_GENERATE }

/** Where the model picker gets its list. */
enum class ModelListKind { PRESETS, OPENROUTER_PUBLIC, OPENAI_FILTERED, SERVER_UNFILTERED }

data class TranscriptionOffer(
    val wire: TranscriptionWire, val modelPref: String, val defaultModel: String, val presets: List<String>,
)

data class CleanupOffer(
    val wire: CleanupWire, val modelPref: String, val defaultModel: String, val presets: List<String>,
)

enum class CloudProvider {
    OPENAI, OPENROUTER, ANTHROPIC, GEMINI, CUSTOM;

    val prefValue: String get() = TODO("PR 2")
    val label: String get() = TODO("PR 2")
    val keyPref: String get() = TODO("PR 2")
    val keyTitle: String get() = TODO("PR 2")
    val keyNote: String? get() = TODO("PR 2")
    val fixedBaseUrl: String? get() = TODO("PR 2")
    val auth: AuthStyle get() = TODO("PR 2")
    val keyRequired: Boolean get() = TODO("PR 2")
    val modelList: ModelListKind get() = TODO("PR 2")
    val cleanupHasDeadline: Boolean get() = TODO("PR 2")
    val transcription: TranscriptionOffer? get() = TODO("PR 2")
    val cleanup: CleanupOffer? get() = TODO("PR 2")

    companion object {
        fun fromPrefValue(value: String?): CloudProvider? = TODO("PR 2")
    }
}

enum class CloudTask {
    TRANSCRIPTION, POST_PROCESSING;

    val providerPref: String get() = TODO("PR 2")
    val outputModality: String get() = TODO("PR 2")
    val providers: List<CloudProvider> get() = TODO("PR 2")
    fun modelPref(provider: CloudProvider): String = TODO("PR 2")
    fun defaultModel(provider: CloudProvider): String = TODO("PR 2")
    fun presets(provider: CloudProvider): List<String> = TODO("PR 2")
}

const val CUSTOM_BASE_URL_PREF = "custom_base_url"

/** What every parser reports for a body it can't read. */
const val UNEXPECTED_RESPONSE = "Unexpected response from the server"

data class CloudTarget(
    val provider: CloudProvider?,
    val apiKey: String,
    val model: String,
    val baseUrl: String = provider?.fixedBaseUrl ?: "",
) {
    val keyRequired: Boolean get() = TODO("PR 2")
    val usesCleartext: Boolean get() = TODO("PR 2")
    val missingSetup: String? get() = TODO("PR 2")
    val isConfigured: Boolean get() = TODO("PR 2")
}

fun SharedPreferences.cloudTarget(task: CloudTask): CloudTarget = TODO("PR 2")
fun SharedPreferences.transcriptionTarget(): CloudTarget = TODO("PR 2")
fun SharedPreferences.postProcessingTarget(): CloudTarget = TODO("PR 2")

fun normalizeBaseUrl(raw: String): String = TODO("PR 2")
fun customAddressError(raw: String): String? = TODO("PR 2")
fun customKeyNeedsConfirmation(oldRaw: String, newRaw: String, keySaved: Boolean): Boolean = TODO("PR 2")
fun migrateCustomAddress(raw: String?): String? = TODO("PR 2")

fun apiErrorText(obj: JSONObject): String? = TODO("PR 2")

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

/** Shown when a plain-http custom address is entered; requests to it would be refused. */
const val CLEARTEXT_ADDRESS_MESSAGE = "Use an https address: Android blocks plain http"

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
 * `Authorization: Bearer` only when there is a key; custom servers may run without one.
 * Anthropic uses `x-api-key` with the API version; Gemini uses `x-goog-api-key`.
 */
fun Request.Builder.auth(target: CloudTarget): Request.Builder = when {
    target.provider == CloudProvider.ANTHROPIC ->
        header("x-api-key", target.apiKey).header("anthropic-version", ANTHROPIC_VERSION)
    target.provider == CloudProvider.GEMINI ->
        header("x-goog-api-key", target.apiKey)
    target.apiKey.isBlank() -> this
    else -> header("Authorization", "Bearer ${target.apiKey}")
}

const val ANTHROPIC_VERSION = "2026-10-21"

/**
 * Error message from an OpenAI-style (`{"error": {"message": ...}}`) or Anthropic-style
 * (`{"type": "error", "error": {"message": ...}}`) error body, or from the plain
 * `{"error": "..."}` and FastAPI's `{"detail": "..."}` of custom servers, else `HTTP <code>`.
 */
fun apiErrorMessage(code: Int, body: String): String {
    val obj = runCatching { JSONObject(body) }.getOrNull()
    return listOfNotNull(
        obj?.optJSONObject("error")?.stringOrNull("message"), obj?.stringOrNull("error"), obj?.stringOrNull("detail"),
    ).firstOrNull { it.isNotBlank() } ?: "HTTP $code"
}
