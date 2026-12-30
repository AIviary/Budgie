package io.github.oorgalorg.budgie

import io.github.oorgalorg.budgie.Prefs.geminiThinkingLevel
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

/** The provider table, resolving prefs into targets, custom addresses and auth (docs/specs/02-cloud-requests.md). */
internal class CloudProviderTest {

    private fun headersFor(target: CloudTarget, url: String = "https://example.com/v1/x") =
        Request.Builder().url(url).auth(target).build().headers

    private fun customTranscription(address: String) =
        FakePrefs("transcription_provider" to "custom", CUSTOM_BASE_URL_PREF to address).transcriptionTarget()

    // --- The table: every string here is in existing installs' prefs, so each is checked literally. ---

    @Test fun `golden table of providers`() {
        val order = listOf(CloudProvider.OPENAI, CloudProvider.OPENROUTER, CloudProvider.ANTHROPIC, CloudProvider.GEMINI, CloudProvider.CUSTOM)
        assertEquals(order, CloudProvider.entries.toList())
        data class Row(
            val prefValue: String, val label: String, val keyPref: String, val keyTitle: String, val baseUrl: String?,
            val auth: AuthStyle, val keyRequired: Boolean, val modelList: ModelListKind, val cleanupHasDeadline: Boolean,
        )
        fun row(p: CloudProvider) =
            Row(p.prefValue, p.label, p.keyPref, p.keyTitle, p.fixedBaseUrl, p.auth, p.keyRequired, p.modelList, p.cleanupHasDeadline)
        val expected = mapOf(
            CloudProvider.OPENAI to Row("openai", "OpenAI", "api_key", "OpenAI API key", "https://api.openai.com/v1",
                AuthStyle.BEARER, true, ModelListKind.OPENAI_FILTERED, true),
            CloudProvider.OPENROUTER to Row("openrouter", "OpenRouter", "openrouter_api_key", "OpenRouter API key",
                "https://openrouter.ai/api/v1", AuthStyle.BEARER, true, ModelListKind.OPENROUTER_PUBLIC, true),
            CloudProvider.ANTHROPIC to Row("anthropic", "Anthropic (Claude)", "anthropic_api_key", "Anthropic API key",
                "https://api.anthropic.com/v1", AuthStyle.ANTHROPIC, true, ModelListKind.PRESETS, true),
            CloudProvider.GEMINI to Row("gemini", "Google (Gemini)", "gemini_api_key", "Gemini API key",
                "https://generativelanguage.googleapis.com/v1beta", AuthStyle.GOOGLE, true, ModelListKind.PRESETS, true),
            CloudProvider.CUSTOM to Row("custom", "Custom (OpenAI-compatible)", "custom_api_key", "API key (optional)", null,
                AuthStyle.BEARER, false, ModelListKind.SERVER_UNFILTERED, false),
        )
        for ((provider, want) in expected) assertEquals(provider.name, want, row(provider))
        assertEquals("custom_base_url", CUSTOM_BASE_URL_PREF)
        assertEquals("https://openrouter.ai/api/v1", OpenRouter.BASE_URL)
        assertEquals("2026-10-21", ANTHROPIC_VERSION)
    }

