package io.github.oorgalorg.budgie

import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.util.Base64

class GeminiTranscribeTest {

    @Test fun `inline body carries wav audio and verbatim transcription`() {
        for (size in listOf(0, 1, 2, 3, 32 * 1024 - 44, 32 * 1024, 10_000)) {
            val pcm = ByteArray(size) { (it * 13).toByte() }
            val body = GeminiTranscribe.inlineBody(pcm, "models/gemini-transcribe-1", "de")
            val buffer = okio.Buffer().also { body.writeTo(it) }
            assertEquals("size $size", body.contentLength(), buffer.size)
            assertEquals(body.contentLength(), GeminiTranscribe.inlineRequestBytes(size, "models/gemini-transcribe-1", "de"))
            val json = JSONObject(buffer.readUtf8())
            assertEquals("gemini-transcribe-1", json.getString("model"))
            assertFalse(json.getBoolean("store"))
            val audio = json.getJSONArray("input").getJSONObject(0)
            assertEquals("audio", audio.getString("type"))
            assertEquals("audio/wav", audio.getString("mime_type"))
            assertArrayEquals(WavWriter.header(size) + pcm, Base64.getDecoder().decode(audio.getString("data")))
            val config = json.getJSONObject("generation_config").getJSONObject("transcription_config")
            assertEquals("verbatim", config.getString("mode"))
            assertEquals("de", config.getJSONArray("language_codes").getString(0))
        }
    }

    @Test fun `language codes are omitted when the language is detect`() {
        val json = JSONObject(
            okio.Buffer().also { GeminiTranscribe.inlineBody(ByteArray(4), GeminiTranscribe.DEFAULT_MODEL, "").writeTo(it) }
                .readUtf8()
        )
        val config = json.getJSONObject("generation_config").getJSONObject("transcription_config")
        assertFalse(config.has("language_codes"))
    }

    @Test fun `uri body names the uploaded file`() {
        val json = JSONObject(GeminiTranscribe.uriBody(GeminiTranscribe.DEFAULT_MODEL, "en", "https://example/files/abc"))
        val audio = json.getJSONArray("input").getJSONObject(0)
        assertEquals("https://example/files/abc", audio.getString("uri"))
        assertFalse(audio.has("data"))
        assertEquals("en", json.getJSONObject("generation_config").getJSONObject("transcription_config")
            .getJSONArray("language_codes").getString(0))
    }

    @Test fun `a short recording stays inline and a long one needs an upload`() {
        assertFalse(GeminiTranscribe.needsUpload(16_000, GeminiTranscribe.DEFAULT_MODEL, ""))
        // The default 10-minute recording is past the 20 MB inline request limit.
        val longPcm = 10 * 60 * Audio.SAMPLE_RATE * 2
        assertTrue(GeminiTranscribe.needsUpload(longPcm, GeminiTranscribe.DEFAULT_MODEL, ""))
    }

    @Test fun `parses an Interactions transcript from output_text or steps`() {
        val fromField = GeminiTranscribe.parseInteraction("""{"status":"completed","output_text":"Hello world"}""")
        assertEquals("Hello world", fromField.text)
        assertNull(fromField.error)
        val fromSteps = GeminiTranscribe.parseInteraction(
            """{"status":"completed","steps":[{"type":"model_output","content":[{"type":"text","text":"Hallo "},{"type":"text","text":"Welt"}]}]}"""
        )
        assertEquals("Hallo Welt", fromSteps.text)
        val empty = GeminiTranscribe.parseInteraction("""{"status":"completed","steps":[]}""")
        assertNull(empty.text)
        assertNull(empty.error)
    }

    @Test fun `parses Interactions errors and cut-off transcripts`() {
        assertEquals("API key not valid.", GeminiTranscribe.parseResponse(400, """{"error":{"message":"API key not valid."}}""").error)
        assertEquals("HTTP 502", GeminiTranscribe.parseResponse(502, "<html>Bad gateway</html>").error)
        assertEquals(
            "The transcript was cut off (too long)",
            GeminiTranscribe.parseInteraction("""{"status":"incomplete"}""").error,
        )
        assertEquals(
            "quota exceeded",
            GeminiTranscribe.parseInteraction("""{"status":"failed","error":{"message":"quota exceeded"}}""").error,
        )
        assertEquals("model not loaded", GeminiTranscribe.parseInteraction("""{"error":"model not loaded"}""").error)
        assertEquals("API error", GeminiTranscribe.parseInteraction("""{"error":{"message":null}}""").error)
        assertEquals(TranscriberClient.Result(null, UNEXPECTED_RESPONSE), GeminiTranscribe.parseInteraction("not json"))
    }

    @Test fun `reads an uploaded file name, uri and state`() {
        val file = GeminiTranscribe.parseUploadedFile(
            """{"file":{"name":"files/abc","uri":"https://generativelanguage.googleapis.com/v1beta/files/abc","state":"ACTIVE"}}"""
        )
        assertEquals("files/abc", file?.name)
        assertEquals("https://generativelanguage.googleapis.com/v1beta/files/abc", file?.uri)
        assertEquals("ACTIVE", file?.state)
        val nested = GeminiTranscribe.parseUploadedFile(
            """{"name":"files/xyz","uri":"https://example/files/xyz","state":{"name":"PROCESSING"}}"""
        )
        assertEquals("PROCESSING", nested?.state)
        assertNull(GeminiTranscribe.parseUploadedFile("""{"file":{}}"""))
    }

    @Test fun `the recording is uploaded only to an https address of googleapis`() {
        assertTrue(GeminiTranscribe.isGoogleUploadUrl("https://generativelanguage.googleapis.com/upload/v1beta/files?upload_id=1"))
        assertTrue(GeminiTranscribe.isGoogleUploadUrl("https://googleapis.com/upload"))
        assertFalse(GeminiTranscribe.isGoogleUploadUrl("http://generativelanguage.googleapis.com/upload"))
        assertFalse(GeminiTranscribe.isGoogleUploadUrl("https://evilgoogleapis.com/upload"))
        assertFalse(GeminiTranscribe.isGoogleUploadUrl("https://googleapis.com.example.org/upload"))
        assertFalse(GeminiTranscribe.isGoogleUploadUrl("not a url"))
    }
}
