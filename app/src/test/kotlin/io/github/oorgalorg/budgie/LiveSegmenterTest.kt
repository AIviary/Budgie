package io.github.oorgalorg.budgie

import org.junit.Assert.*
import org.junit.Test
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException

/**
 * The live segmenter, from docs/specs/03-live-transcription.md ("Live transcription while
 * recording" and "Tests (JVM)"). Sample i of a test recording holds the value i + 1, so a part
 * shows exactly which samples went into it; the gaps between joined ranges are 0.
 */
internal class LiveSegmenterTest {

    private companion object {
        const val CHUNK = 1600
        val PAD = Audio.samples(Audio.PAD_S)
        val GAP = Audio.samples(Audio.GAP_S)
        val KEEP = Audio.samples(LiveSegmenter.SILENCE_KEEP_S)
        val LONE = Audio.samples(LiveSegmenter.LONE_PHRASE_PAUSE_S)
    }

    /** The samples [range] of a test recording. */
    private fun enc(range: IntRange) = FloatArray(range.last - range.first + 1) { (range.first + it + 1).toFloat() }

    private fun cat(vararg pieces: FloatArray): FloatArray = pieces.reduce { a, b -> a + b }

    /** Hands out futures from [reply] and keeps a copy of every part it was given. */
    private class Decoder(
        private val reply: (Int) -> Future<String?> = { CompletableFuture.completedFuture("part ${it + 1}") },
    ) : (FloatArray) -> Future<String?> {
        val parts = mutableListOf<FloatArray>()
        override fun invoke(part: FloatArray): Future<String?> {
            parts += part.copyOf()
            return reply(parts.size - 1)
        }
    }

    /** A part that is running and ignores a cancel: its result never comes. */
    private class StuckFuture : Future<String?> {
        private val never = CountDownLatch(1)
        override fun cancel(mayInterruptIfRunning: Boolean) = false
        override fun isCancelled() = false
        override fun isDone() = false
        override fun get(): String? { never.await(); return null }
        override fun get(timeout: Long, unit: TimeUnit): String? {
            never.await(timeout, unit)
            throw TimeoutException()
        }
    }

    /**
     * Feeds the test recording from [from] until [until] in chunks of [chunk], always from the
     * same array, as the capture does. [after] gets the number of samples fed so far.
     */
    private fun LiveSegmenter.feedRange(from: Int, until: Int, chunk: Int = CHUNK, after: (Int) -> Unit = {}) {
        val buf = FloatArray(chunk)
        var pos = from
        while (pos < until) {
            val n = minOf(chunk, until - pos)
            for (k in 0 until n) buf[k] = (pos + k + 1).toFloat()
            feed(buf, n)
            pos += n
            after(pos)
        }
    }

    /** [block] on another thread, with a deadline, so a segmenter that waits fails the test instead of hanging it. */
    private fun <T> within(seconds: Long, block: () -> T): T {
        val executor = Executors.newSingleThreadExecutor()
        try {
            return executor.submit<T> { block() }.get(seconds, TimeUnit.SECONDS)
        } finally {
            executor.shutdownNow()
        }
    }

    // --- Feeding: whole windows only ---

    @Test fun `the detector gets whole windows in order, whatever the chunk size`() {
        val total = 10_000
        for (chunk in listOf(1, 100, 511, 1000, 1600)) {
            val detector = FakeDetector()
            val segmenter = LiveSegmenter(detector, decode = Decoder())
            segmenter.feedRange(0, total, chunk)
            assertEquals("chunk $chunk", total / 512, detector.windows.size)
            detector.windows.forEachIndexed { k, window ->
                assertEquals("chunk $chunk, window $k", (k * 512 + 1).toFloat(), window.first, 0f)
            }
            assertEquals(LiveSegmenter.Result.NoSpeech, segmenter.finish())
            assertEquals("chunk $chunk: finish gives no partial window", total / 512, detector.windows.size)
            assertEquals("chunk $chunk", 1, detector.flushes)
        }
    }

