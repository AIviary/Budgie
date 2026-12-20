package io.github.oorgalorg.budgie

import android.content.Context
import android.util.Log
import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig
import java.io.File

/**
 * Cuts silence out of a recording with Silero VAD before it is transcribed: local models get less
 * audio to decode, cloud requests get smaller, and models can't invent text for silent stretches.
 * Speech keeps [Audio.PAD_S] of context on both sides, and segments are joined with [Audio.GAP_S].
 * Not thread-safe.
 */
class SilenceTrimmer private constructor(private val vad: Vad) {

    private val windowBuf = FloatArray(WINDOW)

    /** The speech parts of 16 kHz [samples], or null if there is no speech at all. */
    fun trim(samples: FloatArray): FloatArray? {
        vad.reset()
        var i = 0
        while (i + WINDOW <= samples.size) {
            samples.copyInto(windowBuf, 0, i, i + WINDOW)
            vad.acceptWaveform(windowBuf)
            i += WINDOW
        }
        if (i < samples.size) vad.acceptWaveform(samples.copyOfRange(i, samples.size))
        vad.flush()

        val segments = mutableListOf<IntRange>()
        while (!vad.empty()) {
            val segment = vad.front()
            segments += segment.start until segment.start + segment.samples.size
            vad.pop()
        }
        val ranges = speechRanges(segments, samples.size, Audio.samples(Audio.PAD_S))
        if (ranges.isEmpty()) return null
        return joinRanges(samples, ranges, Audio.samples(Audio.GAP_S))
    }

    fun release() = vad.release()

    companion object {
        private const val TAG = "SilenceTrimmer"
        internal const val WINDOW = 512
        private const val ASSET = "silero_vad.onnx"
        private val copyLock = Any()
        /** The copy [modelFile] made, so later calls don't touch the file system. */
        @Volatile private var cachedModel: File? = null

        fun create(modelFile: File?): SilenceTrimmer? = createVad(modelFile)?.let(::SilenceTrimmer)

        /**
         * A Silero VAD with the app's settings, or null without [modelFile]. It reports a speech
         * segment once a pause of [minSilence] seconds follows it. After 30 s of speech it gets
         * stricter, so that shorter pauses end the segment.
         */
        fun createVad(modelFile: File?, minSilence: Float = 0.5f): Vad? = if (modelFile == null) null else try {
            val config = VadModelConfig(
                sileroVadModelConfig = SileroVadModelConfig(
                    model = modelFile.absolutePath,
                    // A little more sensitive than the default, so quiet words aren't cut.
                    threshold = 0.4f,
                    minSilenceDuration = minSilence,
                    minSpeechDuration = 0.1f,
                    windowSize = WINDOW,
                    maxSpeechDuration = 30f,
                ),
                sampleRate = Audio.SAMPLE_RATE,
                numThreads = 1,
            )
            Vad(assetManager = null, config = config)
        } catch (e: Throwable) {
            Log.e(TAG, "Could not load VAD: ${e.message}")
            null
        }

        /**
         * The bundled Silero model, copied out of the APK (the VAD loads files by path), or null if
         * that failed. The copy is named after the install time, so an app update brings its own
         * model, and older copies are deleted.
         */
        fun modelFile(ctx: Context): File? = synchronized(copyLock) {
            cachedModel?.takeIf { it.isFile }?.let { return it }
            try {
                @Suppress("DEPRECATION")
                val installed = ctx.packageManager.getPackageInfo(ctx.packageName, 0).lastUpdateTime
                copyAsset(File(ctx.filesDir, "vad"), "silero_vad-$installed.onnx") { ctx.assets.open(ASSET) }
                    .also { cachedModel = it }
            } catch (e: Exception) {
                Log.e(TAG, "Could not copy the VAD model: ${e.message}")
                null
            }
        }

        /**
         * [dir]/[name], written from [open] unless it is already there. Written to a temporary
         * file first and renamed, so a half-written copy is never used; other files are deleted.
         */
        internal fun copyAsset(dir: File, name: String, open: () -> java.io.InputStream): File {
            val file = File(dir, name)
            if (file.isFile) return file
            if (!dir.isDirectory && !dir.mkdirs()) throw java.io.IOException("Cannot create $dir")
            dir.listFiles()?.forEach { if (it.name != name) it.delete() }
            val tmp = File(dir, "$name.tmp")
            try {
                open().use { src -> tmp.outputStream().use { src.copyTo(it) } }
                if (!tmp.renameTo(file)) throw java.io.IOException("Cannot rename $tmp")
            } finally {
                tmp.delete()
            }
            return file
        }

        /** Widen each speech segment by [pad] samples, clamp to [0, total) and merge overlaps. */
        fun speechRanges(segments: List<IntRange>, total: Int, pad: Int): List<IntRange> {
            val merged = mutableListOf<IntRange>()
            for (s in segments.sortedBy { it.first }) {
                if (s.isEmpty()) continue
                val r = maxOf(0, s.first - pad)..minOf(total - 1, s.last + pad)
                val last = merged.lastOrNull()
                if (last != null && r.first <= last.last + 1) merged[merged.size - 1] = last.first..maxOf(last.last, r.last)
                else merged += r
            }
            return merged
        }

        /** Concatenate [ranges] of [samples] with [gap] samples of silence between them. */
        fun joinRanges(samples: FloatArray, ranges: List<IntRange>, gap: Int): FloatArray {
            val size = ranges.sumOf { it.last - it.first + 1 } + gap * (ranges.size - 1).coerceAtLeast(0)
            val out = FloatArray(size)
            var pos = 0
            ranges.forEachIndexed { index, r ->
                if (index > 0) pos += gap
                samples.copyInto(out, pos, r.first, r.last + 1)
                pos += r.last - r.first + 1
            }
            return out
        }
    }
}
