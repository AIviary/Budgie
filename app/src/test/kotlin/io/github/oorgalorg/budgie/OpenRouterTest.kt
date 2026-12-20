package io.github.oorgalorg.budgie

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class OpenRouterTest {

    @Test fun `filters models by output modality and sorts them`() {
        val json = """
        {"data": [
            {"id": "openai/whisper-1", "architecture": {"output_modalities": ["transcription"]}},
            {"id": "openai/gpt-4o-mini", "architecture": {"output_modalities": ["text"]}},
            {"id": "google/chirp-3", "architecture": {"output_modalities": ["transcription"]}}
        ]}
        """
        assertEquals(listOf("google/chirp-3", "openai/whisper-1"), OpenRouter.parseModels(json, "transcription"))
        assertEquals(listOf("openai/gpt-4o-mini"), OpenRouter.parseModels(json, "text"))
    }

    @Test fun `keeps models without architecture info`() {
        val json = """{"data": [{"id": "b/model"}, {"id": "a/model"}]}"""
        assertEquals(listOf("a/model", "b/model"), OpenRouter.parseModels(json, "text"))
    }

    @Test fun `a JSON null id or modality is never the text null`() {
        val json = """
        {"data": [
            {"id": null, "architecture": {"output_modalities": ["text"]}},
            {"id": "a/model", "architecture": {"output_modalities": [null]}},
            {"id": "b/model", "architecture": {"output_modalities": [null, "text"]}},
            {"id": 7}
        ]}
        """
        assertEquals(listOf("b/model"), OpenRouter.parseModels(json, "text"))
        assertEquals(emptyList<String>(), OpenRouter.parseModels(json, "null"))
        val ids = """{"data": [{"id": null}, {"id": "whisper-1"}, {}, {"id": "gpt-4o-mini"}]}"""
        assertEquals(listOf("gpt-4o-mini", "whisper-1"), OpenAiModels.parseIds(ids))
        assertEquals(listOf("whisper-1"), OpenAiModels.parseModels(ids, CloudTask.TRANSCRIPTION))
        assertEquals(listOf("gpt-4o-mini"), OpenAiModels.parseModels(ids, CloudTask.POST_PROCESSING))
    }

    @Test fun `diarize models are not offered for transcription`() {
        val json = """{"data": [{"id": "gpt-4o-transcribe"}, {"id": "gpt-4o-transcribe-diarize"},
            {"id": "gpt-4o-mini-transcribe"}, {"id": "whisper-1"}, {"id": "o4-mini"}, {"id": "omni-moderation-latest"}]}"""
        assertEquals(
            listOf("gpt-4o-mini-transcribe", "gpt-4o-transcribe", "whisper-1"),
            OpenAiModels.parseModels(json, CloudTask.TRANSCRIPTION),
        )
        assertEquals(listOf("o4-mini"), OpenAiModels.parseModels(json, CloudTask.POST_PROCESSING))
    }

    @Test fun `transcription body carries model and raw base64 wav`() {
        // Sizes that leave 0, 1 and 2 bytes for the last base64 group.
        for (size in listOf(4, 5, 6, 10_000)) {
            val pcm = ByteArray(size) { (it * 7).toByte() }
            val request = TranscriberClient.openRouterBody(pcm, "openai/\"whisper\"")
            val text = okio.Buffer().also { request.writeTo(it) }.readUtf8()
            assertEquals("declared length, $size bytes", request.contentLength(), text.toByteArray().size.toLong())
            val body = JSONObject(text)

            assertEquals("openai/\"whisper\"", body.getString("model"))
            val audio = body.getJSONObject("input_audio")
            assertEquals("wav", audio.getString("format"))
            assertArrayEquals(WavWriter.encode(pcm), Base64.getDecoder().decode(audio.getString("data")))
        }
    }

    @Test fun `transcription response parses with the shared parser`() {
        val r = TranscriberClient.parseResponse(
            """{"text": "Hallo Welt", "usage": {"seconds": 2, "cost": 0.0001}}"""
        )
        assertEquals("Hallo Welt", r.text)
        assertNull(r.error)
    }

    @Test fun `OpenAI model list is filtered by task`() {
        val json = JSONObject().put("data", org.json.JSONArray(listOf(
            "gpt-4o-mini", "gpt-4o-mini-transcribe", "whisper-1", "gpt-4o-mini-tts", "o4-mini",
            "text-embedding-3-small", "gpt-4o-realtime-preview", "dall-e-3", "gpt-4.1-nano",
        ).map { JSONObject().put("id", it) })).toString()

        assertEquals(listOf("gpt-4o-mini-transcribe", "whisper-1"), OpenAiModels.parseModels(json, CloudTask.TRANSCRIPTION))
        assertEquals(listOf("gpt-4.1-nano", "gpt-4o-mini", "o4-mini"), OpenAiModels.parseModels(json, CloudTask.POST_PROCESSING))
    }

    @Test fun `custom model list is not filtered`() {
        val json = """{"data":[{"id":"whisper-large-v3-turbo"},{"id":"llama-3.3-70b-versatile"}]}"""
        assertEquals(listOf("llama-3.3-70b-versatile", "whisper-large-v3-turbo"), OpenAiModels.parseIds(json))
    }
}
