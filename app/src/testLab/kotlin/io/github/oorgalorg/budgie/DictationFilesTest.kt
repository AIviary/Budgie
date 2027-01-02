package io.github.oorgalorg.budgie

import org.json.JSONObject
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.time.Instant
import java.util.zip.ZipInputStream

class DictationFilesTest {
    @get:Rule val folder = TemporaryFolder()

    private val dir get() = File(folder.root, "dictations")
    private val files by lazy { DictationFiles(dir) }
    private val pcm = byteArrayOf(1, 2, 3, 4)

    private fun export(): Map<String, ByteArray> {
        val bytes = ByteArrayOutputStream().also(files::export).toByteArray()
        return ZipInputStream(bytes.inputStream()).use { zip ->
            generateSequence { zip.nextEntry }.associate { it.name to zip.readBytes() }
        }
    }

    @Test fun `an export holds one line per dictation, oldest first, and the audio each names`() {
        val newer = record("2027-01-02T10:00:01Z").apply { transcript = "two\nlines"; pcm = this@DictationFilesTest.pcm }
        val older = record("2027-01-02T10:00:00Z").apply { transcript = "first" }
        for (r in listOf(newer, older)) files.save(r.id, r.toJson(), r.pcm)

        val zip = export()
        val lines = zip.getValue("dictations.jsonl").decodeToString().trimEnd('\n').split('\n').map(::JSONObject)
        assertEquals(listOf("first", "two\nlines"), lines.map { it.getString("transcript") })
        assertTrue(lines[0].isNull("audio"))
        assertArrayEquals(WavWriter.header(pcm.size) + pcm, zip.getValue(lines[1].getString("audio")))
        assertEquals(2, zip.size)
    }

    @Test fun `a retry replaces the text and keeps the audio`() {
        files.save("a", """{"status":"failed"}""", pcm)
        files.save("a", """{"status":"inserted"}""", null)
        assertEquals("""{"status":"inserted"}""" + "\n", export().getValue("dictations.jsonl").decodeToString())
        assertTrue("audio/a.wav" in export())
        assertEquals(1, files.summary().count)
    }

    @Test fun `delete takes one dictation, clear takes all`() {
        for (id in listOf("a", "b", "c")) files.save(id, "{}", pcm)
        files.delete("a")
        files.delete("never saved")
        assertEquals(2, files.summary().count)
        assertFalse(File(dir, "a.wav").exists())
        files.clear()
        assertEquals(DictationFiles.Summary(0, 0), files.summary())
    }

    @Test fun `a failed save leaves no half file`() {
        dir.mkdirs()
        // A folder in the way of the JSON file.
        File(dir, "a.json/x").mkdirs()
        assertThrows(IOException::class.java) { files.save("a", "{}", null) }
        assertFalse(File(dir, "a.json.part").exists())
    }

    private fun record(at: String) = DictationRecord(Instant.parse(at), "test")
}