    @Test fun `golden table of what each provider offers per task`() {
        val openAiSpeech = TranscriptionOffer(
            TranscriptionWire.OPENAI_MULTIPART, "openai_transcription_model", "gpt-4o-mini-transcribe",
            listOf("gpt-4o-mini-transcribe", "gpt-4o-transcribe", "whisper-1"),
        )
        val openRouterSpeech = TranscriptionOffer(
            TranscriptionWire.OPENROUTER_JSON, "openrouter_transcription_model", "openai/whisper-large-v3",
            listOf(
                "openai/whisper-large-v3", "openai/whisper-large-v3-turbo", "openai/gpt-4o-mini-transcribe",
                "openai/gpt-4o-transcribe", "mistralai/voxtral-mini-transcribe", "google/chirp-3", "elevenlabs/scribe-v2",
            ),
        )
        val geminiSpeech = TranscriptionOffer(
            TranscriptionWire.GEMINI_INTERACTIONS, "gemini_transcription_model", "gemini-transcribe-1",
            listOf("gemini-transcribe-1", "gemini-3.5-transcribe"),
        )
        val customSpeech = TranscriptionOffer(
            TranscriptionWire.OPENAI_MULTIPART, "custom_transcription_model", "whisper-1",
            listOf("whisper-1", "whisper-large-v3-turbo", "whisper-large-v3"),
        )
        assertEquals(openAiSpeech, CloudProvider.OPENAI.transcription)
        assertEquals(openRouterSpeech, CloudProvider.OPENROUTER.transcription)
        assertNull(CloudProvider.ANTHROPIC.transcription)
        assertEquals(geminiSpeech, CloudProvider.GEMINI.transcription)
        assertEquals(customSpeech, CloudProvider.CUSTOM.transcription)
        assertEquals(GeminiTranscribe.DEFAULT_MODEL, geminiSpeech.defaultModel)

        val cleanupOffers = mapOf(
            CloudProvider.OPENAI to CleanupOffer(CleanupWire.CHAT_COMPLETIONS, "openai_post_processing_model", "gpt-4o-mini",
                listOf("gpt-4o-mini", "gpt-4.1-mini", "gpt-4.1-nano")),
            CloudProvider.OPENROUTER to CleanupOffer(CleanupWire.CHAT_COMPLETIONS, "openrouter_post_processing_model", "openai/gpt-4o-mini",
                listOf("openai/gpt-4o-mini", "openai/gpt-4.1-mini", "google/gemini-2.5-flash-lite")),
            CloudProvider.ANTHROPIC to CleanupOffer(CleanupWire.ANTHROPIC_MESSAGES, "anthropic_post_processing_model", "claude-haiku-5-5",
                listOf("claude-haiku-5-5", "claude-sonnet-5-5")),
            CloudProvider.GEMINI to CleanupOffer(CleanupWire.GEMINI_GENERATE, "gemini_post_processing_model", "gemini-3.1-flash-lite",
                listOf("gemini-3.1-flash-lite", "gemini-3.5-flash-lite", "gemini-3.8-flash", "gemma-4-26b-a4b-it", "gemma-4-31b-it")),
            CloudProvider.CUSTOM to CleanupOffer(CleanupWire.CHAT_COMPLETIONS, "custom_post_processing_model", "gpt-4o-mini",
                listOf("gpt-4o-mini")),
        )
        for ((provider, offer) in cleanupOffers) assertEquals(provider.name, offer, provider.cleanup)
    }

    @Test fun `golden table of the two tasks`() {
        assertEquals("transcription_provider", CloudTask.TRANSCRIPTION.providerPref)
        assertEquals("transcription", CloudTask.TRANSCRIPTION.outputModality)
        assertEquals("post_processing_provider", CloudTask.POST_PROCESSING.providerPref)
        assertEquals("text", CloudTask.POST_PROCESSING.outputModality)
        // Display order, with Anthropic for cleanup only and Gemini for both.
        val speech = listOf(CloudProvider.OPENAI, CloudProvider.OPENROUTER, CloudProvider.GEMINI, CloudProvider.CUSTOM)
        assertEquals(speech, CloudTask.TRANSCRIPTION.providers)
        assertEquals(CloudProvider.entries.toList(), CloudTask.POST_PROCESSING.providers)
    }

    @Test fun `the task accessors read the offers and refuse a provider the task lacks`() {
        for (provider in CloudTask.TRANSCRIPTION.providers) {
            val offer = provider.transcription!!
            assertEquals(offer.modelPref, CloudTask.TRANSCRIPTION.modelPref(provider))
            assertEquals(offer.defaultModel, CloudTask.TRANSCRIPTION.defaultModel(provider))
            assertEquals(offer.presets, CloudTask.TRANSCRIPTION.presets(provider))
        }
        for (provider in CloudTask.POST_PROCESSING.providers) {
            val offer = provider.cleanup!!
            assertEquals(offer.modelPref, CloudTask.POST_PROCESSING.modelPref(provider))
            assertEquals(offer.defaultModel, CloudTask.POST_PROCESSING.defaultModel(provider))
            assertEquals(offer.presets, CloudTask.POST_PROCESSING.presets(provider))
        }
        for (call in listOf<() -> Any>(
            { CloudTask.TRANSCRIPTION.modelPref(CloudProvider.ANTHROPIC) },
            { CloudTask.TRANSCRIPTION.defaultModel(CloudProvider.ANTHROPIC) },
            { CloudTask.TRANSCRIPTION.presets(CloudProvider.ANTHROPIC) },
        )) assertTrue(runCatching(call).isFailure)
    }

