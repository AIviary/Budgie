package com.evilknivel.phonewhisper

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
    }

    @Test
    fun rejectsTuning() {
        assertTrue(PostProcessor.rejectsTuning(400, """{"type":"error","error":{"message":"thinking.type: disabled is not supported"}}"""))
        assertTrue(PostProcessor.rejectsTuning(400, """{"type":"error","error":{"message":"effort is not supported on this model"}}"""))
        assertFalse(PostProcessor.rejectsTuning(400, """{"type":"error","error":{"message":"max_tokens too large"}}"""))
        assertFalse(PostProcessor.rejectsTuning(500, """{"type":"error","error":{"message":"thinking"}}"""))
    }

    @Test
    fun cleanupTimeoutGrowsWithTheTranscript() {
        val anthropic = CloudTarget(CloudProvider.ANTHROPIC, "k", "claude-haiku-5-5")
        assertEquals(8_000L, PostProcessor.callTimeoutMs(anthropic, ""))
        assertEquals(18_000L, PostProcessor.callTimeoutMs(anthropic, "x".repeat(1000)))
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
}