    // --- Parts ---

    @Test fun `a long segment becomes one part of exactly its padded speech, while recording`() {
        val detector = FakeDetector()
        detector.speechSegment(16_000..71_999) // 3.5 s
        val decoder = Decoder()
        val segmenter = LiveSegmenter(detector, decode = decoder)
        segmenter.feedRange(0, 96_000)
        assertEquals("decoded before the stop", 1, decoder.parts.size)
        assertEquals(1, segmenter.partCount)
        assertArrayEquals(enc(16_000 - PAD..71_999 + PAD), decoder.parts[0], 0f)
        assertEquals(LiveSegmenter.Result.Text("part 1", 1), segmenter.finish())
        assertEquals(1, decoder.parts.size)
    }

    @Test fun `two segments a second apart within a 3 s span become one part with a gap between them`() {
        val detector = FakeDetector()
        detector.speechSegment(16_000..23_999) // 0.5 s, held for more
        detector.speechSegment(40_000..63_999) // 1.5 s; the span is 3 s
        val decoder = Decoder()
        val segmenter = LiveSegmenter(detector, decode = decoder)
        segmenter.feedRange(0, 90_000)
        assertEquals(1, decoder.parts.size)
        // The 1 s pause is longer than the padding on both sides, so the ranges stay apart.
        val expected = cat(enc(16_000 - PAD..23_999 + PAD), FloatArray(GAP), enc(40_000 - PAD..63_999 + PAD))
        assertArrayEquals(expected, decoder.parts[0], 0f)
    }

    @Test fun `parts never share a sample`() {
        val detector = FakeDetector()
        // The second segment starts close enough that its padding reaches into the first part.
        detector.speechSegment(16_000..63_999, pause = 6_000)
        detector.speechSegment(72_000..119_999)
        val decoder = Decoder()
        val segmenter = LiveSegmenter(detector, decode = decoder)
        segmenter.feedRange(0, 140_000)
        assertEquals(2, decoder.parts.size)
        assertArrayEquals(enc(16_000 - PAD..63_999 + PAD), decoder.parts[0], 0f)
        assertArrayEquals("starts after the first part's last sample",
            enc(63_999 + PAD + 1..119_999 + PAD), decoder.parts[1], 0f)
        val first = decoder.parts[0].filter { it != 0f }.toSet()
        assertTrue(decoder.parts[1].none { it != 0f && it in first })
    }

    // --- PartPlanner ---

    @Test fun `the planner holds short segments and lets them go together`() {
        val waiting = LiveSegmenter.PartPlanner(minSamples = 32_000)
        assertNull(waiting.add(0..9_999))
        assertNull("29,999 samples are not enough", waiting.add(20_000..29_999))
        assertFalse(waiting.isEmpty)
        assertEquals(listOf(0..9_999, 20_000..29_999, 40_000..41_999), waiting.add(40_000..41_999))
        assertTrue(waiting.isEmpty)
        assertNull(waiting.rest())
    }

    @Test fun `the planner lets a segment that spans enough go alone`() {
        val waiting = LiveSegmenter.PartPlanner(minSamples = 32_000)
        assertEquals(listOf(5_000..36_999), waiting.add(5_000..36_999))
        // The span counts both ends: one sample short waits.
        assertNull(LiveSegmenter.PartPlanner(minSamples = 1_000).add(0..998))
        assertEquals(listOf(0..999), LiveSegmenter.PartPlanner(minSamples = 1_000).add(0..999))
    }

    @Test fun `the planner hands over what it holds at the stop`() {
        val waiting = LiveSegmenter.PartPlanner(minSamples = 32_000)
        assertNull(waiting.add(3_000..3_999))
        assertEquals(listOf(3_000..3_999), waiting.rest())
        assertTrue(waiting.isEmpty)
        assertNull(waiting.rest())
    }