    @Test fun `each default model is one of its presets`() {
        for (task in CloudTask.entries) for (provider in task.providers) {
            assertTrue("$task, $provider", task.defaultModel(provider) in task.presets(provider))
        }
    }

    @Test fun `pref values map back to their providers, and nothing else does`() {
        for (provider in CloudProvider.entries) assertSame(provider, CloudProvider.fromPrefValue(provider.prefValue))
        for (other in listOf(null, "", "OpenAI", "OPENAI", "mistral", " openai")) assertNull(other, CloudProvider.fromPrefValue(other))
    }

    @Test fun `the key screen notes say what each hosted key is for`() {
        assertNull(CloudProvider.OPENAI.keyNote)
        assertNull(CloudProvider.OPENROUTER.keyNote)
        for (provider in CloudProvider.entries - CloudProvider.CUSTOM) assertTrue(provider.keyUrl!!.startsWith("https://"))
        assertNull(CloudProvider.CUSTOM.keyUrl)
        assertTrue(CloudProvider.ANTHROPIC.keyNote!!.contains("platform.claude.com"))
        assertTrue(CloudProvider.GEMINI.keyNote!!.contains("aistudio.google.com"))
    }

    // --- Resolving prefs into a target ---

    @Test fun `a fresh install resolves to OpenAI with the default models`() {
        val fresh = FakePrefs()
        assertEquals(CloudTarget(CloudProvider.OPENAI, "", "gpt-4o-mini-transcribe", "https://api.openai.com/v1"), fresh.transcriptionTarget())
        assertEquals(CloudTarget(CloudProvider.OPENAI, "", "gpt-4o-mini", "https://api.openai.com/v1"), fresh.postProcessingTarget())
        val blank = FakePrefs("transcription_provider" to "", "post_processing_provider" to "  ")
        assertSame(CloudProvider.OPENAI, blank.transcriptionTarget().provider)
        assertSame(CloudProvider.OPENAI, blank.postProcessingTarget().provider)
        assertNull(fresh.geminiThinkingLevel())
    }

    @Test fun `the two tasks keep their own provider, key and model`() {
        val prefs = FakePrefs(
            "post_processing_provider" to "openai",
            "transcription_provider" to "openrouter", // each task reads its own pref
            "openrouter_api_key" to "sk-or-9",
            "api_key" to "sk-9",
            "openrouter_transcription_model" to "google/chirp-3",
            "openai_post_processing_model" to "  gpt-4.1-nano\n",
        )
        val speech = prefs.transcriptionTarget()
        assertEquals(CloudTarget(CloudProvider.OPENROUTER, "sk-or-9", "google/chirp-3", "https://openrouter.ai/api/v1"), speech)
        val cleanup = prefs.postProcessingTarget()
        assertEquals(CloudTarget(CloudProvider.OPENAI, "sk-9", "gpt-4.1-nano", "https://api.openai.com/v1"), cleanup)
    }

    @Test fun `a blank model is the default and a model is trimmed`() {
        assertEquals("gpt-4o-mini-transcribe", FakePrefs("openai_transcription_model" to " \t").transcriptionTarget().model)
        assertEquals("whisper-1", FakePrefs("openai_transcription_model" to " whisper-1 ").transcriptionTarget().model)
        val gemini = FakePrefs("post_processing_provider" to "gemini", "gemini_post_processing_model" to "gemma-4-31b-it")
        assertEquals("gemma-4-31b-it", gemini.postProcessingTarget().model)
    }

    @Test fun `hosted base URLs come from the table, never from prefs`() {
        val prefs = FakePrefs(
            "transcription_provider" to "gemini", "gemini_api_key" to "AIza-2",
            "post_processing_provider" to "anthropic", "anthropic_api_key" to "sk-ant-2",
            CUSTOM_BASE_URL_PREF to "https://elsewhere.example",
        )
        assertEquals("https://generativelanguage.googleapis.com/v1beta", prefs.transcriptionTarget().baseUrl)
        assertEquals("https://api.anthropic.com/v1", prefs.postProcessingTarget().baseUrl)
        assertTrue(prefs.transcriptionTarget().isConfigured && prefs.postProcessingTarget().isConfigured)
        // The constructor's default is the table's address too.
        assertEquals("https://api.anthropic.com/v1", CloudTarget(CloudProvider.ANTHROPIC, "k", "m").baseUrl)
        assertEquals("", CloudTarget(CloudProvider.CUSTOM, "", "m").baseUrl)
        assertEquals("", CloudTarget(null, "", "").baseUrl)
    }

