package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.json.JSONObject
import org.junit.Test

class PostProcessorTest {

    @Test
    fun parseSuccess() {
        val json = """
        {
            "id": "chatcmpl-123",
            "object": "chat.completion",
            "created": 1677652288,
            "model": "gpt-4o-mini",
            "choices": [{
                "index": 0,
                "message": {
                    "role": "assistant",
                    "content": "Hello there, how are you?"
                },
                "finish_reason": "stop"
            }],
            "usage": {
                "prompt_tokens": 9,
                "completion_tokens": 12,
                "total_tokens": 21
            }
        }
        """.trimIndent()

        val result = PostProcessor.parseResponse(json)
        assertEquals("Hello there, how are you?", result.text)
        assertEquals(null, result.error)
    }

    @Test
    fun parseError() {
        val json = """
        {
            "error": {
                "message": "Incorrect API key provided.",
                "type": "invalid_request_error",
                "param": null,
                "code": "invalid_api_key"
            }
        }
        """.trimIndent()

        val result = PostProcessor.parseResponse(json)
        assertEquals(null, result.text)
        assertEquals("Incorrect API key provided.", result.error)
    }

    @Test
    fun parseEmptyChoices() {
        val json = """
        {
            "choices": []
        }
        """.trimIndent()

        val result = PostProcessor.parseResponse(json)
        assertEquals(null, result.text)
        assertEquals("No choices in response", result.error)
    }

    @Test
    fun parseInvalidJson() {
        val result = PostProcessor.parseResponse("invalid json")
        assertEquals(null, result.text)
        assertTrue(
            result.error?.contains("JSONObject") == true ||
                result.error?.contains("must begin with '{'") == true
        )
    }

    @Test fun `detects models that reject temperature`() {
        val body = """{"error":{"message":"Unsupported value: 'temperature' does not support 0.0 with this model.","param":"temperature"}}"""
        assertTrue(PostProcessor.rejectsTemperature(400, body))
        assertFalse(PostProcessor.rejectsTemperature(401, body))
        assertFalse(PostProcessor.rejectsTemperature(400, """{"error":{"message":"Invalid model"}}"""))
    }

    @Test fun `request body only sets temperature when asked`() {
        val with = org.json.JSONObject(PostProcessor.requestBody("hi", "p", "m", withTemperature = true))
        val without = org.json.JSONObject(PostProcessor.requestBody("hi", "p", "m", withTemperature = false))
        assertEquals(0.0, with.getDouble("temperature"), 0.0)
        assertFalse(without.has("temperature"))
        assertEquals("hi", without.getJSONArray("messages").getJSONObject(1).getString("content"))
    }

    @Test
    fun anthropicRequestBody() {
        val body = JSONObject(PostProcessor.anthropicRequestBody("um hello", "Clean it.", "claude-haiku-5-5"))
        assertEquals("claude-haiku-5-5", body.getString("model"))
        assertEquals(PostProcessor.ANTHROPIC_MAX_TOKENS, body.getInt("max_tokens"))
        // The note first, so the prompt (and a translate instruction at its end) is read last.
        assertEquals("${PostProcessor.TRANSCRIPT_NOTE}\n\nClean it.", body.getString("system"))
        assertTrue(body.getString("system").contains("<transcript>"))
        val message = body.getJSONArray("messages").getJSONObject(0)
        assertEquals("user", message.getString("role"))
        assertEquals("<transcript>\num hello\n</transcript>", message.getString("content"))
        assertFalse(body.has("temperature"))
        assertEquals("disabled", body.getJSONObject("thinking").getString("type"))
        assertEquals("low", body.getJSONObject("output_config").getString("effort"))

        val sonnet = JSONObject(PostProcessor.anthropicRequestBody("x", "p", "claude-sonnet-5-5"))
        assertEquals("between_tools", sonnet.getJSONObject("thinking").getString("type"))
        val other = JSONObject(PostProcessor.anthropicRequestBody("x", "p", "claude-opus-5-5"))
        assertFalse(other.has("thinking"))

        val plain = JSONObject(PostProcessor.anthropicRequestBody("x", "p", "claude-haiku-5-5", tuned = false))
        assertFalse(plain.has("thinking"))
        assertFalse(plain.has("output_config"))
    }