    @Test fun `the planner ignores an empty segment`() {
        val waiting = LiveSegmenter.PartPlanner(minSamples = 10)
        assertNull(waiting.add(IntRange.EMPTY))
        assertNull(waiting.add(50 until 50))
        assertTrue(waiting.isEmpty)
        assertNull(waiting.rest())
    }

    @Test fun `the planner reports the last sample it holds`() {
        val waiting = LiveSegmenter.PartPlanner(minSamples = 32_000)
        assertNull(waiting.pendingEnd)
        waiting.add(1_000..1_999)
        assertEquals(1_999, waiting.pendingEnd)
        waiting.add(4_000..4_499)
        assertEquals(4_499, waiting.pendingEnd)
        assertNotNull(waiting.add(10_000..40_000))
        assertNull("nothing held once the part went out", waiting.pendingEnd)
    }

    // --- Letting go of silence ---

    @Test fun `speech that never pauses closes the segmenter once a minute is held`() {
        val detector = FakeDetector()
        detector.speech = { true }
        val segmenter = LiveSegmenter(detector, decode = Decoder())
        val limit = Audio.samples(LiveSegmenter.MAX_HELD_S)
        segmenter.feedRange(0, limit)
        assertFalse(segmenter.closed)
        assertEquals(limit, segmenter.heldSamples)
        segmenter.feedRange(limit, limit + CHUNK)
        assertTrue(segmenter.closed)
        assertEquals(0, segmenter.heldSamples)
        assertEquals(LiveSegmenter.Result.Failed, segmenter.finish())
    }

    @Test fun `ten minutes without speech hold at most twice the kept silence`() {
        val detector = FakeDetector()
        val segmenter = LiveSegmenter(detector, decode = Decoder())
        var most = 0
        segmenter.feedRange(0, 10 * 60 * Audio.SAMPLE_RATE) { most = maxOf(most, segmenter.heldSamples) }
        assertTrue("held up to $most", most <= 2 * KEEP + CHUNK)
        assertTrue(most >= KEEP)
        assertEquals(LiveSegmenter.Result.NoSpeech, segmenter.finish())
    }

    @Test fun `a part after dropped silence has its padding, at its place in the recording`() {
        val detector = FakeDetector()
        // 9.9 s of silence, then 3.5 s of speech.
        detector.speechSegment(158_400..214_399)
        val decoder = Decoder()
        val segmenter = LiveSegmenter(detector, decode = decoder)
        var heldBeforeSpeech = 0
        segmenter.feedRange(0, 240_000) { fed -> if (fed == 150_400) heldBeforeSpeech = segmenter.heldSamples }
        assertTrue("silence was let go", heldBeforeSpeech in 1 until 150_400)
        assertEquals(1, decoder.parts.size)
        assertArrayEquals(enc(158_400 - PAD..214_399 + PAD), decoder.parts[0], 0f)
    }

    // --- A short phrase, then a long pause (§5.2, D1) ---

    @Test fun `a short phrase followed by a long silence goes out alone after the lone-phrase pause`() {
        val detector = FakeDetector()
        detector.speechSegment(16_000..31_999) // 1 s
        val decoder = Decoder { CompletableFuture.completedFuture("hello there") }
        val segmenter = LiveSegmenter(detector, decode = decoder)
        val limit = 32_000 + LONE // the detector has had 5 s after the phrase's last sample
        var sentAt = -1
        var mostAfter = 0
        segmenter.feedRange(0, 32_000 + 60 * Audio.SAMPLE_RATE) { fed ->
            if (sentAt < 0 && decoder.parts.isNotEmpty()) sentAt = fed
            else if (sentAt >= 0 && fed > sentAt + CHUNK) mostAfter = maxOf(mostAfter, segmenter.heldSamples)
        }
        assertEquals(1, decoder.parts.size)
        assertTrue("sent once $sentAt samples were fed", sentAt in limit - CHUNK..limit + 512 + CHUNK)
        assertArrayEquals(enc(16_000 - PAD..31_999 + PAD), decoder.parts[0], 0f)
        assertTrue("held up to $mostAfter after the part", mostAfter <= 2 * KEEP + CHUNK)
        assertEquals(LiveSegmenter.Result.Text("hello there", 1), segmenter.finish())
    }