    @Test fun `a stored key is cleaned and then builds a request`() {
        assertEquals("sk-abc_123", cleanApiKey("sk-abc_123"))
        assertEquals("sk-abc123", cleanApiKey("\tsk-abc\r\n123  "))
        // A BOM, smart quotes, a zero-width and a non-breaking space, and DEL.
        assertEquals("sk-xyz", cleanApiKey("\uFEFF\u201Csk-\u200Bxyz\u201D\u00A0\u007F"))
        assertEquals("", cleanApiKey("\u200B \n"))
        assertEquals("!~", cleanApiKey("!~"))
        val target = FakePrefs("post_processing_provider" to "gemini", "gemini_api_key" to "AIza\u200B-key\n").postProcessingTarget()
        assertEquals("AIza-key", target.apiKey)
        assertEquals("AIza-key", headersFor(target)["x-goog-api-key"])
    }

    @Test fun `an unknown provider or one the task lacks is no provider`() {
        val prefs = FakePrefs(
            "transcription_provider" to "anthropic",
            "post_processing_provider" to "mistral",
            "api_key" to "sk-openai",
            "anthropic_api_key" to "sk-ant-3",
            "openai_transcription_model" to "whisper-1",
        )
        for (target in listOf(prefs.transcriptionTarget(), prefs.postProcessingTarget())) {
            assertNull(target.provider)
            assertEquals("", target.apiKey)
            assertEquals("", target.model)
            assertEquals("", target.baseUrl)
            assertEquals("cloud provider", target.missingSetup)
            assertFalse(target.isConfigured)
            assertEquals(0, headersFor(target).size)
        }
        // Anthropic stays a cleanup provider.
        val cleanup = FakePrefs("post_processing_provider" to "anthropic", "anthropic_api_key" to "sk-ant-3").postProcessingTarget()
        assertEquals(CloudTarget(CloudProvider.ANTHROPIC, "sk-ant-3", "claude-haiku-5-5", "https://api.anthropic.com/v1"), cleanup)
        assertTrue(cleanup.isConfigured)
    }

    @Test fun `what a target still needs, in order`() {
        assertEquals("cloud provider", CloudTarget(null, "k", "m", "https://host/v1").missingSetup)
        assertEquals("custom server address", customTranscription("").missingSetup)
        assertEquals("custom server address", customTranscription("my server").missingSetup)
        assertNull(customTranscription("http://pc:8000").missingSetup)
        assertEquals("https address for the custom server", customTranscription("http://example.com:8000").missingSetup)
        assertNull(customTranscription("https://pc.example:8000").missingSetup)
        assertEquals("OpenAI API key", CloudTarget(CloudProvider.OPENAI, "", "m").missingSetup)
        assertEquals("OpenRouter API key", FakePrefs("transcription_provider" to "openrouter").transcriptionTarget().missingSetup)
        assertEquals("Anthropic (Claude) API key", CloudTarget(CloudProvider.ANTHROPIC, "", "m").missingSetup)
        assertEquals("Google (Gemini) API key", FakePrefs("transcription_provider" to "gemini").transcriptionTarget().missingSetup)
        // A key that cleans to nothing is no key.
        assertEquals("OpenAI API key", FakePrefs("api_key" to " \u200B\n").transcriptionTarget().missingSetup)
        assertNull(CloudTarget(CloudProvider.OPENAI, "sk", "m").missingSetup)
    }

    @Test fun `only the custom server may go without a key`() {
        for (provider in CloudProvider.entries) {
            assertEquals(provider.name, provider != CloudProvider.CUSTOM, CloudTarget(provider, "", "m").keyRequired)
        }
        val keyless = customTranscription("pc.example.com:8000")
        assertEquals("https://pc.example.com:8000/v1", keyless.baseUrl)
        assertEquals("", keyless.apiKey)
        assertTrue(keyless.isConfigured)
    }

