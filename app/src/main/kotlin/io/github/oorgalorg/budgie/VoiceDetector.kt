package io.github.oorgalorg.budgie

import android.util.Log
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.File

/** A voice-activity detector that classifies whole windows of 16 kHz audio. */
internal interface VoiceDetector {
    /** Samples per window: 512 for Silero at 16 kHz. */
    val windowSize: Int

    /** Classify samples[offset until offset + windowSize]. Positions count samples accepted since the last reset. */
    fun acceptWindow(samples: FloatArray, offset: Int)

    /** True from the start of a speech segment until the pause that ends it has passed. */
    fun inSpeech(): Boolean

    /** End an open segment at the last accepted window, so poll() returns it. */
    fun flush()

    /** The oldest finished segment as first..last sample positions, removed; null when none. Never empty. */
    fun poll(): IntRange?

    /** Forget all state and segments; positions start at 0 again. */
    fun reset()

    /** Free native resources. Later calls to release do nothing; other calls are not allowed. */
    fun release()
}

/**
 * Silero VAD through sherpa-onnx's vendored [Vad], with the app's settings (one configuration for
 * the live parts and for trimming). Not thread-safe: [VadPool] hands it to one user at a time.
 */
internal class SileroDetector private constructor(private val vad: Vad) : VoiceDetector {
    /** The native call reads the whole array it gets, so each window is copied into this one. */
    private val window = FloatArray(SilenceTrimmer.WINDOW)
    private var released = false

    override val windowSize: Int get() = SilenceTrimmer.WINDOW

    override fun acceptWindow(samples: FloatArray, offset: Int) {
        System.arraycopy(samples, offset, window, 0, window.size)
        vad.acceptWaveform(window)
    }

    override fun inSpeech(): Boolean = vad.isSpeechDetected()

    override fun flush() = vad.flush()

    override fun poll(): IntRange? {
        while (!vad.empty()) {
            val segment = vad.front()
            vad.pop()
            val size = segment.samples.size
            // An Int holds 37 hours of 16 kHz samples.
            val start = segment.start.toInt()
            if (size > 0) return start..start + size - 1
        }
        return null
    }

    override fun reset() = vad.reset()

    override fun release() {
        if (released) return
        released = true
        vad.release()
    }

    companion object {
        private const val TAG = "Budgie"

        /** Null without a model file, or if loading fails in any way (the library included). */
        fun load(modelFile: File?): SileroDetector? {
            if (modelFile == null) return null
            return try {
                val silero = SileroVadModelConfig(
                    model = modelFile.absolutePath,
                    // A little more sensitive than the default, so quiet words aren't cut.
                    threshold = 0.4f,
                    minSilenceDuration = Audio.PAUSE_S,
                    minSpeechDuration = 0.1f,
                    windowSize = SilenceTrimmer.WINDOW,
                    // Past this much speech the native VAD gets stricter, so shorter pauses end it.
                    maxSpeechDuration = 30f,
                )
                SileroDetector(Vad(config = VadModelConfig(silero, sampleRate = Audio.SAMPLE_RATE, numThreads = 1)))
            } catch (t: Throwable) {
                Log.e(TAG, "Couldn't load the VAD", t)
                null
            }
        }
    }
}