    @Test fun `a short phrase waits for speech that starts just before the lone-phrase pause ends`() {
        val detector = FakeDetector()
        detector.speechSegment(16_000..31_999)
        // Speech again 4.75 s after the phrase, for 3 s.
        val next = 32_000 + LONE - 4_000
        detector.speechSegment(next..next + 47_999)
        val decoder = Decoder()
        val segmenter = LiveSegmenter(detector, decode = decoder)
        segmenter.feedRange(0, 200_000)
        assertEquals(1, decoder.parts.size)
        val expected = cat(enc(16_000 - PAD..31_999 + PAD), FloatArray(GAP), enc(next - PAD..next + 47_999 + PAD))
        assertArrayEquals(expected, decoder.parts[0], 0f)
        assertEquals(LiveSegmenter.Result.Text("part 1", 1), segmenter.finish())
    }

    @Test fun `no lone part goes out while the detector hears speech`() {
        val detector = FakeDetector()
        detector.speechSegment(16_000..31_999)
        // A long stretch of speech that the detector reports only once it ends, 22 s later.
        detector.speechSegment(45_000..399_999)
        val decoder = Decoder()
        val segmenter = LiveSegmenter(detector, decode = decoder)
        segmenter.feedRange(0, 400_000)
        assertEquals("nothing while speech goes on", 0, decoder.parts.size)
        segmenter.feedRange(400_000, 420_000)
        assertEquals(1, decoder.parts.size)
        val expected = cat(enc(16_000 - PAD..31_999 + PAD), FloatArray(GAP), enc(45_000 - PAD..399_999 + PAD))
        assertArrayEquals(expected, decoder.parts[0], 0f)
    }

    // --- finish ---

    @Test fun `finish joins the texts of all parts, the last one cut at the stop`() {
        val detector = FakeDetector()
        detector.speechSegment(16_000..71_999)
        detector.segmentOnFlush(100_000..109_999) // still open when the recording stops
        val texts = ArrayDeque(listOf("Hello there.", "how are you"))
        val decoder = Decoder { CompletableFuture.completedFuture(texts.removeFirst()) }
        val segmenter = LiveSegmenter(detector, decode = decoder)
        segmenter.feedRange(0, 120_000)
        assertEquals(1, decoder.parts.size)
        assertEquals(LiveSegmenter.Result.Text("Hello there. How are you", 2), segmenter.finish())
        assertEquals(1, detector.flushes)
        assertArrayEquals(enc(100_000 - PAD..109_999 + PAD), decoder.parts[1], 0f)
    }

    @Test fun `finish without any speech is NoSpeech`() {
        var closed = 0
        val segmenter = LiveSegmenter(FakeDetector(), onClosed = { closed++ }, decode = Decoder())
        segmenter.feedRange(0, 2 * Audio.SAMPLE_RATE)
        assertEquals(LiveSegmenter.Result.NoSpeech, segmenter.finish())
        assertEquals(1, closed)
    }

    @Test fun `finish after a cancel, and a second finish, are Failed`() {
        val cancelled = LiveSegmenter(FakeDetector(), decode = Decoder())
        cancelled.feedRange(0, 20_000)
        cancelled.cancel()
        assertEquals(LiveSegmenter.Result.Failed, cancelled.finish())

        val detector = FakeDetector()
        detector.speechSegment(16_000..71_999)
        val twice = LiveSegmenter(detector, decode = Decoder())
        twice.feedRange(0, 96_000)
        assertTrue(twice.finish() is LiveSegmenter.Result.Text)
        assertEquals(LiveSegmenter.Result.Failed, twice.finish())
    }