    @Test fun `a plain http address is kept so it can be refused`() {
        assertEquals("http://pc:8000/v1", normalizeBaseUrl("Http://pc:8000"))
        assertEquals("http://10.1.2.3/v1", normalizeBaseUrl("http://10.1.2.3/v1/audio/transcriptions"))
        val target = FakePrefs("post_processing_provider" to "custom", CUSTOM_BASE_URL_PREF to "HTTP://box:9000")
            .postProcessingTarget()
        assertEquals("http://box:9000/v1", target.baseUrl)
        assertTrue(target.usesCleartext)
        assertTrue(target.isConfigured)
        assertFalse(CloudTarget(CloudProvider.OPENAI, "k", "m").usesCleartext)
    }

    @Test fun `the Gemini thinking pref is upper case or unset`() {
        assertNull(FakePrefs().geminiThinkingLevel())
        assertNull(FakePrefs(Prefs.GEMINI_THINKING_LEVEL to "\t").geminiThinkingLevel())
        assertEquals("HIGH", FakePrefs(Prefs.GEMINI_THINKING_LEVEL to "high").geminiThinkingLevel())
    }

    // --- The custom server address ---

    @Test fun `addresses normalize by the path rule`() {
        val cases = mapOf(
            // A host alone gets /v1, with or without scheme, port and trailing slashes.
            "example.com" to "https://example.com/v1",
            "https://example.com////" to "https://example.com/v1",
            "pc.example.com:8000" to "https://pc.example.com:8000/v1",
            "HTTPS://Example.COM:443/" to "https://example.com/v1",
            "  https://spaced.example  " to "https://spaced.example/v1",
            // Any other path is the base as entered.
            "https://example.com/v1/" to "https://example.com/v1",
            "api.groq.com/openai/v1" to "https://api.groq.com/openai/v1",
            "https://example.com/v2" to "https://example.com/v2",
            "https://example.com/api" to "https://example.com/api",
            // A full endpoint is cut back; an empty path then gets /v1.
            "https://x.io/api/v1/chat/completions" to "https://x.io/api/v1",
            "https://x.io/api/v1/audio/transcriptions/" to "https://x.io/api/v1",
            "https://x.io/v1/models" to "https://x.io/v1",
            "https://bare.host/chat/completions" to "https://bare.host/v1",
            "bare.host:8443/audio/transcriptions" to "https://bare.host:8443/v1",
            // Query and fragment dropped.
            "https://example.com/v1?key=abc#frag" to "https://example.com/v1",
            // IPv6 literals.
            "https://[fd12::1]:8000" to "https://[fd12::1]:8000/v1",
            "[fd12::1]/api/" to "https://[fd12::1]/api",
            "" to "",
            " \n" to "",
        )
        for ((raw, expected) in cases) assertEquals(raw, expected, normalizeBaseUrl(raw))
    }

    @Test fun `a user name and password are dropped from the address`() {
        assertEquals("https://host.example/v1", normalizeBaseUrl("https://user:pw@host.example"))
        assertEquals("https://host.example/openai/v1", normalizeBaseUrl("user:secret@host.example/openai/v1"))
        assertEquals("https://host.example:8000/v1", normalizeBaseUrl("https://alice@host.example:8000/chat/completions"))
        val target = customTranscription("https://u:p@pc.example")
        assertEquals("https://pc.example/v1", target.baseUrl)
        assertFalse(target.baseUrl.contains("@"))
    }

    @Test fun `normalizing twice gives the same address`() {
        for (raw in listOf(
            "example.com", "https://x.io/api/v1/chat/completions", "http://pc:8000", "https://u:p@h.example/v2/",
            "https://[fd12::1]:8000", "https://host/chat/completions", "https://example.com/v1?x=1", "nonsense here",
        )) {
            val once = normalizeBaseUrl(raw)
            assertEquals(raw, once, normalizeBaseUrl(once))
        }
    }

    @Test fun `an address that is no http URL normalizes to nothing`() {
        for (bad in listOf("https://", "http://", "https:// /v1", "https://exa mple.com", "ftp://example.com/v1", "://x", "https://host:99999", "my server")) {
            assertEquals(bad, "", normalizeBaseUrl(bad))
            assertEquals(bad, "custom server address", customTranscription(bad).missingSetup)
        }
    }

