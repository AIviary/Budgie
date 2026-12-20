package io.github.oorgalorg.budgie

import org.junit.Assert.*
import org.junit.Test

class TranscriberClientTest {

    @Test fun `parses success response`() {
        val r = TranscriberClient.parseResponse("""{"text": "Hello world"}""")
        assertEquals("Hello world", r.text)
        assertNull(r.error)
    }

    @Test fun `parses error response`() {
        val r = TranscriberClient.parseResponse("""{"error":{"message":"Invalid key","type":"auth"}}""")
        assertNull(r.text)
        assertEquals("Invalid key", r.error)
    }

    @Test fun `handles unknown format`() {
        val r = TranscriberClient.parseResponse("""{"foo":"bar"}""")
        assertNull(r.text)
        assertNotNull(r.error)
    }

    @Test fun `handles malformed json`() {
        val r = TranscriberClient.parseResponse("not json")
        assertNull(r.text)
        assertNotNull(r.error)
    }

    @Test fun `http error without json body reports the status`() {
        val r = TranscriberClient.parseResponse(504, "<html>Gateway Timeout</html>")
        assertNull(r.text)
        assertEquals("HTTP 504", r.error)
    }

    @Test fun `http error with api message reports the message`() {
        val r = TranscriberClient.parseResponse(400, """{"error":{"message":"Audio file is too short"}}""")
        assertEquals("Audio file is too short", r.error)
    }

    @Test fun `a null text means nothing was recognized`() {
        val r = TranscriberClient.parseResponse("""{"text": null}""")
        assertNull(r.text)
        assertNull(r.error)
    }

    @Test fun `the call deadline grows with the upload`() {
        assertEquals(90_000L, TranscriberClient.callTimeoutMs(0))
        assertEquals(90_000L + 20_000L, TranscriberClient.callTimeoutMs(1_000_000))
    }

    @Test fun `the deadline follows what is uploaded, base64 included`() {
        val pcm = ByteArray(3_000_000)
        val wav = WavWriter.requestBody(pcm)
        val base64 = TranscriberClient.openRouterBody(pcm, "openai/whisper-large-v3")
        assertEquals(TranscriberClient.callTimeoutMs(wav.contentLength()), TranscriberClient.callTimeoutFor(wav, pcm.size))
        assertEquals(TranscriberClient.callTimeoutMs(base64.contentLength()), TranscriberClient.callTimeoutFor(base64, pcm.size))
        // Base64 is a third larger, and so is its upload allowance.
        val wavExtra = TranscriberClient.callTimeoutFor(wav, pcm.size) - 90_000L
        val base64Extra = TranscriberClient.callTimeoutFor(base64, pcm.size) - 90_000L
        assertEquals(wavExtra * 4 / 3.0, base64Extra.toDouble(), 5.0)
        // The watchdog's figure is not shorter than either request's deadline (but for the JSON around the audio).
        val watchdog = TranscriberClient.callTimeoutForPcm(pcm.size)
        assertTrue(watchdog >= TranscriberClient.callTimeoutFor(wav, pcm.size))
        assertTrue(watchdog + 10 >= TranscriberClient.callTimeoutFor(base64, pcm.size))
        // Without a body the recording's size stands in.
        assertEquals(watchdog, TranscriberClient.callTimeoutFor(null, pcm.size))
    }

    @Test fun `a buffered base64 body has exactly its content length`() {
        // Sizes around the encoder's buffer, with 0, 1 and 2 bytes left for the last base64 group.
        for (size in listOf(0, 1, 2, 3, 32 * 1024 - 44, 32 * 1024, 100_000, 100_001, 100_002)) {
            val pcm = ByteArray(size) { (it * 31).toByte() }
            val body = TranscriberClient.openRouterBody(pcm, "m", "de")
            val buffer = okio.Buffer().also { body.writeTo(it) }
            assertEquals("size $size", body.contentLength(), buffer.size)
            val json = org.json.JSONObject(buffer.readUtf8())
            val audio = java.util.Base64.getDecoder().decode(json.getJSONObject("input_audio").getString("data"))
            assertArrayEquals("size $size", WavWriter.header(size) + pcm, audio)
            assertEquals("wav", json.getJSONObject("input_audio").getString("format"))
            assertEquals("de", json.getString("language"))
        }
    }

    @Test fun `cloud requests carry the language only when one is set`() {
        fun json(language: String) = org.json.JSONObject(
            okio.Buffer().also { TranscriberClient.openRouterBody(ByteArray(4), "m", language).writeTo(it) }.readUtf8()
        )
        assertEquals("de", json("de").getString("language"))
        assertFalse(json("").has("language"))
    }
}
