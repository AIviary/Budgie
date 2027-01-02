package io.github.oorgalorg.budgie

import org.json.JSONObject
import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter

/** Where the `lab` flavor keeps dictations ([Store.archive]); foss and play have none. Any thread. */
internal interface DictationArchive {
    /** Writes [record] as it is now; a later save of the same dictation replaces it. */
    fun save(record: DictationRecord)
    fun delete(id: String)
}

/** A row that a flavor adds to the main screen. */
internal class StoreRow(val title: Int, val subtitle: Int, val screen: Class<out SettingsScreen>)

/**
 * What one dictation heard, sent and wrote, for a [DictationArchive]. [DictationOwner] fills it in
 * from its main, worker and network threads, and only when there is an archive.
 */
internal class DictationRecord(startedAt: Instant, private val appVersion: String) {
    val id: String = ID_FORMAT.format(startedAt)
    private val started = startedAt.toString()

    /** The session it belongs to; a retry moves it on. */
    @Volatile var sessionId = 0L
    /** 16 kHz mono PCM16, before trimming and leveling. */
    @Volatile var pcm: ByteArray? = null
    /** The speech model and settings in use. */
    @Volatile var speech: Map<String, Any?> = emptyMap()
    @Volatile var source: TranscriptSource? = null
    @Volatile var transcriptRaw: String? = null
    @Volatile var transcript: String? = null
    @Volatile var transcribeMs: Long? = null
    /** The request to the cleanup or translation model, its settings and its reply. */
    @Volatile var cleanup: Map<String, Any?>? = null
    @Volatile var finalText: String? = null
    @Volatile var status: String = ""
    @Volatile var message: String? = null
    @Volatile var insertResult: InsertResult? = null

    /** Null until a field was looked at. */
    private var allowed: Boolean? = null

    /** True only once every field looked at was no password field, and the user discarded nothing. */
    val mayBeSaved: Boolean @Synchronized get() = allowed == true

    @Synchronized
    fun sawField(password: Boolean) {
        allowed = !password && allowed != false
    }

    /** For good: a field check that is still running can't allow it again. */
    @Synchronized
    fun forbid() {
        allowed = false
    }

    /** One line of `dictations.jsonl` (docs/lab.md). */
    fun toJson(): String = JSONObject().apply {
        val sound = pcm
        put("id", id)
        put("started_at", started)
        put("app_version", appVersion)
        put("status", status)
        put("message", message ?: JSONObject.NULL)
        put("audio", if (sound != null) "audio/$id.wav" else JSONObject.NULL)
        put("audio_seconds", (sound?.size ?: 0) / 2.0 / Audio.SAMPLE_RATE)
        put("speech", JSONObject.wrap(speech))
        put("transcript_source", source?.name?.lowercase() ?: JSONObject.NULL)
        put("transcript_raw", transcriptRaw ?: JSONObject.NULL)
        put("transcript", transcript ?: JSONObject.NULL)
        put("transcribe_ms", transcribeMs ?: JSONObject.NULL)
        put("cleanup", cleanup?.let(JSONObject::wrap) ?: JSONObject.NULL)
        put("final_text", finalText ?: JSONObject.NULL)
        put("insert_result", insertResult?.name?.lowercase() ?: JSONObject.NULL)
    }.toString()

    companion object {
        const val INSERTED = "inserted"
        /** Transcribed, but not typed into the field (another app in front, say). */
        const val NOT_INSERTED = "not_inserted"
        const val NO_SPEECH = "no_speech"
        const val FAILED = "failed"

        private val ID_FORMAT = DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmssSSS'Z'").withZone(ZoneOffset.UTC)
    }
}