    @Test
    fun parseAnthropicResponse() {
        val ok = PostProcessor.parseAnthropicResponse(
            """{"type":"message","content":[{"type":"thinking","thinking":""},{"type":"text","text":"Hello, "},{"type":"text","text":"world."}],"stop_reason":"end_turn"}"""
        )
        assertEquals("Hello, world.", ok.text)
        assertNull(ok.error)

        val tagged = PostProcessor.parseAnthropicResponse(
            """{"content":[{"type":"text","text":"<transcript>\nHi.\n</transcript>"}],"stop_reason":"end_turn"}"""
        )
        assertEquals("Hi.", tagged.text)

        assertNull(PostProcessor.parseAnthropicResponse("""{"content":[],"stop_reason":"refusal"}""").text)
        assertEquals(
            "The cleaned text was cut off (too long)",
            PostProcessor.parseAnthropicResponse("""{"content":[{"type":"text","text":"Hal"}],"stop_reason":"max_tokens"}""").error
        )
        assertEquals(
            "Overloaded",
            PostProcessor.parseAnthropicResponse("""{"type":"error","error":{"type":"overloaded_error","message":"Overloaded"}}""").error
        )
        assertEquals("Empty response", PostProcessor.parseAnthropicResponse("""{"content":[],"stop_reason":"end_turn"}""").error)
        // JSON null must not turn into the text "null" (Android's org.json would).
        assertEquals(
            "Hi.",
            PostProcessor.parseAnthropicResponse("""{"content":[{"type":"text","text":null},{"type":"text","text":"Hi."}],"stop_reason":null}""").text
        )
    }

    @Test
    fun rejectsTuning() {
        assertTrue(PostProcessor.rejectsTuning(400, """{"type":"error","error":{"message":"thinking.type: disabled is not supported"}}"""))
        assertTrue(PostProcessor.rejectsTuning(400, """{"type":"error","error":{"message":"effort is not supported on this model"}}"""))
        assertFalse(PostProcessor.rejectsTuning(400, """{"type":"error","error":{"message":"max_tokens too large"}}"""))
        assertFalse(PostProcessor.rejectsTuning(500, """{"type":"error","error":{"message":"thinking"}}"""))
    }

