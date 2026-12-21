package io.github.oorgalorg.budgie

/**
 * A scripted [VoiceDetector] for the JVM tests (docs/specs/03-live-transcription.md, "A scripted
 * fake detector"). Positions are samples accepted since the last [reset]. Scripts survive a reset;
 * a segment, once polled, is gone.
 */
internal class FakeDetector(override val windowSize: Int = 512) : VoiceDetector {
    /** One accepted window: its offset into the caller's array and the value of its first sample. */
    data class Window(val offset: Int, val first: Float)

    val windows = mutableListOf<Window>()
    /** "reset", "window", "flush", "release", in call order. */
    val events = mutableListOf<String>()
    var accepted = 0
        private set
    var resets = 0
        private set
    var releases = 0
        private set
    var flushes = 0
        private set

    var throwOnAccept: Throwable? = null
    var throwOnFlush: Throwable? = null
    var throwOnReset: Throwable? = null

    /** Whether speech is going on, given the samples accepted so far. */
    var speech: (Int) -> Boolean = { false }

    private class Scripted(val availableAt: Int, val range: IntRange)
    private val scripted = mutableListOf<Scripted>()
    private val onFlush = mutableListOf<IntRange>()
    private var flushed = false

    /** [range] is reported once at least [availableAt] samples were accepted. */
    fun segment(range: IntRange, availableAt: Int) {
        scripted += Scripted(availableAt, range)
    }

    /** [range] is reported once [flush] was called. */
    fun segmentOnFlush(range: IntRange) {
        onFlush += range
    }

    /**
     * Like the real detector: speech from [range]'s first sample until [pause] samples after its
     * last one, and the segment reported once that pause was accepted.
     */
    fun speechSegment(range: IntRange, pause: Int = Audio.samples(Audio.PAUSE_S)) {
        val reportedAt = range.last + 1 + pause
        segment(range, reportedAt)
        val before = speech
        speech = { n -> n in range.first until reportedAt || before(n) }
    }

    override fun acceptWindow(samples: FloatArray, offset: Int) {
        throwOnAccept?.let { throw it }
        require(offset >= 0 && offset + windowSize <= samples.size) {
            "window at $offset does not fit an array of ${samples.size}"
        }
        windows += Window(offset, samples[offset])
        events += "window"
        accepted += windowSize
    }

    override fun inSpeech(): Boolean = speech(accepted)

    override fun flush() {
        flushes++
        events += "flush"
        throwOnFlush?.let { throw it }
        flushed = true
    }

    override fun poll(): IntRange? {
        val ready = scripted.firstOrNull { it.availableAt <= accepted }
        if (ready != null) {
            scripted.remove(ready)
            return ready.range
        }
        if (flushed && onFlush.isNotEmpty()) return onFlush.removeAt(0)
        return null
    }

    override fun reset() {
        resets++
        events += "reset"
        throwOnReset?.let { throw it }
        accepted = 0
        flushed = false
    }

    override fun release() {
        releases++
        events += "release"
    }
}
