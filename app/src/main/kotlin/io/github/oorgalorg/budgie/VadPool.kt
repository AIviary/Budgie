package io.github.oorgalorg.budgie

// PR 3 (docs/specs/03-live-transcription.md, "The voice detector and the pool"): written from the
// description. Only the interface is left here; bodies are TODO("PR 3").

/** The one voice detector kept between dictations, shared by the live path and trimming. */
internal class VadPool(private val load: () -> VoiceDetector?) {
    val loaded: Boolean get() = TODO("PR 3")

    fun checkout(): VoiceDetector? = TODO("PR 3")

    fun giveBack(detector: VoiceDetector): Unit = TODO("PR 3")

    fun release(): Unit = TODO("PR 3")

    fun close(): Unit = TODO("PR 3")

    fun retryLoad(): Unit = TODO("PR 3")
}