    @Test
    fun geminiRequestBody() {
        val body = JSONObject(PostProcessor.geminiRequestBody("um hello", "Clean it.", "gemini-3.5-flash-lite"))
        val systemText = body.getJSONObject("systemInstruction").getJSONArray("parts").getJSONObject(0).getString("text")
        assertEquals("${PostProcessor.TRANSCRIPT_NOTE}\n\nClean it.", systemText)
        assertTrue(systemText.contains("<transcript>"))
        val content = body.getJSONArray("contents").getJSONObject(0)
        assertEquals("user", content.getString("role"))
        assertEquals(
            "<transcript>\num hello\n</transcript>",
            content.getJSONArray("parts").getJSONObject(0).getString("text")
        )
        val config = body.getJSONObject("generationConfig")
        assertEquals(PostProcessor.GEMINI_MAX_OUTPUT_TOKENS, config.getInt("maxOutputTokens"))
        assertFalse(config.has("temperature"))
        assertEquals("MINIMAL", config.getJSONObject("thinkingConfig").getString("thinkingLevel"))

        val pro = JSONObject(PostProcessor.geminiRequestBody("x", "p", "models/gemini-3.1-pro-preview"))
        assertEquals("LOW", pro.getJSONObject("generationConfig").getJSONObject("thinkingConfig").getString("thinkingLevel"))

        val lite31 = JSONObject(PostProcessor.geminiRequestBody("x", "p", "gemini-3.1-flash-lite"))
        assertEquals("MINIMAL", lite31.getJSONObject("generationConfig").getJSONObject("thinkingConfig").getString("thinkingLevel"))

        val flash38 = JSONObject(PostProcessor.geminiRequestBody("x", "p", "gemini-3.8-flash"))
        assertEquals("LOW", flash38.getJSONObject("generationConfig").getJSONObject("thinkingConfig").getString("thinkingLevel"))

        val flash25 = JSONObject(PostProcessor.geminiRequestBody("x", "p", "gemini-2.5-flash"))
        assertEquals(0, flash25.getJSONObject("generationConfig").getJSONObject("thinkingConfig").getInt("thinkingBudget"))

        val pro25 = JSONObject(PostProcessor.geminiRequestBody("x", "p", "gemini-2.5-pro"))
        assertFalse(pro25.getJSONObject("generationConfig").has("thinkingConfig"))

        val gemma = JSONObject(PostProcessor.geminiRequestBody("x", "p", "gemma-4-31b-it"))
        assertEquals("MINIMAL", gemma.getJSONObject("generationConfig").getJSONObject("thinkingConfig").getString("thinkingLevel"))

        val other = JSONObject(PostProcessor.geminiRequestBody("x", "p", "gemini-2.0-flash"))
        assertFalse(other.getJSONObject("generationConfig").has("thinkingConfig"))

        val plain = JSONObject(PostProcessor.geminiRequestBody("x", "p", "gemini-3.5-flash-lite", tuned = false))
        assertFalse(plain.getJSONObject("generationConfig").has("thinkingConfig"))
    }

    @Test
    fun geminiThinkingLevels() {
        assertEquals(
            listOf("MINIMAL", "LOW", "MEDIUM", "HIGH"),
            PostProcessor.geminiThinkingLevels("gemini-3.1-flash-lite"),
        )
        assertEquals(
            listOf("MINIMAL", "LOW", "MEDIUM", "HIGH"),
            PostProcessor.geminiThinkingLevels("gemini-3.5-flash-lite"),
        )
        assertEquals(listOf("LOW", "MEDIUM", "HIGH"), PostProcessor.geminiThinkingLevels("gemini-3.8-flash"))
        assertEquals(listOf("MINIMAL", "HIGH"), PostProcessor.geminiThinkingLevels("gemma-4-26b-a4b-it"))
        assertEquals(listOf("MINIMAL", "HIGH"), PostProcessor.geminiThinkingLevels("gemma-4-31b-it"))
        assertEquals(emptyList<String>(), PostProcessor.geminiThinkingLevels("gemini-2.0-flash"))
        assertEquals("MINIMAL", PostProcessor.resolveGeminiThinkingLevel("gemini-3.1-flash-lite", null))
        assertEquals("LOW", PostProcessor.resolveGeminiThinkingLevel("gemini-3.8-flash", null))
        assertEquals("LOW", PostProcessor.resolveGeminiThinkingLevel("gemini-3.8-flash", "MINIMAL"))
        assertEquals("HIGH", PostProcessor.resolveGeminiThinkingLevel("gemini-3.1-flash-lite", "high"))
        assertEquals("MINIMAL", PostProcessor.resolveGeminiThinkingLevel("gemma-4-31b-it", "MEDIUM"))
        assertNull(PostProcessor.resolveGeminiThinkingLevel("custom-chat", "LOW"))
    }

