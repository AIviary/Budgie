package com.evilknivel.phonewhisper

import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionService
import android.speech.SpeechRecognizer
import android.util.Log
import android.widget.Toast
import com.evilknivel.phonewhisper.Prefs.micSource
import com.evilknivel.phonewhisper.Prefs.voiceInputPauseSeconds
import com.k2fsa.sherpa.onnx.Vad
import java.io.ByteArrayOutputStream
import kotlin.concurrent.thread

/**
 * Budgie as the phone's voice input (Settings → voice input / speech recognition), so Gboard's mic
 * button, and any app that asks Android for speech recognition, dictates through Budgie. Recording
 * stops when the mic is tapped again or after the pause set in Budgie
 * ([Prefs.VOICE_INPUT_PAUSE_S]); the audio then goes through the same steps as a tap on the
 * floating button ([WhisperAccessibilityService.recognize]) and the text goes back to the caller,
 * which inserts it. Needs Budgie's accessibility service, which holds the model.
 *
 * Android calls these methods on the main thread, one session at a time.
 */
class BudgieRecognitionService : RecognitionService() {

    private val handler = Handler(Looper.getMainLooper())
    private var session: Session? = null

    private inner class Session(val listener: Callback, val recorder: AudioRecord, val bufSize: Int) {
        @Volatile var recording = true
        @Volatile var cancelled = false
        val pcm = ByteArrayOutputStream()
        var recorderThread: Thread? = null
        var heardSpeech = false
        var released = false
    }

    override fun onStartListening(intent: Intent?, listener: Callback) {
        if (session != null) { listener.safeError(SpeechRecognizer.ERROR_RECOGNIZER_BUSY); return }
        val service = WhisperAccessibilityService.instance
        if (service == null) {
            Toast.makeText(this, "Turn on Budgie in Accessibility settings to use it for voice input", Toast.LENGTH_LONG).show()
            listener.safeError(SpeechRecognizer.ERROR_CLIENT)
            return
        }
        if (service.isDictating) { listener.safeError(SpeechRecognizer.ERROR_RECOGNIZER_BUSY); return }
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            Toast.makeText(this, "Grant Budgie the microphone permission", Toast.LENGTH_LONG).show()
            listener.safeError(SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS)
            return
        }

        val prefs = Prefs.of(this)
        val bufSize = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (bufSize <= 0) { listener.safeError(SpeechRecognizer.ERROR_AUDIO); return }
        val source = if (prefs.micSource() == Prefs.MIC_RAW) MediaRecorder.AudioSource.MIC
            else MediaRecorder.AudioSource.VOICE_RECOGNITION
        val recorder = try {
            // A second of buffer holds the first words while the recorder thread loads the VAD.
            AudioRecord(source, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(bufSize, SAMPLE_RATE * 2))
        } catch (e: Exception) {
            Log.w(TAG, "No recorder: ${e.message}")
            listener.safeError(SpeechRecognizer.ERROR_AUDIO); return
        }
        val started = recorder.state == AudioRecord.STATE_INITIALIZED && try {
            recorder.startRecording()
            recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING
        } catch (_: IllegalStateException) { false }
        if (!started) {
            recorder.release()
            listener.safeError(SpeechRecognizer.ERROR_AUDIO)
            return
        }

