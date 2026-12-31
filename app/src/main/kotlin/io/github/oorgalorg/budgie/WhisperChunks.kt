package io.github.oorgalorg.budgie

/**
 * Whisper Base drops the second sentence when the same speech returns later in a window longer
 * than a few seconds. sherpa-onnx also keeps only the first 30 s of longer audio. Audio is cut
 * into pieces of at most [MAX_S], each ending in a pause of at least [MIN_PAUSE_S] when one
 * falls in the last [SEARCH_S]. If that window has no such pause, the cut is the quietest
 * moment of the window, so a piece still stays below the limit. A cut leaves at least
 * [MIN_TAIL_S] after it, and [pieces] skips pieces that hold no sound at all: Whisper tends to
 * make up a short phrase for near-silence. "Quiet" for a cut is relative to the loud frames of
 * the recording; "no sound" for a skip is absolute ([SILENT_PIECE]), so soft speech after loud
 * speech is still decoded.
 */
object WhisperChunks {
    /** Short enough that Whisper Base still returns the second sentence of this recording. */
    const val MAX_S = 7f
    /** How far back from the limit a cut may move to find a pause. */
    const val SEARCH_S = 3f
    /** A stretch this quiet counts as a pause. Shorter dips inside a sentence are ignored. */
    const val MIN_PAUSE_S = 0.5f
    /** The last piece is at least this long when the search window allows it. */
    const val MIN_TAIL_S = 1f
    private const val FRAME_S = 0.05f
    /** A frame is quiet when its energy is at most this share of the loud reference frame. */
    private const val QUIET_RATIO = 0.05
    private const val QUIET_FLOOR = 1e-8
    /**
     * A piece is skipped only when none of its frames has more energy (mean square) than this,
     * about -60 dBFS: far below even whispered speech at the microphone. A limit relative to
     * the loudest speech would also drop a piece spoken much more softly than the one before.
     */
    private const val SILENT_PIECE = 1e-6
    /**
     * The loud reference is this percentile of the frame energies, not the loudest frame, so a
     * single click or mic bump doesn't turn soft speech into a "pause".
     */
    private const val LOUD_PERCENTILE = 0.98

    /** Consecutive ranges covering [samples], each at most [maxS] long. */
    fun split(samples: FloatArray, sampleRate: Int, maxS: Float = MAX_S): List<IntRange> {
        if (samples.size <= (maxS * sampleRate).toInt()) return listOf(samples.indices)
        return split(samples, sampleRate, frameEnergies(samples, frameLength(sampleRate)), maxS)
    }

    /** [split] with the frame energies of [samples] already computed. */
    private fun split(samples: FloatArray, sampleRate: Int, energies: DoubleArray, maxS: Float): List<IntRange> {
        val max = (maxS * sampleRate).toInt()
        val search = (SEARCH_S * sampleRate).toInt()
        val minTail = (MIN_TAIL_S * sampleRate).toInt()
        val frame = frameLength(sampleRate)
        val minPause = maxOf(frame, (MIN_PAUSE_S * sampleRate).toInt())
        val pauses = pauseCuts(samples.size, energies, quietLimit(energies), frame, minPause)
        val chunks = mutableListOf<IntRange>()
        var start = 0
        while (samples.size - start > max) {
            val windowStart = maxOf(start + 1, start + max - search)
            // Leave at least minTail for what follows. The loop runs only while more than
            // max remains and minTail < search, so the window never becomes empty.
            val windowEnd = minOf(start + max, samples.size - minTail).coerceAtLeast(windowStart + 1)
            val pause = pauses.lastOrNull { it in windowStart until windowEnd }
            val end = pause ?: quietestCut(samples, windowStart, windowEnd, frame)
            chunks += start until end
            start = end
        }
        chunks += start until samples.size
        return chunks
    }

    /**
     * The pieces of [split] that hold some sound. If none does, all of them, so a quiet
     * recording is still decoded as before.
     */
    fun pieces(samples: FloatArray, sampleRate: Int, maxS: Float = MAX_S): List<IntRange> {
        if (samples.size <= (maxS * sampleRate).toInt()) return listOf(samples.indices)
        val frame = frameLength(sampleRate)
        val energies = frameEnergies(samples, frame)
        val chunks = split(samples, sampleRate, energies, maxS)
        val heard = chunks.filter { chunk ->
            val first = chunk.first / frame
            val last = chunk.last / frame
            (first..last).any { energies[it] > SILENT_PIECE }
        }
        return heard.ifEmpty { chunks }
    }

    private fun frameLength(sampleRate: Int) = maxOf(1, (FRAME_S * sampleRate).toInt())

    private fun quietLimit(energies: DoubleArray): Double {
        if (energies.isEmpty()) return QUIET_FLOOR
        val sorted = energies.sortedArray()
        val loud = sorted[((sorted.size - 1) * LOUD_PERCENTILE).toInt()]
        return maxOf(QUIET_FLOOR, loud * QUIET_RATIO)
    }

    /** Middle sample of each quiet stretch at least [minPause] long. */
    private fun pauseCuts(size: Int, energies: DoubleArray, limit: Double, frame: Int, minPause: Int): List<Int> {
        val cuts = mutableListOf<Int>()
        var runStart = -1
        fun closeRun(endFrame: Int) {
            if (runStart < 0) return
            val from = runStart * frame
            val to = minOf(size, endFrame * frame)
            if (to - from >= minPause) cuts += from + (to - from) / 2
            runStart = -1
        }
        for (i in energies.indices) {
            if (energies[i] <= limit) {
                if (runStart < 0) runStart = i
            } else {
                closeRun(i)
            }
        }
        closeRun(energies.size)
        return cuts
    }

    private fun frameEnergies(samples: FloatArray, frame: Int): DoubleArray {
        val n = (samples.size + frame - 1) / frame
        return DoubleArray(n) { i ->
            val from = i * frame
            val to = minOf(samples.size, from + frame)
            var energy = 0.0
            for (j in from until to) energy += samples[j] * samples[j]
            energy / (to - from)
        }
    }

    /** Middle of the quietest [frame]-long window in [from, to); the later one wins a tie. */
    private fun quietestCut(samples: FloatArray, from: Int, to: Int, frame: Int): Int {
        var best = to
        var bestEnergy = Double.MAX_VALUE
        var pos = from
        while (pos + frame <= to) {
            var energy = 0.0
            for (i in pos until pos + frame) energy += samples[i] * samples[i]
            if (energy <= bestEnergy) {
                bestEnergy = energy
                best = pos + frame / 2
            }
            pos += frame
        }
        return best.coerceIn(from, to)
    }
}