    @Test fun `why an address can't be saved`() {
        assertNull(customAddressError(""))
        assertNull(customAddressError("   "))
        for (bad in listOf("my server", "https://", "ftp://host/v1", "https://host:70000")) {
            assertEquals(bad, "Not a valid address", customAddressError(bad))
        }
        val userinfo = "Leave out the user name and password: Budgie doesn't send them. Put a key under API key instead."
        assertEquals(userinfo, customAddressError("https://user:pw@host.example"))
        assertEquals(userinfo, customAddressError("https://user@host.example/v1"))
        assertEquals(userinfo, customAddressError("user:pw@host.example"))
        assertNull(customAddressError("http://pc:8000"))
        assertNull(customAddressError("http://127.0.0.1:8000"))
        assertNull(customAddressError("http://localhost:9931"))
        assertEquals(CLEARTEXT_ADDRESS_MESSAGE, customAddressError("http://example.com:8000"))
        assertEquals(CLEARTEXT_ADDRESS_MESSAGE, customAddressError("http://100.64.1.2:8000"))
        assertEquals(
            "Use an https address: plain http is only for this phone and the local network",
            CLEARTEXT_ADDRESS_MESSAGE,
        )
        // The user name is named before plain http.
        assertEquals(userinfo, customAddressError("http://user:pw@pc:8000"))
        for (good in listOf("pc.example.com", "https://api.groq.com/openai/v1", "https://x.io/v1/audio/transcriptions")) {
            assertNull(good, customAddressError(good))
        }
    }

    @Test fun `the key question comes only when the key would go to another host`() {
        // Same host, another path or port: no question.
        assertFalse(customKeyNeedsConfirmation("https://pc.example/v1", "https://pc.example/openai/v1", keySaved = true))
        assertFalse(customKeyNeedsConfirmation("pc.example:8000", "https://pc.example:9000/v1", keySaved = true))
        assertFalse(customKeyNeedsConfirmation("https://PC.Example/v1", "pc.example", keySaved = true))
        // Another host.
        assertTrue(customKeyNeedsConfirmation("https://pc.example/v1", "https://api.groq.com/openai/v1", keySaved = true))
        // The new address is blank or no URL.
        assertTrue(customKeyNeedsConfirmation("https://pc.example/v1", "", keySaved = true))
        assertTrue(customKeyNeedsConfirmation("https://pc.example/v1", "my server", keySaved = true))
        // The old address had no host.
        assertFalse(customKeyNeedsConfirmation("", "https://pc.example/v1", keySaved = true))
        assertFalse(customKeyNeedsConfirmation("my server", "https://pc.example/v1", keySaved = true))
        // No key saved.
        assertFalse(customKeyNeedsConfirmation("https://pc.example/v1", "https://other.example/v1", keySaved = false))
    }

    @Test fun `a stored user name and password are migrated away`() {
        assertEquals("https://host.example/v1", migrateCustomAddress("https://user:pw@host.example"))
        assertEquals("https://host.example/api", migrateCustomAddress("bob@host.example/api"))
        for (unchanged in listOf(null, "", "  ", "https://host.example/v1", "pc:8000", "http://pc:8000", "my server")) {
            assertNull(unchanged, migrateCustomAddress(unchanged))
        }
    }

    // --- Auth headers ---

    @Test fun `each auth style sends its own headers`() {
        val bearer = headersFor(CloudTarget(CloudProvider.OPENROUTER, "sk-or-5", "m"))
        assertEquals("Bearer sk-or-5", bearer["Authorization"])
        assertEquals(1, bearer.size)
        val anthropic = headersFor(CloudTarget(CloudProvider.ANTHROPIC, "sk-ant-5", "m"))
        assertEquals("sk-ant-5", anthropic["x-api-key"])
        assertEquals(ANTHROPIC_VERSION, anthropic["anthropic-version"])
        assertNull(anthropic["Authorization"])
        val google = headersFor(CloudTarget(CloudProvider.GEMINI, "AIza-5", "m"))
        assertEquals("AIza-5", google["x-goog-api-key"])
        assertNull(google["Authorization"])
        assertNull(google["x-api-key"])
        val custom = headersFor(CloudTarget(CloudProvider.CUSTOM, "gsk-5", "m", "https://api.groq.com/openai/v1"))
        assertEquals("Bearer gsk-5", custom["Authorization"])
    }

    @Test fun `no header is sent without a key`() {
        for (provider in CloudProvider.entries) {
            val headers = headersFor(CloudTarget(provider, "", "m", "https://host.example/v1"))
            for (name in headers.names()) assertFalse("$provider $name", headers[name].isNullOrEmpty())
            assertNull(provider.name, headers["Authorization"])
            assertNull(provider.name, headers["x-api-key"])
            assertNull(provider.name, headers["x-goog-api-key"])
        }
    }

