package io.github.oorgalorg.budgie

import android.content.Context
import java.io.File
import java.io.InputStream

// PR 3 (docs/specs/03-live-transcription.md, "Silence trimming" and "The model file"): written from
// the description. Only the interface is left here; bodies are TODO("PR 3").

/** Cuts the silence out of a whole recording with a [VoiceDetector] it is given. */
internal object SilenceTrimmer {
    const val WINDOW = 512

    fun trim(detector: VoiceDetector, samples: FloatArray): FloatArray? = TODO("PR 3")

    fun speechRanges(segments: List<IntRange>, total: Int, pad: Int): List<IntRange> = TODO("PR 3")

    fun joinRanges(samples: FloatArray, ranges: List<IntRange>, gap: Int): FloatArray = TODO("PR 3")

    fun modelFile(ctx: Context): File? = TODO("PR 3")

    fun copyAsset(dir: File, name: String, open: () -> InputStream): File = TODO("PR 3")
}