    // --- A part that fails (§5.3) ---

    /**
     * Three parts are scripted. Once two were handed out, the first is made to fail by [fail];
     * the second is [second] (still queued, or stuck in a decode).
     */
    private fun firstPartFails(
        second: () -> Future<String?> = { CompletableFuture<String?>() },
        fail: (CompletableFuture<String?>) -> Unit,
    ): LiveSegmenter {
        val detector = FakeDetector()
        detector.speechSegment(16_000..63_999)
        detector.speechSegment(80_000..127_999)
        detector.speechSegment(150_000..197_999)
        val first = CompletableFuture<String?>()
        val futures = mutableListOf<Future<String?>>()
        val decoder = Decoder { n -> (if (n == 0) first else second()).also { futures += it } }
        var closed = 0
        val segmenter = LiveSegmenter(detector, onClosed = { closed++ }, decode = decoder)
        segmenter.feedRange(0, 140_000)
        assertEquals(2, decoder.parts.size)
        assertEquals(0, closed)

        fail(first)
        segmenter.feedRange(140_000, 140_000 + CHUNK)
        if (futures[1] is CompletableFuture) assertTrue("the part still queued is cancelled", futures[1].isCancelled)
        assertEquals("the detector went back at once", 1, closed)
        assertEquals("the buffer is freed", 0, segmenter.heldSamples)

        segmenter.feedRange(140_000 + CHUNK, 230_000)
        assertEquals("no part after the failure", 2, decoder.parts.size)
        assertEquals(1, closed)
        return segmenter
    }

    @Test fun `a part that fails while recording stops the live parts at the next feed`() {
        val segmenter = firstPartFails { it.completeExceptionally(IllegalStateException("decoder broke")) }
        assertEquals(LiveSegmenter.Result.Failed, segmenter.finish())
    }

    @Test fun `a part that gives null counts as failed`() {
        val segmenter = firstPartFails { it.complete(null) }
        assertEquals(LiveSegmenter.Result.Failed, segmenter.finish())
    }

    @Test fun `a cancelled part counts as failed`() {
        val segmenter = firstPartFails { it.cancel(false) }
        assertEquals(LiveSegmenter.Result.Failed, segmenter.finish())
    }

    @Test fun `after a failed part, finish returns Failed without waiting for a part stuck in a decode`() {
        val segmenter = firstPartFails(second = { StuckFuture() }) { it.completeExceptionally(OutOfMemoryError("test")) }
        assertEquals(LiveSegmenter.Result.Failed, within(5) { segmenter.finish() })
    }

    @Test fun `finish stops at the first failed part and does not wait for the ones after it`() {
        val detector = FakeDetector()
        detector.speechSegment(16_000..63_999)
        val first = CompletableFuture<String?>()
        val segmenter = LiveSegmenter(detector, decode = Decoder { if (it == 0) first else StuckFuture() })
        segmenter.feedRange(0, 80_000)
        detector.segmentOnFlush(90_000..99_999)
        segmenter.feedRange(80_000, 110_000)
        // Fails after the last feed: only finish can see it.
        first.completeExceptionally(IllegalStateException("decoder broke"))
        assertEquals(LiveSegmenter.Result.Failed, within(5) { segmenter.finish() })
    }

    // --- Closing (§5.1) ---

    @Test fun `onClosed runs once after finish`() {
        var closed = 0
        val detector = FakeDetector()
        detector.speechSegment(16_000..71_999)
        val segmenter = LiveSegmenter(detector, onClosed = { closed++ }, decode = Decoder())
        segmenter.feedRange(0, 96_000)
        assertEquals(0, closed)
        val resets = detector.resets
        segmenter.finish()
        assertEquals(1, closed)
        assertEquals("the detector is reset for the next dictation", resets + 1, detector.resets)
        segmenter.cancel()
        segmenter.finish()
        assertEquals(1, closed)
        assertEquals(resets + 1, detector.resets)
    }

