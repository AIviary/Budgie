package io.github.oorgalorg.budgie

import android.content.SharedPreferences
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import org.json.JSONObject

enum class CloudProvider(val label: String, val keyPref: String) {
    OPENAI("OpenAI", "api_key"),
    OPENROUTER("OpenRouter", "openrouter_api_key"),
    /** Claude through the Anthropic Messages API; cleanup and translation (it doesn't transcribe audio). */
    ANTHROPIC("Anthropic (Claude)", "anthropic_api_key"),
    /** Gemini through the Google Gemini API: transcription, cleanup and translation. */
    GEMINI("Google (Gemini)", "gemini_api_key"),
    /** Any OpenAI-compatible server (Groq, a self-hosted Whisper server, ...) at the `custom_base_url` pref. */
    CUSTOM("Custom (OpenAI-compatible)", "custom_api_key");

    val prefValue get() = name.lowercase()

    companion object {
        fun from(value: String?) = entries.firstOrNull { it.prefValue == value } ?: OPENAI
    }
}

const val CUSTOM_BASE_URL_PREF = "custom_base_url"

/**
 * Provider, credentials, model and API base URL (ending in `/v1` or the provider's equivalent)
 * for one kind of cloud request, resolved from prefs. [baseUrl] is blank for a custom provider
 * whose address isn't set.
 */
