package io.github.oorgalorg.budgie

import java.io.File

// PR 3 (docs/specs/03-live-transcription.md, "The voice detector and the pool"): written from the
// description. Only the interface is left here; bodies are TODO("PR 3").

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

/** Silero VAD through sherpa-onnx's vendored [com.k2fsa.sherpa.onnx.Vad], with the app's settings. */
internal class SileroDetector private constructor() : VoiceDetector {
    override val windowSize: Int get() = TODO("PR 3")

    override fun acceptWindow(samples: FloatArray, offset: Int): Unit = TODO("PR 3")

    override fun inSpeech(): Boolean = TODO("PR 3")

    override fun flush(): Unit = TODO("PR 3")

    override fun poll(): IntRange? = TODO("PR 3")

    override fun reset(): Unit = TODO("PR 3")

    override fun release(): Unit = TODO("PR 3")

    companion object {
        fun load(modelFile: File?): SileroDetector? = TODO("PR 3")
    }
}