    @Test
    fun geminiThinkingRequestUsesTheSetting() {
        val high = JSONObject(PostProcessor.geminiRequestBody("x", "p", "gemini-3.1-flash-lite", thinkingLevel = "HIGH"))
        assertEquals("HIGH", high.getJSONObject("generationConfig").getJSONObject("thinkingConfig").getString("thinkingLevel"))

        val rejected = JSONObject(PostProcessor.geminiRequestBody("x", "p", "gemini-3.8-flash", thinkingLevel = "MINIMAL"))
        assertEquals("LOW", rejected.getJSONObject("generationConfig").getJSONObject("thinkingConfig").getString("thinkingLevel"))

        val gemmaHigh = JSONObject(PostProcessor.geminiRequestBody("x", "p", "gemma-4-26b-a4b-it", thinkingLevel = "HIGH"))
        assertEquals("HIGH", gemmaHigh.getJSONObject("generationConfig").getJSONObject("thinkingConfig").getString("thinkingLevel"))

        val unknown = JSONObject(PostProcessor.geminiRequestBody("x", "p", "custom-chat", thinkingLevel = "LOW"))
        assertFalse(unknown.getJSONObject("generationConfig").has("thinkingConfig"))

        val typed = JSONObject(PostProcessor.geminiRequestBody("x", "p", "gemini-3.4-flash"))
        assertEquals("MINIMAL", typed.getJSONObject("generationConfig").getJSONObject("thinkingConfig").getString("thinkingLevel"))

        val typed38 = JSONObject(PostProcessor.geminiRequestBody("x", "p", "gemini-3.8-flash-preview"))
        assertEquals("LOW", typed38.getJSONObject("generationConfig").getJSONObject("thinkingConfig").getString("thinkingLevel"))
    }

    @Test
    fun parseGeminiResponse() {
        val ok = PostProcessor.parseGeminiResponse(
            """{"candidates":[{"content":{"parts":[{"text":"hmm","thought":true},{"text":"Hello, "},{"text":"world."}]},"finishReason":"STOP"}]}"""
        )
        assertEquals("Hello, world.", ok.text)
        assertNull(ok.error)

        val tagged = PostProcessor.parseGeminiResponse(
            """{"candidates":[{"content":{"parts":[{"text":"<transcript>\nHi.\n</transcript>"}]},"finishReason":"STOP"}]}"""
        )
        assertEquals("Hi.", tagged.text)

        assertNull(PostProcessor.parseGeminiResponse("""{"promptFeedback":{"blockReason":"SAFETY"}}""").text)
        assertNull(PostProcessor.parseGeminiResponse("""{"candidates":[{"finishReason":"SAFETY"}]}""").text)
        assertNull(PostProcessor.parseGeminiResponse("""{"candidates":[{"finishReason":"RECITATION"}]}""").text)
        assertEquals(
            "The cleaned text was cut off (too long)",
            PostProcessor.parseGeminiResponse("""{"candidates":[{"content":{"parts":[{"text":"Hal"}]},"finishReason":"MAX_TOKENS"}]}""").error
        )
        assertEquals(
            "API key not valid.",
            PostProcessor.parseGeminiResponse("""{"error":{"code":400,"message":"API key not valid."}}""").error
        )
        assertEquals("Empty response", PostProcessor.parseGeminiResponse("""{"candidates":[]}""").error)
        assertEquals(
            "Empty response",
            PostProcessor.parseGeminiResponse("""{"candidates":[{"content":{"parts":[{"text":"   "}]},"finishReason":"STOP"}]}""").error
        )
        // JSON null must not turn into the text "null" (Android's org.json would).
        assertEquals(
            "Hi.",
            PostProcessor.parseGeminiResponse("""{"candidates":[{"content":{"parts":[{"text":null},{"text":"Hi."}]},"finishReason":null}]}""").text
        )
        assertEquals("API error", PostProcessor.parseGeminiResponse("""{"error":{"message":null}}""").error)
        assertEquals(
            "Gemini doesn't support this language",
            PostProcessor.parseGeminiResponse("""{"candidates":[{"finishReason":"LANGUAGE"}]}""").error
        )
    }