    // --- Kept helpers ---

    @Test fun `a request that can't be built names the address or the key, never the key`() {
        assertEquals("Invalid server address", requestBuildError("ftp://example.com/v1/messages"))
        assertEquals("Invalid server address", requestBuildError("/chat/completions"))
        assertEquals("Invalid model or server address", requestBuildError("https://exa mple.com/v1", "Invalid model or server address"))
        assertEquals("The API key contains invalid characters", requestBuildError("https://api.anthropic.com/v1/messages"))
    }

    @Test fun `error text in a body`() {
        fun text(json: String) = apiErrorText(org.json.JSONObject(json))
        assertEquals("Bad key", text("""{"error":{"message":"Bad key","type":"x"}}"""))
        assertEquals("model not loaded", text("""{"error":"model not loaded"}"""))
        assertEquals("Not Found", text("""{"detail":"Not Found"}"""))
        assertEquals("from message", text("""{"error":{"message":"from message"},"detail":"from detail"}"""))
        assertEquals("from detail", text("""{"error":{"message":"  "},"detail":"from detail"}"""))
        assertNull(text("""{"detail":[{"loc":["body"],"msg":"field required"}]}"""))
        assertNull(text("""{"error":null,"detail":null}"""))
        assertNull(text("""{"choices":[]}"""))
    }

    @Test fun `API error messages fall back to the status`() {
        assertEquals("Key revoked", apiErrorMessage(401, """{"error": {"message": "Key revoked"}}"""))
        val anthropicBody = """{"type": "error", "error": {"type": "authentication_error", "message": "invalid x-api-key"}}"""
        assertEquals("invalid x-api-key", apiErrorMessage(401, anthropicBody))
        assertEquals("API key not valid.", apiErrorMessage(400, """{"error":{"code":400,"message":"API key not valid."}}"""))
        assertEquals("model not loaded", apiErrorMessage(500, """{"error":"model not loaded"}"""))
        assertEquals("HTTP 422", apiErrorMessage(422, """{"detail":[{"msg":"field required"}]}"""))
        assertEquals("HTTP 400", apiErrorMessage(400, """{"error":"   "}"""))
        assertEquals("HTTP 502", apiErrorMessage(502, "<html><body>502 Bad Gateway</body></html>"))
        assertEquals("HTTP 503", apiErrorMessage(503, ""))
        assertEquals("HTTP 200", apiErrorMessage(200, "[1, 2]"))
    }

    @Test fun `the local network check reads the parsed host`() {
        for (local in listOf(
            "https://192.168.1.10:8000/v1", "https://10.0.0.2/v1", "https://172.20.1.1/v1", "https://169.254.3.4/v1",
            "https://100.101.102.103:8443/v1", "https://pc:8000/v1", "https://nas.local/v1", "https://pc.local/v1", "https://nas.lan/v1",
            "https://box.home/v1", "https://box.home.arpa/v1", "https://svc.internal/v1", "https://box.ts.net/v1",
            "https://box.tail1234.ts.net/v1",
            "https://[fd12::1]:8000/v1", "https://[fe80::1]/v1", "https://user:pw@192.168.1.10:8000/v1",
            "https://user@[fd12::1]:8000/v1",
        )) assertTrue(local, looksLikeLocalNetwork(local))
        for (public in listOf(
            "https://api.groq.com/openai/v1", "https://172.32.0.1/v1", "https://100.128.0.1/v1", "https://8.8.8.8/v1",
            "https://localhost:8000/v1", "", "not a url", "https://[2001:db8::1]/v1", "https://user:pw@api.example.com/v1",
            "https://pc@api.example.com/v1",
        )) assertFalse(public, looksLikeLocalNetwork(public))
    }

    // --- Which model list the picker may load ---