    @Test fun `onClosed runs once after cancel, also when cancelled twice`() {
        var closed = 0
        val detector = FakeDetector()
        detector.speechSegment(16_000..63_999)
        val queued = CompletableFuture<String?>()
        val segmenter = LiveSegmenter(detector, onClosed = { closed++ }, decode = Decoder { queued })
        segmenter.feedRange(0, 80_000)
        val resets = detector.resets
        segmenter.cancel()
        assertEquals(1, closed)
        assertTrue("a part not yet started is cancelled", queued.isCancelled)
        assertEquals(0, segmenter.heldSamples)
        segmenter.cancel()
        assertEquals(1, closed)
        assertEquals(resets + 1, detector.resets)
    }

    @Test fun `a flush that throws still closes, and finish returns Failed`() {
        var closed = 0
        val detector = FakeDetector()
        detector.throwOnFlush = IllegalStateException("native flush")
        val segmenter = LiveSegmenter(detector, onClosed = { closed++ }, decode = Decoder())
        segmenter.feedRange(0, 20_000)
        assertEquals(LiveSegmenter.Result.Failed, segmenter.finish())
        assertEquals(1, closed)
    }

    @Test fun `a reset that throws still runs onClosed, and nothing is thrown`() {
        var closed = 0
        val detector = FakeDetector()
        val cancelled = LiveSegmenter(detector, onClosed = { closed++ }, decode = Decoder())
        cancelled.feedRange(0, 20_000)
        detector.throwOnReset = IllegalStateException("native reset")
        cancelled.cancel()
        assertEquals(1, closed)

        var closedAfterFinish = 0
        val other = FakeDetector()
        val finished = LiveSegmenter(other, onClosed = { closedAfterFinish++ }, decode = Decoder())
        finished.feedRange(0, 20_000)
        other.throwOnReset = IllegalStateException("native reset")
        finished.finish()
        assertEquals(1, closedAfterFinish)
    }

    @Test fun `an onClosed that throws is logged, not thrown`() {
        val segmenter = LiveSegmenter(FakeDetector(), onClosed = { throw IllegalStateException("pool") }, decode = Decoder())
        segmenter.feedRange(0, 20_000)
        segmenter.cancel()
        assertEquals(LiveSegmenter.Result.Failed, segmenter.finish())
    }

    @Test fun `feeds after the segmenter closed are ignored`() {
        val detector = FakeDetector()
        detector.speechSegment(100_000..159_999)
        val decoder = Decoder()
        val segmenter = LiveSegmenter(detector, decode = decoder)
        segmenter.feedRange(0, 20_000)
        segmenter.cancel()
        val windows = detector.windows.size
        segmenter.feedRange(20_000, 200_000)
        assertEquals(windows, detector.windows.size)
        assertEquals(0, decoder.parts.size)
        assertEquals(0, segmenter.heldSamples)

        val after = FakeDetector()
        val finished = LiveSegmenter(after, decode = decoder)
        finished.feedRange(0, 20_000)
        finished.finish()
        val seen = after.windows.size
        finished.feedRange(20_000, 40_000)
        assertEquals(seen, after.windows.size)
        assertEquals(0, finished.heldSamples)
    }

    // --- Join rules ---

    @Test fun `parts are trimmed, empty ones dropped, and a sentence end capitalizes what follows`() {
        assertEquals("It works! Does it", LiveSegmenter.joinParts(listOf(" It works!", "   ", "does it ")))
        assertEquals("Really? Yes… Fine", LiveSegmenter.joinParts(listOf("Really?", "yes…", "fine")))
        assertEquals("apples, pears", LiveSegmenter.joinParts(listOf("apples,", "pears")))
        assertTrue(LiveSegmenter.joinParts(listOf()).isEmpty())
        assertTrue(LiveSegmenter.joinParts(listOf("", " ")).isEmpty())
    }