    @Test
    fun cleanupTimeoutGrowsWithTheTranscript() {
        val anthropic = CloudTarget(CloudProvider.ANTHROPIC, "k", "claude-haiku-5-5")
        val gemini = CloudTarget(CloudProvider.GEMINI, "k", "gemini-3.5-flash-lite")
        assertEquals(8_000L, PostProcessor.callTimeoutMs(anthropic, ""))
        assertEquals(18_000L, PostProcessor.callTimeoutMs(anthropic, "x".repeat(1000)))
        assertEquals(8_000L, PostProcessor.callTimeoutMs(gemini, ""))
        assertEquals(18_000L, PostProcessor.callTimeoutMs(gemini, "x".repeat(1000)))
        assertNull(PostProcessor.callTimeoutMs(CloudTarget(CloudProvider.CUSTOM, "", "m", "https://pc/v1"), "x"))
    }
    private fun choice(message: String, finish: String = "stop") =
        """{"choices": [{"index": 0, "message": $message, "finish_reason": "$finish"}]}"""

    @Test fun `null content with a refusal is an error, never the text null`() {
        val r = PostProcessor.parseResponse(choice("""{"role": "assistant", "content": null, "refusal": "I can't help with that."}"""))
        assertNull(r.text)
        assertEquals("The model declined: I can't help with that.", r.error)
    }

    @Test fun `null content cut off by the token limit is an error`() {
        val r = PostProcessor.parseResponse(choice("""{"role": "assistant", "content": null}""", finish = "length"))
        assertNull(r.text)
        assertEquals("The cleaned text was cut off (too long)", r.error)
    }

    @Test fun `null content without a reason is an empty response`() {
        val r = PostProcessor.parseResponse(choice("""{"role": "assistant", "content": null, "refusal": null}"""))
        assertNull(r.text)
        assertEquals("Empty response", r.error)
    }

    @Test fun `content as a list of parts is joined`() {
        val r = PostProcessor.parseResponse(choice(
            """{"role": "assistant", "content": [{"type": "text", "text": "Hello "}, {"type": "text", "text": "there."}]}"""
        ))
        assertEquals("Hello there.", r.text)
        assertNull(r.error)
    }

    @Test fun `an error with a null message is still an error`() {
        val r = PostProcessor.parseResponse("""{"error": {"message": null}}""")
        assertNull(r.text)
        assertEquals("API error", r.error)
    }

    @Test fun `thinking above the lowest level gets more time and output room`() {
        val flash = CloudTarget(CloudProvider.GEMINI, "k", "gemini-3.8-flash")
        val base = PostProcessor.callTimeoutMs(flash, "hello")!!
        assertEquals(base, PostProcessor.callTimeoutMs(flash, "hello", "LOW"))
        assertEquals(base + PostProcessor.GEMINI_THINKING_EXTRA_MS, PostProcessor.callTimeoutMs(flash, "hello", "HIGH"))
        // Another provider ignores the Gemini level.
        val openai = CloudTarget(CloudProvider.OPENAI, "k", "gpt-4o-mini")
        assertEquals(PostProcessor.callTimeoutMs(openai, "hello"), PostProcessor.callTimeoutMs(openai, "hello", "HIGH"))

        fun tokens(level: String?) = JSONObject(PostProcessor.geminiRequestBody("x", "p", "gemini-3.8-flash", thinkingLevel = level))
            .getJSONObject("generationConfig").getInt("maxOutputTokens")
        assertEquals(PostProcessor.GEMINI_MAX_OUTPUT_TOKENS, tokens(null))
        assertEquals(PostProcessor.GEMINI_MAX_OUTPUT_TOKENS + PostProcessor.GEMINI_THINKING_EXTRA_TOKENS, tokens("HIGH"))
    }

    @Test fun `a retry after a rejected level sends the fallback or nothing`() {
        val low = JSONObject(PostProcessor.geminiRequestBody("x", "p", "gemini-3.9-flash", tuned = false, fallbackLevel = "LOW"))
        assertEquals("LOW", low.getJSONObject("generationConfig").getJSONObject("thinkingConfig").getString("thinkingLevel"))
        val none = JSONObject(PostProcessor.geminiRequestBody("x", "p", "gemini-3.9-flash", tuned = false))
        assertFalse(none.getJSONObject("generationConfig").has("thinkingConfig"))
    }

