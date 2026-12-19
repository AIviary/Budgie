package com.evilknivel.phonewhisper

/**
 * Whisper reads at most 30 s at a time, and sherpa-onnx drops the rest of longer audio with only
 * a log line. Longer audio is cut into pieces of at most [MAX_S], each ending at the quietest
 * moment of its last [SEARCH_S], so a cut falls in a pause rather than in a word.
 */
object WhisperChunks {
    /** Below Whisper's 30 s, with room for the model's own padding. */
    const val MAX_S = 28f
    /** How far back from the limit a cut may move to find a pause. */
    const val SEARCH_S = 8f
    private const val FRAME_S = 0.05f

    /** Consecutive ranges covering [samples], each at most [MAX_S] long. */
    fun split(samples: FloatArray, sampleRate: Int): List<IntRange> {
        val max = (MAX_S * sampleRate).toInt()
        if (samples.size <= max) return listOf(samples.indices)
        val search = (SEARCH_S * sampleRate).toInt()
        val frame = maxOf(1, (FRAME_S * sampleRate).toInt())
        val chunks = mutableListOf<IntRange>()
        var start = 0
        while (samples.size - start > max) {
            val end = quietestCut(samples, start + max - search, start + max, frame)
            chunks += start until end
            start = end
        }
        chunks += start until samples.size
        return chunks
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
        return best
    }
}