    @Test fun `a part starts after the audio the part before it used`() {
        // The first part ended at sample 20000; padding reached back into it.
        assertEquals(listOf(20001..30000, 40000..50000), LiveSegmenter.startAfter(listOf(15000..30000, 40000..50000), 20000))
        assertEquals(listOf(40000..50000), LiveSegmenter.startAfter(listOf(10000..20000, 40000..50000), 20000))
        assertEquals(listOf(0..100), LiveSegmenter.startAfter(listOf(0..100), -1))
        assertEquals(emptyList<IntRange>(), LiveSegmenter.startAfter(listOf(0..100), 100))
    }

    @Test fun `silence is let go only once twice the kept length is held`() {
        assertEquals(0, LiveSegmenter.silenceToDrop(held = 0, keep = 32000))
        assertEquals(0, LiveSegmenter.silenceToDrop(held = 63999, keep = 32000))
        assertEquals(32000, LiveSegmenter.silenceToDrop(held = 64000, keep = 32000))
        assertEquals(68000, LiveSegmenter.silenceToDrop(held = 100000, keep = 32000))
        // The default keeps two seconds.
        assertEquals(Audio.SAMPLE_RATE * 3, LiveSegmenter.silenceToDrop(held = Audio.SAMPLE_RATE * 5))
    }

    @Test fun `the kept silence covers the padding before the earliest speech the VAD can report`() {
        // Two VAD windows, the minimum speech length (0.1 s), a window not yet fed, and the padding.
        val lookBack = 2 * SilenceTrimmer.WINDOW + Audio.samples(0.1f) + SilenceTrimmer.WINDOW - 1 + Audio.samples(Audio.PAD_S)
        assertTrue(Audio.samples(LiveSegmenter.SILENCE_KEEP_S) >= 2 * lookBack)
    }

    @Test fun `a part after dropped silence keeps its padding and its place in the recording`() {
        // 10 s of silence were held from sample 0; the newest 2 s stay.
        val pad = Audio.samples(Audio.PAD_S)
        val held = 160000
        val base = LiveSegmenter.silenceToDrop(held)
        assertEquals(128000, base)
        val submittedEnd = base - 1
        // Speech then starts 0.1 s before the end of that silence and runs for a second.
        val speech = listOf(158400 until 174400)
        val ranges = LiveSegmenter.startAfter(SilenceTrimmer.speechRanges(speech, total = 180000, pad = pad), submittedEnd)
        assertEquals(listOf(158400 - pad..174399 + pad), ranges)
        // Its offset into the kept audio is not negative.
        assertTrue(ranges.first().first - base >= 0)
        // A segment from before the kept audio starts at it instead.
        assertEquals(listOf(base..130000 + pad),
            LiveSegmenter.startAfter(SilenceTrimmer.speechRanges(listOf(120000..130000), total = 180000, pad = pad), submittedEnd))
    }

    @Test fun `a capital at a join is lowered only when the dictation also has the word in lower case`() {
        assertEquals("we walked to the park and then the dog ran and jumped",
            LiveSegmenter.joinParts(listOf("we walked to the park", "And then the dog ran and jumped")))
        // Without that evidence the capital stays, even where it is likely wrong.
        assertEquals("we went to the park And the dog ran",
            LiveSegmenter.joinParts(listOf("we went to the park", "And the dog ran")))
        // Names, "I" and German nouns keep their capital.
        assertEquals("we met Anna and I said hi", LiveSegmenter.joinParts(listOf("we met", "Anna and", "I said hi")))
        assertEquals("ich habe das Haus gesehen", LiveSegmenter.joinParts(listOf("ich habe das", "Haus gesehen")))
        // Acronyms aren't words in lower case.
        assertEquals("we use the NASA data", LiveSegmenter.joinParts(listOf("we use the", "NASA data")))
        // After a sentence end the capital stays.
        assertEquals("And so. And the end", LiveSegmenter.joinParts(listOf("And so.", "And the end")))
    }

