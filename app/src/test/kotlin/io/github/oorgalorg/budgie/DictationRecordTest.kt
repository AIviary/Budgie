package io.github.oorgalorg.budgie

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

class DictationRecordTest {
    private val record = DictationRecord(Instant.parse("2027-01-02T03:04:05.006Z"), "2.6.0")

    @Test fun `not saved before any field was looked at`() = assertFalse(record.mayBeSaved)

    @Test fun `a password field seen once forbids it for good`() {
        record.sawField(password = false)
        assertTrue(record.mayBeSaved)
        record.sawField(password = true)
        record.sawField(password = false)
        assertFalse(record.mayBeSaved)
    }

    @Test fun `a field check that ends after a discard doesn't allow it again`() {
        record.sawField(password = false)
        record.forbid()
        record.sawField(password = false)
        assertFalse(record.mayBeSaved)
    }

    @Test fun `the line has the transcript before and after the vocabulary, and the cleanup`() {
        record.pcm = ByteArray(Audio.SAMPLE_RATE * 2)
        record.transcriptRaw = "bud gee"
        record.transcript = "Budgie"
        record.source = TranscriptSource.RECOGNIZED
        record.cleanup = mapOf("model" to "m", "reply" to "Budgie.")
        record.finalText = "Budgie."
        record.insertResult = InsertResult.COMMITTED
        val line = record.toJson()
        assertFalse('\n' in line)
        val json = JSONObject(line)
        assertEquals("20270102T030405006Z", json.getString("id"))
        assertEquals("audio/20270102T030405006Z.wav", json.getString("audio"))
        assertEquals(1.0, json.getDouble("audio_seconds"), 0.0)
        assertEquals("bud gee", json.getString("transcript_raw"))
        assertEquals("Budgie", json.getString("transcript"))
        assertEquals("recognized", json.getString("transcript_source"))
        assertEquals("Budgie.", json.getJSONObject("cleanup").getString("reply"))
        assertEquals("committed", json.getString("insert_result"))
    }
}
