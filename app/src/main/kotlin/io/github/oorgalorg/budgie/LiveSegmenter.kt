package io.github.oorgalorg.budgie

import com.k2fsa.sherpa.onnx.Vad
import java.util.concurrent.ExecutionException
import java.util.concurrent.Future

/**
 * Transcribes a local dictation in parts while it is still being recorded: once Silero VAD sees a
 * pause and the speech since the last part spans at least [MIN_PART_S] (pauses included), that
 * part is handed to [transcribe] (which queues it on the model thread) while the user keeps
 * talking. After stopping, only the last part is left, so the wait no longer grows with the length
 * of the dictation. Each part is cut down to its speech, like [SilenceTrimmer] does for a whole
 * recording, and starts after the audio the part before it used, so no word is transcribed twice.
 *
 * [feed] runs on the live segmenter thread, [finish] or [cancel] once afterwards. The [vad] is reused
 * across dictations: [finish] and [cancel] reset it and do not release it. [onClosed] runs once
 * after that reset, so the owner can hand the VAD to the next dictation.
 */
internal class LiveSegmenter(
    private val vad: Vad,
    private val onClosed: () -> Unit = {},
    private val transcribe: (FloatArray) -> Future<String?>,
) {
    sealed class Result {
        data class Text(val text: String, val parts: Int) : Result()
        object NoSpeech : Result()
        /** A part could not be transcribed; the caller transcribes the whole recording instead. */
        object Failed : Result()
    }

    private val lock = Any()
    /** The recording from sample [base] on; what went into a part before it is no longer kept. */
    private var audio = FloatArray(Audio.SAMPLE_RATE * 4)
    private var base = 0
    private var size = 0
    /**
     * Scratch for the VAD: [Vad.acceptWaveform] reads the whole array it is given, so a chunk
     * can't be passed with a length. The VAD works in windows of this size anyway.
     */
    private val vadBuf = FloatArray(SilenceTrimmer.WINDOW)
    /** The next sample the VAD has not been given; less than a window behind [base] + [size]. */
    private var vadFed = 0
    private val planner = PartPlanner(Audio.samples(MIN_PART_S))
    /**
     * The last sample a part has used or [silenceToDrop] has let go; padding never reaches back
     * before it.
     */
    private var submittedEnd = -1
    private val parts = mutableListOf<Future<String?>>()
    private var closed = false

    /** Number of parts handed to the model so far. */
    val partCount get() = synchronized(lock) { parts.size }

    fun feed(samples: FloatArray, length: Int = samples.size) {
        synchronized(lock) {
            if (closed || length <= 0) return
            if (size + length > audio.size) audio = audio.copyOf(maxOf(audio.size * 2, size + length))
            samples.copyInto(audio, size, 0, length)
            size += length
            // Whole windows only, so one scratch array serves chunks of any length. The VAD holds
            // back an incomplete window itself, so it reports the same either way.
            while (vadFed + vadBuf.size <= base + size) {
                audio.copyInto(vadBuf, 0, vadFed - base, vadFed - base + vadBuf.size)
                vad.acceptWaveform(vadBuf)
                vadFed += vadBuf.size
            }
            drain()
            if (planner.isEmpty && !vad.isSpeechDetected()) dropSilence()
        }
    }

    /**
     * Nobody is speaking and no phrase waits for more: let go of the silence so far, so a long
     * quiet recording doesn't hold all of it (it used to reach about 65 MB in 10 minutes).
     */
    private fun dropSilence() {
        val drop = silenceToDrop(size)
        if (drop == 0) return
        audio.copyInto(audio, 0, drop, size)
        size -= drop
        base += drop
        // What is gone counts as used, so a later part's padding stops at [base] (see [startAfter]).
        submittedEnd = maxOf(submittedEnd, base - 1)
    }

    /** Transcribe the rest, wait for all parts and join them. Blocks: not on the model thread. */
    fun finish(): Result {
        val pending = synchronized(lock) {
            if (closed) return Result.Failed
            // The last incomplete window, as before: the VAD got every sample.
            if (vadFed < base + size) vad.acceptWaveform(audio.copyOfRange(vadFed - base, size))
            vad.flush()
            drain()
            planner.rest()?.let(::submit)
            close()
            parts.toList()
        }
        if (pending.isEmpty()) return Result.NoSpeech
        val texts = try {
            pending.map { it.get() ?: return failed(pending) }
        } catch (_: ExecutionException) {
            return failed(pending)
        }
        return Result.Text(joinParts(texts), pending.size)
    }

    /** The caller transcribes the whole recording next: the parts still queued would only delay that. */
    private fun failed(pending: List<Future<String?>>): Result {
        pending.forEach { it.cancel(false) }
        return Result.Failed
    }

    /** Drop the dictation; parts that haven't started yet are skipped. */
    fun cancel() {
        synchronized(lock) {
            if (closed) return
            close()
            parts.forEach { it.cancel(false) }
        }
    }

    private fun close() {
        closed = true
        audio = FloatArray(0)
        size = 0
        vad.reset()
        onClosed()
    }

    private fun drain() {
        while (!vad.empty()) {
            val segment = vad.front()
            vad.pop()
            planner.add(segment.start until segment.start + segment.samples.size)?.let(::submit)
        }
    }

    private fun submit(speech: List<IntRange>) {
        val ranges = startAfter(SilenceTrimmer.speechRanges(speech, base + size, Audio.samples(Audio.PAD_S)), submittedEnd)
        if (ranges.isEmpty()) return
        submittedEnd = ranges.last().last
        val held = ranges.map { (it.first - base)..(it.last - base) }
        parts += transcribe(SilenceTrimmer.joinRanges(audio, held, Audio.samples(Audio.GAP_S)))
        // Nothing before the end of this part is used again (see [startAfter]), except by the
        // VAD, which may not have been given the last padding yet.
        val drop = (minOf(submittedEnd + 1, vadFed) - base).coerceIn(0, size)
        audio.copyInto(audio, 0, drop, size)
        size -= drop
        base += drop
    }

    /**
     * Groups the speech segments the VAD reports (each ends at a pause) into parts that span at
     * least [minSamples] from the first segment's start to the last one's end, so short phrases
     * aren't transcribed alone without context.
     */
    class PartPlanner(private val minSamples: Int) {
        private val pending = mutableListOf<IntRange>()

        /** The part to transcribe now, or null to wait for more speech. */
        fun add(segment: IntRange): List<IntRange>? {
            if (segment.isEmpty()) return null
            pending += segment
            return if (pending.last().last - pending.first().first + 1 >= minSamples) take() else null
        }

        /** Whatever is left when the recording stops. */
        fun rest(): List<IntRange>? = if (pending.isEmpty()) null else take()

        /** True when no segment waits for more speech. */
        val isEmpty get() = pending.isEmpty()

        private fun take() = pending.toList().also { pending.clear() }
    }

    companion object {
        /** A part's speech must span this long, pauses included, before a pause ends it. */
        const val MIN_PART_S = 3f
        /** The pause that ends a part, a little longer than between words. */
        const val PAUSE_S = 0.6f

        /**
         * The newest audio kept while nobody speaks. A later part needs the start of its first
         * speech segment less [Audio.PAD_S] (4800 samples). When the VAD first reports speech it
         * puts the start two windows plus its minimum speech length (1024 + 1600 samples) before
         * the end of the windows it has seen, and up to one window less one sample has not been
         * given to it yet: 7935 samples before "now", about half a second. Two seconds leave a wide
         * margin; a segment that started earlier still would begin at the kept audio, not fail.
         */
        const val SILENCE_KEEP_S = 2f

        /**
         * How many of the [held] oldest samples to let go while nobody speaks, keeping the newest
         * [keep]. Nothing until twice [keep] is held, so the kept audio isn't moved for every chunk.
         */
        fun silenceToDrop(held: Int, keep: Int = Audio.samples(SILENCE_KEEP_S)): Int =
            if (held >= 2 * keep) held - keep else 0

        private const val SENTENCE_END = ".?!…。？！"
        private val LEADING_WORD = Regex("^\\p{L}+")
        private val WORD = Regex("\\p{L}+")

        /**
         * [ranges] (sorted, as [SilenceTrimmer.speechRanges] returns them) without the samples up to
         * [end], which an earlier part already used: a part's padding reaches into the pause
         * before it, and after 30 s of speech the VAD ends segments at shorter pauses.
         */
        fun startAfter(ranges: List<IntRange>, end: Int): List<IntRange> =
            ranges.mapNotNull { r -> if (r.last <= end) null else maxOf(r.first, end + 1)..r.last }

        /**
         * Join the parts' texts. Each part was transcribed as if it began an utterance, so:
         * - after a sentence end, a lower-case start is capitalized;
         * - otherwise a capitalized first word is lower-cased, but only if the dictation also has
         *   it in lower case somewhere (so names, "I" and German nouns keep their capital);
         * - Chinese and Japanese text is joined without a space.
         */
        fun joinParts(texts: List<String>): String {
            val parts = texts.map { it.trim() }.filter { it.isNotEmpty() }
            val lowerWords by lazy {
                parts.flatMap { part -> WORD.findAll(part).map { it.value }.filter { it[0].isLowerCase() } }.toSet()
            }
            val sb = StringBuilder()
            for (part in parts) {
                var next = part
                if (sb.isNotEmpty()) {
                    if (sb.last() in SENTENCE_END) {
                        if (next[0].isLowerCase()) next = next[0].uppercase() + next.substring(1)
                    } else {
                        val word = LEADING_WORD.find(next)?.value
                        if (word != null && word != "I" && word[0].isUpperCase() && word.drop(1).none { it.isUpperCase() } &&
                            word.lowercase() in lowerWords
                        ) next = word.lowercase() + next.substring(word.length)
                    }
                    if (!(isCjk(sb.codePointBefore(sb.length)) && isCjk(next.codePointAt(0)))) sb.append(' ')
                }
                sb.append(next)
            }
            return sb.toString()
        }

        /** Scripts written without spaces between words (Korean uses spaces). */
        private fun isCjk(codePoint: Int): Boolean {
            val script = Character.UnicodeScript.of(codePoint)
            if (script == Character.UnicodeScript.HAN || script == Character.UnicodeScript.HIRAGANA ||
                script == Character.UnicodeScript.KATAKANA) return true
            val block = Character.UnicodeBlock.of(codePoint)
            return block == Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION ||
                block == Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS
        }
    }
}