    @Test fun `a Gemma 4 retry after rejected MINIMAL sends HIGH, not LOW`() {
        assertEquals("HIGH", PostProcessor.geminiThinkingFallbackLevel("gemma-4-31b-it"))
        assertEquals("HIGH", PostProcessor.geminiThinkingFallbackLevel("models/gemma-4-26b-a4b-it"))
        assertEquals("LOW", PostProcessor.geminiThinkingFallbackLevel("gemini-3.1-flash-lite"))
        assertEquals("LOW", PostProcessor.geminiThinkingFallbackLevel("gemini-3.4-flash"))
        assertNull(PostProcessor.geminiThinkingFallbackLevel("gemini-3.8-flash"))
        assertNull(PostProcessor.geminiThinkingFallbackLevel("gemma-4-31b-it", "HIGH"))

        val fallback = PostProcessor.geminiThinkingFallbackLevel("gemma-4-31b-it")
        val retry = JSONObject(PostProcessor.geminiRequestBody(
            "x", "p", "gemma-4-31b-it", tuned = false, fallbackLevel = fallback,
        ))
        assertEquals("HIGH", retry.getJSONObject("generationConfig").getJSONObject("thinkingConfig").getString("thinkingLevel"))

        val rejectedLow = JSONObject(PostProcessor.geminiRequestBody(
            "x", "p", "gemma-4-31b-it", tuned = false, fallbackLevel = "LOW",
        ))
        assertFalse(rejectedLow.getJSONObject("generationConfig").has("thinkingConfig"))
    }

    @Test fun `a retry above the lowest level gets extra output tokens`() {
        fun tokens(model: String, fallback: String?) = JSONObject(
            PostProcessor.geminiRequestBody("x", "p", model, tuned = false, fallbackLevel = fallback),
        ).getJSONObject("generationConfig").getInt("maxOutputTokens")

        val extra = PostProcessor.GEMINI_MAX_OUTPUT_TOKENS + PostProcessor.GEMINI_THINKING_EXTRA_TOKENS
        assertEquals(extra, tokens("gemma-4-31b-it", "HIGH"))
        assertEquals(extra, tokens("gemini-3.1-flash-lite", "LOW"))
        assertEquals(PostProcessor.GEMINI_MAX_OUTPUT_TOKENS, tokens("gemma-4-31b-it", null))
        assertEquals(PostProcessor.GEMINI_MAX_OUTPUT_TOKENS, tokens("gemini-3.8-flash", "LOW"))

        val gemma = CloudTarget(CloudProvider.GEMINI, "k", "gemma-4-31b-it")
        val first = PostProcessor.callTimeoutMs(gemma, "hello")!!
        assertEquals(first, PostProcessor.callTimeoutMs(gemma, "hello", "MINIMAL"))
        assertEquals(
            first + first + PostProcessor.GEMINI_THINKING_EXTRA_MS,
            PostProcessor.cleanupCallTimeoutMs(gemma, "hello"),
        )
        val anthropic = CloudTarget(CloudProvider.ANTHROPIC, "k", "claude-haiku-5-5")
        assertEquals(
            PostProcessor.callTimeoutMs(anthropic, "hello")!! * 2,
            PostProcessor.cleanupCallTimeoutMs(anthropic, "hello"),
        )
    }

    @Test fun `only Gemma 4 has thinking levels`() {
        assertTrue(PostProcessor.geminiThinkingLevels("gemma-3-27b-it").isEmpty())
        val gemma3 = JSONObject(PostProcessor.geminiRequestBody("x", "p", "gemma-3-27b-it"))
        assertFalse(gemma3.getJSONObject("generationConfig").has("thinkingConfig"))
        assertEquals(listOf("MINIMAL", "HIGH"), PostProcessor.geminiThinkingLevels("models/gemma-4-31b-it"))
    }
}
