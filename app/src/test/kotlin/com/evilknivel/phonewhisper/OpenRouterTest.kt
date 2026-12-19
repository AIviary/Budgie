package com.evilknivel.phonewhisper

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
}