        val s = Session(listener, recorder, bufSize)
        session = s
        service.prepareForVoiceInput()
        runCatching { listener.readyForSpeech(Bundle()) }
        val pauseSeconds = prefs.voiceInputPauseSeconds()
        s.recorderThread = thread(name = "voice-input") { record(s, pauseSeconds) }
    }

    /** Recorder thread: collects audio, reports the level, and ends the session after the pause. */
    private fun record(s: Session, pauseSeconds: Int) {
        // Only needed for the pause; without a working VAD the mic tap is the only way to stop.
        val vad: Vad? = if (pauseSeconds > 0) SilenceTrimmer.createVad(SilenceTrimmer.modelFile(this), minSilence = 0.25f) else null
        if (vad == null) speechBegan(s)
        val timer = PauseTimer(if (vad != null) pauseSeconds * SAMPLE_RATE.toLong() else 0)
        val buf = ByteArray(s.bufSize)
        var lastLevelAt = 0L
        try {
            while (s.recording) {
                val n = s.recorder.read(buf, 0, buf.size)
                if (n < 0) break
                if (n == 0) continue
                s.pcm.write(buf, 0, n)
                val now = System.currentTimeMillis()
                if (now - lastLevelAt >= LEVEL_UPDATE_MS) {
                    lastLevelAt = now
                    // RecognitionService levels run from about -2 (quiet) to 10 (loud).
                    val db = LevelBarsView.levelOf(buf, n) * 12f - 2f
                    handler.post { if (session === s && s.recording) runCatching { s.listener.rmsChanged(db) } }
                }
                if (vad != null) {
                    vad.acceptWaveform(toFloats(buf, n))
                    while (!vad.empty()) vad.pop()
                    val speech = vad.isSpeechDetected()
                    if (speech) speechBegan(s)
                    if (timer.update(speech, n / 2)) {
                        handler.post { if (session === s) stop(s) }
                        break
                    }
                }
            }
        } finally {
            vad?.release()
        }
    }

    private fun speechBegan(s: Session) {
        if (s.heardSpeech) return
        s.heardSpeech = true
        handler.post { if (session === s && s.recording) runCatching { s.listener.beginningOfSpeech() } }
    }

    override fun onStopListening(listener: Callback) {
        session?.let(::stop)
    }

    /** End the recording and transcribe it; the session ends when the result is back. */
    private fun stop(s: Session) {
        if (!s.recording) return
        s.recording = false
        releaseRecorder(s)
        runCatching { s.listener.endOfSpeech() }
        val service = WhisperAccessibilityService.instance
        if (service == null) { end(s) { it.safeError(SpeechRecognizer.ERROR_CLIENT) }; return }
        service.recognize(s.pcm.toByteArray()) { result ->
            end(s) { listener ->
                when (result) {
                    is WhisperAccessibilityService.VoiceResult.Text -> runCatching {
                        listener.results(Bundle().apply {
                            putStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION, arrayListOf(result.text))
                            putFloatArray(SpeechRecognizer.CONFIDENCE_SCORES, floatArrayOf(1f))
                        })
                    }
                    WhisperAccessibilityService.VoiceResult.NoSpeech -> listener.safeError(SpeechRecognizer.ERROR_NO_MATCH)
                    WhisperAccessibilityService.VoiceResult.Failed -> listener.safeError(SpeechRecognizer.ERROR_SERVER)
                }
            }
        }
    }

    /** Report to the caller unless the session was cancelled meanwhile. */
    private fun end(s: Session, report: (Callback) -> Unit) {
        if (session === s) session = null
        if (!s.cancelled) report(s.listener)
    }

    override fun onCancel(listener: Callback) {
        val s = session ?: return
        session = null
        s.cancelled = true
        s.recording = false
        releaseRecorder(s)
    }

    override fun onDestroy() {
        session?.let { onCancel(it.listener) }
        super.onDestroy()
    }

    private fun releaseRecorder(s: Session) {
        if (s.released) return
        s.released = true
        try { s.recorder.stop() } catch (_: IllegalStateException) {}
        s.recorderThread?.takeIf { it !== Thread.currentThread() }?.join(1000)
        s.recorder.release()
    }

    private fun toFloats(pcm: ByteArray, count: Int): FloatArray {
        val samples = FloatArray(count / 2)
        for (i in samples.indices) {
            val lo = pcm[i * 2].toInt() and 0xFF
            val hi = pcm[i * 2 + 1].toInt()
            samples[i] = ((hi shl 8) or lo).toShort().toFloat() / 32768f
        }
        return samples
    }

    private fun Callback.safeError(code: Int) {
        runCatching { error(code) }
    }

    private companion object {
        const val TAG = "BudgieVoiceInput"
        const val SAMPLE_RATE = 16000
        const val LEVEL_UPDATE_MS = 50L
    }
}