data class CloudTarget(
    val provider: CloudProvider,
    val apiKey: String,
    val model: String,
    val baseUrl: String = defaultBaseUrl(provider),
) {
    /** A custom server may run without a key; the hosted providers need one. */
    val keyRequired get() = provider != CloudProvider.CUSTOM
    /** A plain-http custom address: Android refuses it (`usesCleartextTraffic="false"`). */
    val usesCleartext get() = baseUrl.startsWith("http://", ignoreCase = true)
    val isConfigured get() = missingSetup == null

    /** What is still missing before requests can be sent, in words for "Set the … in Budgie"; null when ready. */
    val missingSetup: String? get() = when {
        baseUrl.isBlank() -> "custom server address"
        usesCleartext -> "https address for the custom server"
        keyRequired && apiKey.isBlank() -> "${provider.label} API key"
        else -> null
    }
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

/** Shown when a plain-http custom address is entered; requests to it would be refused. */
const val CLEARTEXT_ADDRESS_MESSAGE = "Use an https address: Android blocks plain http"

fun defaultBaseUrl(provider: CloudProvider) = when (provider) {
    CloudProvider.OPENAI -> "https://api.openai.com/v1"
    CloudProvider.OPENROUTER -> OpenRouter.BASE_URL
    CloudProvider.ANTHROPIC -> "https://api.anthropic.com/v1"
    CloudProvider.GEMINI -> "https://generativelanguage.googleapis.com/v1beta"
    CloudProvider.CUSTOM -> ""
}

/** The endpoints Budgie adds to a base URL; one at the end of an entered address is cut off again. */
private val API_ENDPOINTS = listOf("/audio/transcriptions", "/chat/completions", "/models")

/**
 * Normalize a user-entered custom API address to a base URL, to which the endpoints are added.
 * https is added when no scheme is given, a query is dropped, and then:
 * - a host alone (`pc.example.com:8000`) gets `/v1`;
 * - a full `/audio/transcriptions`, `/chat/completions` or `/models` address is cut back to what
 *   comes before the endpoint. An empty path then gets `/v1` (`https://host/chat/completions`
 *   is `https://host/v1`);
 * - any other path is the base as entered, `/v1` or not (`/openai/v1`, `/v2`, `/api`): some
 *   servers have no `/v1`, so none is guessed.
 *
 * An http:// address is kept, so [CloudTarget.usesCleartext] can report it. Returns "" for blank
 * input and for an address that is no http(s) URL (`https://`, a space in the host), which then
 * counts as not set ([CloudTarget.missingSetup]) rather than failing with each request.
 */
fun normalizeBaseUrl(raw: String): String {
    val entered = raw.trim()
    if (entered.isEmpty()) return ""
    val url = (if ("://" in entered) entered else "https://$entered").toHttpUrlOrNull() ?: return ""
    var path = url.encodedPath.trimEnd('/')
    val endpoint = API_ENDPOINTS.firstOrNull { path.endsWith(it) }
    if (endpoint != null) path = path.removeSuffix(endpoint).trimEnd('/')
    // After a host-only address, or after a stripped endpoint leaves no path, add /v1.
    if (path.isEmpty()) path = "/v1"
    return url.newBuilder().encodedPath(path.ifEmpty { "/" }).query(null).fragment(null).build()
        .toString().trimEnd('/')
}

/**
 * The two kinds of cloud requests. Each picks its provider and, per provider, its model
 * separately. [outputModality] is the OpenRouter `/models` filter for the picker.
 */
enum class CloudTask(
    val providerPref: String,
    val outputModality: String,
    private val modelPrefs: Map<CloudProvider, String>,
    private val defaults: Map<CloudProvider, String>,
    private val presets: Map<CloudProvider, List<String>>,
) {
    TRANSCRIPTION(
        providerPref = "transcription_provider",
        outputModality = "transcription",
        modelPrefs = mapOf(
            CloudProvider.OPENAI to "openai_transcription_model",
            CloudProvider.OPENROUTER to "openrouter_transcription_model",
            CloudProvider.GEMINI to "gemini_transcription_model",
            CloudProvider.CUSTOM to "custom_transcription_model",
        ),
        defaults = mapOf(
            CloudProvider.OPENAI to "gpt-4o-mini-transcribe",
            CloudProvider.OPENROUTER to "openai/whisper-large-v3",
            CloudProvider.GEMINI to GeminiTranscribe.DEFAULT_MODEL,
            CloudProvider.CUSTOM to "whisper-1",
        ),
        presets = mapOf(
            CloudProvider.OPENAI to listOf(
                "gpt-4o-mini-transcribe",
                "gpt-4o-transcribe",
                "whisper-1",
            ),
            CloudProvider.OPENROUTER to listOf(
                "openai/whisper-large-v3",
                "openai/whisper-large-v3-turbo",
                "openai/gpt-4o-mini-transcribe",
                "openai/gpt-4o-transcribe",
                "mistralai/voxtral-mini-transcribe",
                "google/chirp-3",
                "elevenlabs/scribe-v2",
            ),
            CloudProvider.GEMINI to listOf(GeminiTranscribe.DEFAULT_MODEL, "gemini-3.5-transcribe"),
            CloudProvider.CUSTOM to listOf("whisper-1", "whisper-large-v3-turbo", "whisper-large-v3"),
        ),
    ),
    POST_PROCESSING(
        providerPref = "post_processing_provider",
        outputModality = "text",
        modelPrefs = mapOf(
            CloudProvider.OPENAI to "openai_post_processing_model",
            CloudProvider.OPENROUTER to "openrouter_post_processing_model",
            CloudProvider.ANTHROPIC to "anthropic_post_processing_model",
            CloudProvider.GEMINI to "gemini_post_processing_model",
            CloudProvider.CUSTOM to "custom_post_processing_model",
        ),
        defaults = mapOf(
            CloudProvider.OPENAI to "gpt-4o-mini",
            CloudProvider.OPENROUTER to "openai/gpt-4o-mini",
            CloudProvider.ANTHROPIC to "claude-haiku-5-5",
            CloudProvider.GEMINI to "gemini-3.1-flash-lite",
            CloudProvider.CUSTOM to "gpt-4o-mini",
        ),
        presets = mapOf(
            CloudProvider.OPENAI to listOf("gpt-4o-mini", "gpt-4.1-mini", "gpt-4.1-nano"),
            CloudProvider.OPENROUTER to listOf(
                "openai/gpt-4o-mini",
                "openai/gpt-4.1-mini",
                "google/gemini-2.5-flash-lite",
            ),
            CloudProvider.ANTHROPIC to listOf("claude-haiku-5-5", "claude-sonnet-5-5"),
            CloudProvider.GEMINI to listOf(
                "gemini-3.1-flash-lite",
                "gemini-3.5-flash-lite",
                "gemini-3.8-flash",
                "gemma-4-26b-a4b-it",
                "gemma-4-31b-it",
            ),
            CloudProvider.CUSTOM to listOf("gpt-4o-mini"),
        ),
    );

    /** The providers that can do this task, in display order. */
    val providers: List<CloudProvider> get() = CloudProvider.entries.filter { it in modelPrefs }

    fun modelPref(provider: CloudProvider) = modelPrefs.getValue(provider)
    fun defaultModel(provider: CloudProvider) = defaults.getValue(provider)
    fun presets(provider: CloudProvider) = presets.getValue(provider)
}

fun SharedPreferences.cloudTarget(task: CloudTask): CloudTarget {
    val provider = CloudProvider.from(getString(task.providerPref, null)).takeIf { it in task.providers }
        ?: CloudProvider.OPENAI
    val model = getString(task.modelPref(provider), null)?.trim()
        ?.takeIf { it.isNotEmpty() } ?: task.defaultModel(provider)
    val baseUrl = if (provider == CloudProvider.CUSTOM) normalizeBaseUrl(getString(CUSTOM_BASE_URL_PREF, "").orEmpty())
        else defaultBaseUrl(provider)
    return CloudTarget(provider, cleanApiKey(getString(provider.keyPref, "") ?: ""), model, baseUrl)
}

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

fun SharedPreferences.transcriptionTarget() = cloudTarget(CloudTask.TRANSCRIPTION)
fun SharedPreferences.postProcessingTarget() = cloudTarget(CloudTask.POST_PROCESSING)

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
