package io.github.oorgalorg.budgie

// PR 3 (docs/specs/03-live-transcription.md, "The live feed" and "The reader thread"): written from
// the description. Only the interface is left here; bodies are TODO("PR 3").

/** What the live feed hands the recording to: [LiveSegmenter] in the app, a fake in the tests. */
internal interface LiveSink {
    fun feed(samples: FloatArray, length: Int = samples.size)
    fun cancel()
}

/** The capture buffer of one recording and its live-segmenter thread. No Android types. */
internal class LiveCapture<S : LiveSink>(
    private val initialBytes: Int = Audio.SAMPLE_RATE * 2 * 60,
    private val joinTimeoutMs: Long = 2000,
    private val sliceSamples: Int = Audio.SAMPLE_RATE,
) {
    fun append(buf: ByteArray, count: Int): Unit = TODO("PR 3")

    fun startLive(create: () -> S?): Unit = TODO("PR 3")

    fun takeSegmenter(): S? = TODO("PR 3")

    fun cancelLive(): Unit = TODO("PR 3")

    fun snapshot(): ByteArray = TODO("PR 3")

    fun drop(): Unit = TODO("PR 3")

    fun joinLive(timeoutMs: Long): Boolean = TODO("PR 3")
}

/** Keeps the recorder's reads aligned to whole 16-bit samples (§5.8). */
internal class SampleAligner {
    val readOffset: Int get() = TODO("PR 3")

    fun received(n: Int): Int = TODO("PR 3")

    fun carry(buf: ByteArray): Unit = TODO("PR 3")
}
