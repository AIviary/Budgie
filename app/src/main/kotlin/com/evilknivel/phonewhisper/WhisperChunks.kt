package com.evilknivel.phonewhisper

/**
 * Whisper Base drops the second sentence when the same speech returns later in a window longer
 * than a few seconds. sherpa-onnx also keeps only the first 30 s of longer audio. Audio is cut
 * into pieces of at most [MAX_S], each ending in a pause of at least [MIN_PAUSE_S] when one
 * falls in the last [SEARCH_S]. If that window has no such pause, the cut is the quietest
 * moment of the window, so a piece still stays below the limit.
 */
object WhisperChunks {
    /** Short enough that Whisper Base still returns the second sentence of this recording. */
    const val MAX_S = 7f
    /** How far back from the limit a cut may move to find a pause. */
    const val SEARCH_S = 3f
    /** A stretch this quiet counts as a pause. Shorter dips inside a sentence are ignored. */
    const val MIN_PAUSE_S = 0.5f
    private const val FRAME_S = 0.05f
    /** A frame is quiet when its energy is at most this share of the loudest frame. */
    private const val QUIET_RATIO = 0.05
    private const val QUIET_FLOOR = 1e-8

    /** Consecutive ranges covering [samples], each at most [MAX_S] long. */
    fun split(samples: FloatArray, sampleRate: Int): List<IntRange> {
        val max = (MAX_S * sampleRate).toInt()
        if (samples.size <= max) return listOf(samples.indices)
        val search = (SEARCH_S * sampleRate).toInt()
        val frame = maxOf(1, (FRAME_S * sampleRate).toInt())
        val minPause = maxOf(frame, (MIN_PAUSE_S * sampleRate).toInt())
        val pauses = pauseCuts(samples, frame, minPause)
        val chunks = mutableListOf<IntRange>()
        var start = 0
        while (samples.size - start > max) {
            val windowStart = maxOf(start + 1, start + max - search)
            val windowEnd = start + max
            val pause = pauses.lastOrNull { it in windowStart until windowEnd }
            val end = pause ?: quietestCut(samples, windowStart, windowEnd, frame)
            chunks += start until end
            start = end
        }
        chunks += start until samples.size
        return chunks
    }

    /** Middle sample of each quiet stretch at least [minPause] long. */
    private fun pauseCuts(samples: FloatArray, frame: Int, minPause: Int): List<Int> {
        val energies = frameEnergies(samples, frame)
        val loudest = energies.maxOrNull() ?: 0.0
        val limit = maxOf(QUIET_FLOOR, loudest * QUIET_RATIO)
        val cuts = mutableListOf<Int>()
        var runStart = -1
        fun closeRun(endFrame: Int) {
            if (runStart < 0) return
            val from = runStart * frame
            val to = minOf(samples.size, endFrame * frame)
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