    @Test fun `the picker loads a list only where it can`() {
        val prefs = FakePrefs()
        fun source(target: CloudTarget, task: CloudTask = CloudTask.POST_PROCESSING) = modelListSource(target, task)
        assertEquals(ModelListSource.Unavailable(ModelListBlock.NO_PROVIDER), source(CloudTarget(null, "", "")))
        assertEquals(ModelListSource.PresetsOnly, source(CloudTarget(CloudProvider.ANTHROPIC, "", "m")))
        assertEquals(ModelListSource.PresetsOnly, source(CloudTarget(CloudProvider.GEMINI, "AIza", "m"), CloudTask.TRANSCRIPTION))
        assertEquals(ModelListSource.Fetch(ModelListKind.OPENROUTER_PUBLIC), source(CloudTarget(CloudProvider.OPENROUTER, "", "m")))
        assertEquals(ModelListSource.Unavailable(ModelListBlock.NEEDS_KEY), source(prefs.postProcessingTarget()))
        assertEquals(ModelListSource.Fetch(ModelListKind.OPENAI_FILTERED), source(CloudTarget(CloudProvider.OPENAI, "sk", "m")))
        assertEquals(ModelListSource.Unavailable(ModelListBlock.NEEDS_ADDRESS), source(customTranscription(""), CloudTask.TRANSCRIPTION))
        assertEquals(ModelListSource.Unavailable(ModelListBlock.NEEDS_ADDRESS), source(customTranscription("my server"), CloudTask.TRANSCRIPTION))
        assertEquals(ModelListSource.Fetch(ModelListKind.SERVER_UNFILTERED), source(customTranscription("http://pc:8000"), CloudTask.TRANSCRIPTION))
        assertEquals(ModelListSource.Unavailable(ModelListBlock.NEEDS_HTTPS), source(customTranscription("http://example.com:8000"), CloudTask.TRANSCRIPTION))
        assertEquals(ModelListSource.Fetch(ModelListKind.SERVER_UNFILTERED), source(customTranscription("https://pc:8000"), CloudTask.TRANSCRIPTION))
        assertNotNull(source(CloudTarget(CloudProvider.CUSTOM, "gsk", "m", "https://api.groq.com/openai/v1")) as? ModelListSource.Fetch)
    }

    // --- Review round 1 ---

    @Test fun `an endpoint is cut off again and again, whatever its case`() {
        val cases = mapOf(
            "https://x/v1/models/models" to "https://x/v1",
            "https://x/v1/chat/completions/models" to "https://x/v1",
            "https://x/V1/Chat/Completions" to "https://x/V1",
            "https://x/AUDIO/TRANSCRIPTIONS" to "https://x/v1",
            "x.example/api/Models/" to "https://x.example/api",
        )
        for ((typed, base) in cases) assertEquals(typed, base, normalizeBaseUrl(typed))
    }

    @Test fun `no provider means no header, even with a key`() {
        assertEquals(0, headersFor(CloudTarget(null, "k", "")).size)
        assertEquals(0, headersFor(CloudTarget(null, "sk-real-looking-key", "m", "https://api.openai.com/v1")).size)
    }

    @Test fun `a key row shows only the end of the key`() {
        assertEquals("", maskedKey(""))
        assertEquals("…***", maskedKey("a"))
        assertEquals("…***", maskedKey("1234567"))
        assertEquals("…5678", maskedKey("12345678"))
        assertEquals("…WXyz", maskedKey("sk-proj-abcdefghijklmnopWXyz"))
    }

    @Test fun `the address row says what the stored address is`() {
        assertEquals("Not set", addressSummary(""))
        assertEquals("Not set", addressSummary("  \n"))
        assertEquals("Not a valid address", addressSummary("my server"))
        assertEquals("Not a valid address", addressSummary("ftp://files.example/v1"))
        assertEquals("http://pc:8000/v1\n$LAN_HTTP_WARNING", addressSummary("http://pc:8000"))
        assertEquals("http://127.0.0.1:8000/v1", addressSummary("http://127.0.0.1:8000"))
        assertEquals("http://example.com:8000/v1\nBlocked: Budgie only connects to a public host over https", addressSummary("http://example.com:8000"))
        assertEquals("https://api.groq.com/openai/v1", addressSummary("api.groq.com/openai/v1"))
        assertEquals("https://pc.example/v1", addressSummary("https://user:pw@pc.example"))
    }

    @Test fun `a provider the task doesn't offer has no model list`() {
        val claude = CloudTarget(CloudProvider.ANTHROPIC, "sk-ant", "claude-haiku-5-5")
        assertEquals(ModelListSource.Unavailable(ModelListBlock.NO_PROVIDER), modelListSource(claude, CloudTask.TRANSCRIPTION))
        assertEquals(ModelListSource.PresetsOnly, modelListSource(claude, CloudTask.POST_PROCESSING))
    }
}
