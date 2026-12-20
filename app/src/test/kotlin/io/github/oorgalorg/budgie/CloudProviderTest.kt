package io.github.oorgalorg.budgie

import android.content.SharedPreferences
import io.github.oorgalorg.budgie.Prefs.geminiThinkingLevel
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class CloudProviderTest {

    @Test fun `defaults to OpenAI with current models`() {
        val prefs = FakePrefs()
        assertEquals(CloudTarget(CloudProvider.OPENAI, "", "gpt-4o-mini-transcribe"), prefs.transcriptionTarget())
        assertEquals(CloudTarget(CloudProvider.OPENAI, "", "gpt-4o-mini"), prefs.postProcessingTarget())
        assertNull(prefs.geminiThinkingLevel())
    }

    @Test fun `each task has its own provider, key and model`() {
        val prefs = FakePrefs(
            "transcription_provider" to "openrouter",
            "openrouter_api_key" to "sk-or-1",
            "api_key" to "sk-1",
            "openrouter_transcription_model" to "mistralai/voxtral-mini-transcribe",
            "openai_post_processing_model" to " gpt-4.1-mini ",
        )
        assertEquals(
            CloudTarget(CloudProvider.OPENROUTER, "sk-or-1", "mistralai/voxtral-mini-transcribe"),
            prefs.transcriptionTarget()
        )
        assertEquals(CloudTarget(CloudProvider.OPENAI, "sk-1", "gpt-4.1-mini"), prefs.postProcessingTarget())
    }

    @Test fun `blank model falls back to default`() {
        val prefs = FakePrefs("openai_transcription_model" to "  ")
        assertEquals("gpt-4o-mini-transcribe", prefs.transcriptionTarget().model)
    }

    @Test fun `gemini thinking level pref is uppercase or unset`() {
        assertNull(FakePrefs().geminiThinkingLevel())
        assertNull(FakePrefs(Prefs.GEMINI_THINKING_LEVEL to "  ").geminiThinkingLevel())
        assertEquals("LOW", FakePrefs(Prefs.GEMINI_THINKING_LEVEL to "low").geminiThinkingLevel())
    }

    @Test fun `every provider has a default among its presets`() {
        for (task in CloudTask.entries) for (provider in task.providers) {
            assertTrue("$task/$provider", task.defaultModel(provider) in task.presets(provider))
        }
    }

    @Test fun `Anthropic is a cleanup provider only`() {
        assertFalse(CloudProvider.ANTHROPIC in CloudTask.TRANSCRIPTION.providers)
        assertTrue(CloudProvider.ANTHROPIC in CloudTask.POST_PROCESSING.providers)
        val prefs = FakePrefs(
            "transcription_provider" to "anthropic",
            "post_processing_provider" to "anthropic",
            "anthropic_api_key" to "sk-ant-1",
        )
        assertEquals(CloudProvider.OPENAI, prefs.transcriptionTarget().provider)
        assertEquals(
            CloudTarget(CloudProvider.ANTHROPIC, "sk-ant-1", "claude-haiku-5-5", "https://api.anthropic.com/v1"),
            prefs.postProcessingTarget()
        )
        assertTrue(prefs.postProcessingTarget().isConfigured)
    }

    @Test fun `Anthropic sends its key as x-api-key with the API version`() {
        val target = CloudTarget(CloudProvider.ANTHROPIC, "sk-ant-1", "claude-haiku-5-5")
        val request = okhttp3.Request.Builder().url("https://api.anthropic.com/v1/messages").auth(target).build()
        assertEquals("sk-ant-1", request.header("x-api-key"))
        assertEquals(ANTHROPIC_VERSION, request.header("anthropic-version"))
        assertNull(request.header("Authorization"))
        val openAi = okhttp3.Request.Builder().url("https://api.openai.com/v1/x")
            .auth(CloudTarget(CloudProvider.OPENAI, "sk-1", "m")).build()
        assertEquals("Bearer sk-1", openAi.header("Authorization"))
    }

    @Test fun `Gemini is a cleanup and translation provider, not a transcription provider`() {
        assertFalse(CloudProvider.GEMINI in CloudTask.TRANSCRIPTION.providers)
        assertTrue(CloudProvider.GEMINI in CloudTask.POST_PROCESSING.providers)
        val prefs = FakePrefs(
            "transcription_provider" to "gemini",
            "post_processing_provider" to "gemini",
            "gemini_api_key" to "AIza-test-1",
        )
        assertEquals(CloudProvider.OPENAI, prefs.transcriptionTarget().provider)
        assertEquals(
            CloudTarget(
                CloudProvider.GEMINI,
                "AIza-test-1",
                "gemini-3.1-flash-lite",
                "https://generativelanguage.googleapis.com/v1beta",
            ),
            prefs.postProcessingTarget()
        )
        assertTrue(prefs.postProcessingTarget().isConfigured)
    }

    @Test fun `Gemini presets include Flash Lite and both Gemma chat models`() {
        assertEquals("gemini-3.1-flash-lite", CloudTask.POST_PROCESSING.defaultModel(CloudProvider.GEMINI))
        assertEquals(
            listOf(
                "gemini-3.1-flash-lite",
                "gemini-3.5-flash-lite",
                "gemini-3.8-flash",
                "gemma-4-26b-a4b-it",
                "gemma-4-31b-it",
            ),
            CloudTask.POST_PROCESSING.presets(CloudProvider.GEMINI),
        )
        val saved = FakePrefs(
            "post_processing_provider" to "gemini",
            "gemini_api_key" to "AIza-test-1",
            "gemini_post_processing_model" to "gemini-3.5-flash-lite",
        )
        assertEquals("gemini-3.5-flash-lite", saved.postProcessingTarget().model)
    }

    @Test fun `Gemini sends its key as x-goog-api-key`() {
        val target = CloudTarget(CloudProvider.GEMINI, "AIza-test-1", "gemini-3.5-flash-lite")
        val request = okhttp3.Request.Builder()
            .url("https://generativelanguage.googleapis.com/v1beta/models/gemini-3.5-flash-lite:generateContent")
            .auth(target)
            .build()
        assertEquals("AIza-test-1", request.header("x-goog-api-key"))
        assertNull(request.header("Authorization"))
        assertNull(request.header("x-api-key"))
    }

    @Test fun `a stored key loses whitespace and characters a header can't carry`() {
        assertEquals("sk-abc_123", cleanApiKey("sk-abc_123"))
        assertEquals("sk-abc123", cleanApiKey("  sk-abc\n123\t\r\n"))
        // Zero-width space, non-breaking space, smart quotes, a BOM and DEL.
        assertEquals("sk-abc123", cleanApiKey("\uFEFF\u201Csk-abc\u200B123\u201D\u00A0\u007F"))
        assertEquals("", cleanApiKey(" \n"))
        assertEquals("!~", cleanApiKey("!~"))

        val prefs = FakePrefs("post_processing_provider" to "anthropic", "anthropic_api_key" to "sk-ant-\u200Bkey\n")
        val target = prefs.postProcessingTarget()
        assertEquals("sk-ant-key", target.apiKey)
        // OkHttp accepts the cleaned key; the stored one would throw here.
        val request = okhttp3.Request.Builder().url("https://api.anthropic.com/v1/messages").auth(target).build()
        assertEquals("sk-ant-key", request.header("x-api-key"))
        assertNotNull(FakePrefs("api_key" to " \u200B").transcriptionTarget().missingSetup)
    }

    @Test fun `a request that can't be built names the address or the key, never the key itself`() {
        assertEquals("Invalid API address", requestBuildError("ftp://example.com/v1/messages"))
        assertEquals("Invalid API address", requestBuildError("/chat/completions"))
        assertEquals("Invalid model or API address", requestBuildError("https://exa mple.com/v1", "Invalid model or API address"))
        assertEquals("The API key contains invalid characters", requestBuildError("https://api.anthropic.com/v1/messages"))
    }

    @Test fun `api error message`() {
        assertEquals("Bad key", apiErrorMessage(401, """{"error":{"message":"Bad key"}}"""))
        assertEquals(
            "invalid x-api-key",
            apiErrorMessage(401, """{"type":"error","error":{"type":"authentication_error","message":"invalid x-api-key"}}""")
        )
        assertEquals(
            "API key not valid.",
            apiErrorMessage(400, """{"error":{"code":400,"message":"API key not valid.","status":"INVALID_ARGUMENT"}}""")
        )
        assertEquals("HTTP 502", apiErrorMessage(502, "<html>Bad gateway</html>"))
        assertEquals("HTTP 500", apiErrorMessage(500, ""))
    }

    @Test fun `api error message of a custom server`() {
        assertEquals("model not loaded", apiErrorMessage(500, """{"error":"model not loaded"}"""))
        assertEquals("Not Found", apiErrorMessage(404, """{"detail":"Not Found"}"""))
        // Strings only: FastAPI's validation errors are a list.
        assertEquals("HTTP 422", apiErrorMessage(422, """{"detail":[{"loc":["body","file"],"msg":"field required"}]}"""))
        assertEquals("HTTP 400", apiErrorMessage(400, """{"error":null,"detail":null}"""))
        assertEquals("HTTP 400", apiErrorMessage(400, """{"error":"  "}"""))
        assertEquals("first", apiErrorMessage(400, """{"error":{"message":"first"},"detail":"second"}"""))
        assertEquals("second", apiErrorMessage(400, """{"error":{"message":""},"detail":"second"}"""))
    }

    @Test fun `OpenAI model list is filtered by task`() {
        val json = JSONObject().put("data", org.json.JSONArray(listOf(
            "gpt-4o-mini", "gpt-4o-mini-transcribe", "whisper-1", "gpt-4o-mini-tts", "o4-mini",
            "text-embedding-3-small", "gpt-4o-realtime-preview", "dall-e-3", "gpt-4.1-nano",
        ).map { JSONObject().put("id", it) })).toString()

        assertEquals(listOf("gpt-4o-mini-transcribe", "whisper-1"), OpenAiModels.parseModels(json, CloudTask.TRANSCRIPTION))
        assertEquals(listOf("gpt-4.1-nano", "gpt-4o-mini", "o4-mini"), OpenAiModels.parseModels(json, CloudTask.POST_PROCESSING))
    }
}

/** Map-backed SharedPreferences for reading in JVM tests. */
class FakePrefs(vararg values: Pair<String, Any>) : SharedPreferences {
    private val map = values.toMap()
    override fun getAll() = map
    override fun getString(key: String, defValue: String?) = map[key] as? String ?: defValue
    override fun getStringSet(key: String, defValues: Set<String>?) = defValues
    override fun getInt(key: String, defValue: Int) = map[key] as? Int ?: defValue
    override fun getLong(key: String, defValue: Long) = map[key] as? Long ?: defValue
    override fun getFloat(key: String, defValue: Float) = map[key] as? Float ?: defValue
    override fun getBoolean(key: String, defValue: Boolean) = map[key] as? Boolean ?: defValue
    override fun contains(key: String) = key in map
    override fun edit(): SharedPreferences.Editor = throw UnsupportedOperationException()
    override fun registerOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) {}
    override fun unregisterOnSharedPreferenceChangeListener(l: SharedPreferences.OnSharedPreferenceChangeListener) {}
}