    @Test fun `a sentence end upper-cases the next part's first character as a string`() {
        assertEquals("Ende. SStraße", LiveSegmenter.joinParts(listOf("Ende.", "ßtraße")))
        assertEquals("Done! Émile", LiveSegmenter.joinParts(listOf("Done!", "émile")))
    }

    @Test fun `Chinese and Japanese parts are joined without a space`() {
        assertEquals("今天天气很好。我们去公园", LiveSegmenter.joinParts(listOf("今天天气很好。", "我们去公园")))
        assertEquals("今日はいい天気です", LiveSegmenter.joinParts(listOf("今日は", "いい天気です")))
        // Korean uses spaces, and so does a switch to Latin script.
        assertEquals("안녕하세요 반갑습니다", LiveSegmenter.joinParts(listOf("안녕하세요", "반갑습니다")))
        assertEquals("我用 Budgie", LiveSegmenter.joinParts(listOf("我用", "Budgie")))
    }

    // --- Review round 1 ---

    @Test fun `a held short phrase waits 5 s for more speech (D1 b)`() {
        assertEquals(5f, LiveSegmenter.LONE_PHRASE_PAUSE_S, 0f)
    }

    @Test fun `finish cancels a later part that is still queued when an earlier one failed`() {
        val detector = FakeDetector()
        detector.speechSegment(16_000..63_999)
        val first = CompletableFuture<String?>()
        val later = CompletableFuture<String?>()
        detector.speechSegment(90_000..143_999)
        val segmenter = LiveSegmenter(detector, decode = Decoder { if (it == 0) first else later })
        // Both parts are queued during the recording, and both are still running at the stop.
        segmenter.feedRange(0, 170_000)
        val result = CompletableFuture<LiveSegmenter.Result>()
        val finisher = Thread { result.complete(segmenter.finish()) }
        finisher.start()
        // finish is waiting for the first part when it fails.
        Thread.sleep(100)
        first.completeExceptionally(IllegalStateException("decoder broke"))
        assertEquals(LiveSegmenter.Result.Failed, result.get(5, TimeUnit.SECONDS))
        assertTrue("the part after the failed one is cancelled", later.isCancelled)
    }

    @Test fun `finish interrupted while it waits is Failed, with the interrupt flag set again`() {
        val detector = FakeDetector()
        detector.speechSegment(16_000..71_999)
        val waiting = CompletableFuture<String?>()
        val segmenter = LiveSegmenter(detector, decode = Decoder { waiting })
        segmenter.feedRange(0, 96_000)
        val (result, flagAfter) = within(5) {
            Thread.currentThread().interrupt()
            val result = segmenter.finish()
            result to Thread.interrupted()
        }
        assertEquals(LiveSegmenter.Result.Failed, result)
        assertTrue("the interrupt flag is set again", flagAfter)
        assertTrue("the part nobody waits for is cancelled", waiting.isCancelled)
    }

    @Test fun `a part after a lone phrase starts after the lone part's last sample`() {
        val detector = FakeDetector()
        detector.speechSegment(16_000..31_999) // 1 s, goes out alone
        val next = 32_000 + LONE + 20_000
        detector.speechSegment(next..next + 55_999) // 3.5 s
        val decoder = Decoder()
        val segmenter = LiveSegmenter(detector, decode = decoder)
        segmenter.feedRange(0, next + 80_000)
        assertEquals(2, decoder.parts.size)
        assertArrayEquals(enc(16_000 - PAD..31_999 + PAD), decoder.parts[0], 0f)
        assertArrayEquals(enc(next - PAD..next + 55_999 + PAD), decoder.parts[1], 0f)
        assertTrue(decoder.parts[1].first() > decoder.parts[0].last())
        assertEquals(LiveSegmenter.Result.Text("part 1 part 2", 2), segmenter.finish())
    }
}
