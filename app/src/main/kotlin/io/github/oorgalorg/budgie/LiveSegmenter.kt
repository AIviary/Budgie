package io.github.oorgalorg.budgie

import android.util.Log
import java.util.concurrent.CancellationException
import java.util.concurrent.ExecutionException
import java.util.concurrent.Future
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.locks.ReentrantLock

/**
 * Cuts a local dictation into parts while it is recorded, and decodes them through [decode]
 * (docs/specs/03-live-transcription.md, "Live transcription while recording").
 *
 * Positions are absolute: sample 0 is the first sample of the recording, whatever was let go
 * since. The [detector] must come reset; it is reset again, and [onClosed] runs, when this closes.
 */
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

    // A ReentrantLock rather than synchronized: cancel() must not wait for a feed in progress
    // (cancelLive runs on the main thread), so it only tries the lock; see [applyLateCancel].
    private val lock = ReentrantLock()
    private val cancelAsked = AtomicBoolean(false)

    private val planner = PartPlanner(Audio.samples(MIN_PART_S))
    private val padding = Audio.samples(Audio.PAD_S)
    private val gap = Audio.samples(Audio.GAP_S)
    private val silenceKept = Audio.samples(SILENCE_KEEP_S)
    private val lonePause = Audio.samples(LONE_PHRASE_PAUSE_S)

    // Guarded by [lock].
    private var audio = FloatArray(Audio.samples(2 * SILENCE_KEEP_S) + Audio.SAMPLE_RATE)
    /** Absolute position of audio[0]. */
    private var origin = 0
    private var held = 0
    /** Samples handed to the detector so far: always whole windows. */
    private var givenToDetector = 0
    /** The last sample a part used or that was let go; no later part reaches back past it. */
    private var usedThrough = -1
    private val parts = ArrayList<Future<String?>>()
    /** Parts before this index are known to have given text. */
    private var confirmed = 0
    /** Written under [lock]; read without it by the feeding thread through [LiveSink.closed]. */
    @Volatile private var isClosed = false

    override val closed: Boolean get() = isClosed

    val partCount: Int get() = locked { parts.size }

    val heldSamples: Int get() = locked { held }

    override fun feed(samples: FloatArray, length: Int) {
        whenFree {
            if (isClosed || stopAtFailedPart()) return@whenFree
            store(samples, length)
            val window = detector.windowSize
            while (givenToDetector + window <= origin + held) {
                detector.acceptWindow(audio, givenToDetector - origin)
                givenToDetector += window
            }
            collectSegments()
            sendLonePhrase()
            letSilenceGo()
        }
    }

    fun finish(): Result {
        val submitted: List<Future<String?>>
        lock.lock()
        try {
            if (isClosed || cancelAsked.get()) return Result.Failed
            try {
                if (stopAtFailedPart()) return Result.Failed
                // The last incomplete window is not fed: the native VAD never classifies fewer
                // than a whole window, not even on flush, and the padding of the last segment
                // already reaches the end of the audio.
                detector.flush()
                collectSegments()
                planner.rest()?.let(::submit)
            } catch (t: Throwable) {
                Log.w(TAG, "Live transcription could not finish: ${describe(t)}")
                cancelParts(0)
                return Result.Failed
            } finally {
                close()
            }
            submitted = ArrayList(parts)
        } finally {
            lock.unlock()
            applyLateCancel()
        }
        if (submitted.isEmpty()) return Result.NoSpeech
        // Waited for outside the lock, so a cancel can still reach the parts.
        val texts = ArrayList<String>(submitted.size)
        for ((index, part) in submitted.withIndex()) {
            val text = try {
                textOf(index, part)
            } catch (e: InterruptedException) {
                Thread.currentThread().interrupt()
                Log.w(TAG, "Interrupted while waiting for live part ${index + 1}")
                // Nobody waits for this part any more either.
                part.cancel(false)
                null
            }
            if (text == null) {
                for (later in index + 1 until submitted.size) submitted[later].cancel(false)
                return Result.Failed
            }
            texts += text
        }
        return Result.Text(joinParts(texts), submitted.size)
    }

    override fun cancel() {
        cancelAsked.set(true)
        applyLateCancel()
    }

    private inline fun <T> locked(block: () -> T): T {
        lock.lock()
        try {
            return block()
        } finally {
            lock.unlock()
            applyLateCancel()
        }
    }

    /** Runs [block] under the lock, unless a cancel came first; then carries out a late cancel. */
    private inline fun whenFree(block: () -> Unit) {
        lock.lock()
        try {
            if (cancelAsked.get()) {
                cancelParts(0)
                close()
            } else block()
        } finally {
            lock.unlock()
            applyLateCancel()
        }
    }

    /**
     * A cancel sets its flag and then only tries the lock; whoever holds the lock checks the flag
     * after letting go. So one of them always sees both, and nobody waits.
     */
    private fun applyLateCancel() {
        if (!cancelAsked.get() || !lock.tryLock()) return
        try {
            cancelParts(0)
            close()
        } finally {
            lock.unlock()
        }
    }

    private fun store(samples: FloatArray, length: Int) {
        if (held + length > audio.size) audio = audio.copyOf(maxOf(audio.size * 2, held + length))
        System.arraycopy(samples, 0, audio, held, length)
        held += length
    }

    private fun collectSegments() {
        while (!isClosed) {
            val segment = detector.poll() ?: return
            planner.add(segment)?.let(::submit)
        }
    }

    /** Pads [group], leaves out what earlier parts used, and hands the rest to the decoder. */
    private fun submit(group: List<IntRange>) {
        val received = origin + held
        val ranges = startAfter(SilenceTrimmer.speechRanges(group, received, padding), usedThrough)
        if (ranges.isEmpty()) return
        val part = SilenceTrimmer.joinRanges(audio, ranges, gap, origin)
        val last = ranges.last().last
        usedThrough = last
        parts += decode(part)
        // The detector still needs the samples it hasn't been given.
        letGoBefore(minOf(last + 1, givenToDetector))
    }

    /** D1: a short phrase still held after [LONE_PHRASE_PAUSE_S] of silence goes out alone. */
    private fun sendLonePhrase() {
        val end = planner.pendingEnd ?: return
        if (givenToDetector - 1 - end < lonePause || detector.inSpeech()) return
        planner.rest()?.let(::submit)
    }

    private fun letSilenceGo() {
        if (!planner.isEmpty || detector.inSpeech()) return
        val surplus = silenceToDrop(held, silenceKept)
        if (surplus > 0) letGoBefore(minOf(origin + surplus, givenToDetector))
    }

    /** Forgets every sample before absolute position [position]; they count as used. */
    private fun letGoBefore(position: Int) {
        val count = position - origin
        if (count <= 0) return
        System.arraycopy(audio, count, audio, 0, held - count)
        held -= count
        origin = position
        usedThrough = maxOf(usedThrough, position - 1)
    }

    /**
     * Checks the parts that finished, oldest first, without waiting. At the first failure the
     * rest are cancelled and the segmenter closes. True if it did.
     */
    private fun stopAtFailedPart(): Boolean {
        while (confirmed < parts.size) {
            val part = parts[confirmed]
            if (!part.isDone) return false
            if (textOf(confirmed, part) == null) {
                cancelParts(confirmed + 1)
                close()
                return true
            }
            confirmed++
        }
        return false
    }

    /** The text of part [index], waiting for it if needed; null (logged) if it failed. */
    private fun textOf(index: Int, part: Future<String?>): String? {
        val cause: Throwable? = try {
            val text = part.get()
            if (text != null) return text
            null
        } catch (e: CancellationException) {
            e
        } catch (e: ExecutionException) {
            e.cause ?: e
        }
        Log.w(TAG, "Live part ${index + 1} failed: ${cause?.let(::describe) ?: "no text"}")
        return null
    }

    private fun cancelParts(from: Int) {
        for (i in from until parts.size) parts[i].cancel(false)
    }

    /** Once only: frees the buffer, resets the detector and gives it back through [onClosed]. */
    private fun close() {
        if (isClosed) return
        isClosed = true
        audio = FloatArray(0)
        held = 0
        try {
            detector.reset()
        } catch (t: Throwable) {
            Log.w(TAG, "Resetting the VAD failed: ${describe(t)}")
        } finally {
            try {
                onClosed()
            } catch (t: Throwable) {
                Log.w(TAG, "Giving the VAD back failed: ${describe(t)}")
            }
        }
    }

    /** Groups speech segments into parts whose speech, pauses included, spans at least [minSamples]. */
    class PartPlanner(private val minSamples: Int) {
        private val waiting = ArrayList<IntRange>()

        fun add(segment: IntRange): List<IntRange>? {
            if (segment.isEmpty()) return null
            waiting += segment
            val span = waiting.last().last - waiting.first().first + 1
            return if (span >= minSamples) handOver() else null
        }

        /** What is still held, at the stop or for a lone phrase. */
        fun rest(): List<IntRange>? = if (waiting.isEmpty()) null else handOver()

        val isEmpty: Boolean get() = waiting.isEmpty()

        val pendingEnd: Int? get() = waiting.lastOrNull()?.last

        private fun handOver(): List<IntRange> {
            val group = waiting.toList()
            waiting.clear()
            return group
        }
    }

    companion object {
        private const val TAG = "Budgie"

        const val MIN_PART_S: Float = 3f
        const val SILENCE_KEEP_S: Float = 2f
        /** D1 (b): how long a phrase shorter than [MIN_PART_S] waits for more speech. */
        const val LONE_PHRASE_PAUSE_S: Float = 5f

        private const val SENTENCE_ENDS = ".?!…。？！"
        private val WORD = Regex("\\p{L}+")

        /** How much silence to let go of: nothing until twice [keep] is held, then all but [keep]. */
        fun silenceToDrop(held: Int, keep: Int = Audio.samples(SILENCE_KEEP_S)): Int =
            if (held < 2 * keep) 0 else held - keep

        /** [ranges] without anything at or before [end], so no audio goes into two parts. */
        fun startAfter(ranges: List<IntRange>, end: Int): List<IntRange> = ranges.mapNotNull { range ->
            when {
                range.last <= end -> null
                range.first > end -> range
                else -> end + 1..range.last
            }
        }

        /** The texts of consecutive parts as one dictation. Also joins Whisper's pieces. */
        fun joinParts(texts: List<String>): String {
            val pieces = texts.map(String::trim).filter(String::isNotEmpty)
            if (pieces.isEmpty()) return ""
            val lowerCaseWords = HashSet<String>()
            for (piece in pieces) {
                for (match in WORD.findAll(piece)) {
                    if (match.value == match.value.lowercase()) lowerCaseWords += match.value
                }
            }
            val joined = StringBuilder(pieces[0])
            for (piece in pieces.subList(1, pieces.size)) {
                val before = joined.codePointBefore(joined.length)
                val endsSentence = before < 0x10000 && before.toChar() in SENTENCE_ENDS
                val next = if (endsSentence) capitalized(piece) else lowerLeadingWord(piece, lowerCaseWords)
                if (!(joinsTight(before) && joinsTight(next.codePointAt(0)))) joined.append(' ')
                joined.append(next)
            }
            return joined.toString()
        }

        private fun capitalized(text: String): String {
            val first = text[0]
            return if (first.isLowerCase()) first.titlecaseChar() + text.substring(1) else text
        }

        /**
         * A part's first word keeps its capital unless the dictation also has it in lower case:
         * then the capital most likely came only from the model starting a new sentence. Names,
         * "I", acronyms and German nouns keep theirs.
         */
        private fun lowerLeadingWord(text: String, lowerCaseWords: Set<String>): String {
            val word = WORD.find(text)?.takeIf { it.range.first == 0 }?.value ?: return text
            if (word == "I" || !word[0].isUpperCase() || word.drop(1).any(Char::isUpperCase)) return text
            if (word.lowercase() !in lowerCaseWords) return text
            return text[0].lowercaseChar() + text.substring(1)
        }

        /** Chinese and Japanese characters and punctuation: no space between two of them. */
        private fun joinsTight(codePoint: Int): Boolean {
            when (Character.UnicodeScript.of(codePoint)) {
                Character.UnicodeScript.HAN,
                Character.UnicodeScript.HIRAGANA,
                Character.UnicodeScript.KATAKANA -> return true
                else -> {}
            }
            val block = Character.UnicodeBlock.of(codePoint)
            return block == Character.UnicodeBlock.CJK_SYMBOLS_AND_PUNCTUATION ||
                block == Character.UnicodeBlock.HALFWIDTH_AND_FULLWIDTH_FORMS
        }

        private fun describe(t: Throwable) = "${t.javaClass.simpleName}: ${t.message}"
    }
}
