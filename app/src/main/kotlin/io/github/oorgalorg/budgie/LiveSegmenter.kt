package io.github.oorgalorg.budgie

import java.util.concurrent.Future

// PR 3 (docs/specs/03-live-transcription.md, "Live transcription while recording"): written from
// the description. Only the interface is left here; bodies are TODO("PR 3").

/** Cuts a local dictation into parts while it is recorded, and decodes them through [decode]. */
internal class LiveSegmenter(
    private val detector: VoiceDetector,
    private val onClosed: () -> Unit = {},
    private val decode: (FloatArray) -> Future<String?>,
) : LiveSink {
    sealed interface Result {
        data class Text(val text: String, val parts: Int) : Result
        data object NoSpeech : Result
        data object Failed : Result
    }

    val partCount: Int get() = TODO("PR 3")

    val heldSamples: Int get() = TODO("PR 3")

    override fun feed(samples: FloatArray, length: Int): Unit = TODO("PR 3")

    fun finish(): Result = TODO("PR 3")

    override fun cancel(): Unit = TODO("PR 3")

    class PartPlanner(minSamples: Int) {
        fun add(segment: IntRange): List<IntRange>? = TODO("PR 3")

        fun rest(): List<IntRange>? = TODO("PR 3")

        val isEmpty: Boolean get() = TODO("PR 3")

        val pendingEnd: Int? get() = TODO("PR 3")
    }

    companion object {
        const val MIN_PART_S: Float = 3f
        const val SILENCE_KEEP_S: Float = 2f
        const val LONE_PHRASE_PAUSE_S: Float = 5f

        fun silenceToDrop(held: Int, keep: Int = Audio.samples(SILENCE_KEEP_S)): Int = TODO("PR 3")

        fun startAfter(ranges: List<IntRange>, end: Int): List<IntRange> = TODO("PR 3")

        fun joinParts(texts: List<String>): String = TODO("PR 3")
    }
}
