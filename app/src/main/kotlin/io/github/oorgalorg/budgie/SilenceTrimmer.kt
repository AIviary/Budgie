package io.github.oorgalorg.budgie

import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream

/**
 * Cuts the silence out of a whole recording with a [VoiceDetector] it is given
 * (docs/specs/03-live-transcription.md, "Silence trimming"), plus the range helpers the live
 * segmenter shares and the copy of the bundled VAD model.
 */
internal object SilenceTrimmer {
    const val WINDOW = 512

    private const val TAG = "Budgie"
    private const val ASSET = "silero_vad.onnx"

    @Volatile private var copiedModel: File? = null

    /**
     * The speech in [samples], padded by [Audio.PAD_S] and joined with [Audio.GAP_S] of silence;
     * null when the detector hears none. The last incomplete window is not fed: the native VAD
     * ignores it even on flush, and the padding reaches the end of the recording anyway.
     */
    fun trim(detector: VoiceDetector, samples: FloatArray): FloatArray? =
        trim(detector, samples.size) { from, dest, to, count -> System.arraycopy(samples, from, dest, to, count) }

    /**
     * The same from PCM16 as recorded: only a window at a time and the speech that is kept become
     * floats. Converting the whole recording first held it three times over (bytes, floats,
     * trimmed floats), about 96 MB for 10 minutes.
     */
    fun trim(detector: VoiceDetector, pcm: ByteArray): FloatArray? =
        trim(detector, pcm.size / 2) { from, dest, to, count ->
            for (i in 0 until count) dest[to + i] = Audio.pcmSample(pcm, from + i)
        }

    /** [copy] puts `count` samples of the recording, from sample `from`, into `dest` at `to`. */
    private inline fun trim(
        detector: VoiceDetector, total: Int, copy: (from: Int, dest: FloatArray, to: Int, count: Int) -> Unit,
    ): FloatArray? {
        detector.reset()
        val window = FloatArray(detector.windowSize)
        var at = 0
        while (at + window.size <= total) {
            copy(at, window, 0, window.size)
            detector.acceptWindow(window, 0)
            at += window.size
        }
        detector.flush()
        val segments = ArrayList<IntRange>()
        while (true) segments += detector.poll() ?: break
        val ranges = speechRanges(segments, total, Audio.samples(Audio.PAD_S))
        if (ranges.isEmpty()) return null
        val gap = Audio.samples(Audio.GAP_S)
        val joined = FloatArray(gap * (ranges.size - 1) + ranges.sumOf { it.last - it.first + 1 })
        var to = 0
        for (range in ranges) {
            val length = range.last - range.first + 1
            copy(range.first, joined, to, length)
            to += length + gap
        }
        return joined
    }

    /**
     * Each non-empty segment widened by [pad] on both sides and clamped to 0 until [total], in
     * order, merged where one starts at or before the sample after the previous one's end.
     */
    fun speechRanges(segments: List<IntRange>, total: Int, pad: Int): List<IntRange> {
        val widened = segments
            .filterNot(IntRange::isEmpty)
            .map { maxOf(0, it.first - pad)..minOf(total - 1, it.last + pad) }
            .filterNot(IntRange::isEmpty)
            .sortedBy(IntRange::first)
        val merged = ArrayList<IntRange>(widened.size)
        for (range in widened) {
            val previous = merged.lastOrNull()
            if (previous != null && range.first <= previous.last + 1) {
                merged[merged.size - 1] = previous.first..maxOf(previous.last, range.last)
            } else {
                merged += range
            }
        }
        return merged
    }

    /**
     * [ranges] of [samples] one after the other, with [gap] zeros between them. The ranges are
     * positions of a recording whose sample [origin] is samples[0] (the live segmenter lets go of
     * older audio).
     */
    fun joinRanges(samples: FloatArray, ranges: List<IntRange>, gap: Int, origin: Int = 0): FloatArray {
        if (ranges.isEmpty()) return FloatArray(0)
        var size = gap * (ranges.size - 1)
        for (range in ranges) size += range.last - range.first + 1
        val joined = FloatArray(size)
        var to = 0
        for ((i, range) in ranges.withIndex()) {
            if (i > 0) to += gap
            val length = range.last - range.first + 1
            System.arraycopy(samples, range.first - origin, joined, to, length)
            to += length
        }
        return joined
    }

    /**
     * The bundled VAD model as a file the native code can open, named after the install time so
     * an update brings its own copy. Null if it can't be copied: the recording is then used
     * untrimmed.
     */
    @Synchronized
    fun modelFile(ctx: Context): File? {
        // Checked again each time: the copy could have been deleted (storage cleared by hand).
        copiedModel?.takeIf(File::isFile)?.let { return it }
        return try {
            val name = "silero_vad-${installTime(ctx)}.onnx"
            copyAsset(File(ctx.filesDir, "vad"), name) { ctx.assets.open(ASSET) }.also { copiedModel = it }
        } catch (e: Exception) {
            Log.e(TAG, "Couldn't copy the VAD model", e)
            null
        }
    }

    private fun installTime(ctx: Context): Long {
        val packages = ctx.packageManager
        val info = if (Build.VERSION.SDK_INT >= 33) {
            packages.getPackageInfo(ctx.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION") packages.getPackageInfo(ctx.packageName, 0)
        }
        return info.lastUpdateTime
    }

    /**
     * [name] in [dir], written from [open] unless it is there already. Written to a temporary file,
     * synced to disk and renamed, so a copy cut short (even by a power loss) is never taken for the
     * model: the native loader isn't guarded and could end the process on a truncated file. Every
     * other file in [dir] (older copies, a `.tmp` left by a process that died) is deleted.
     */
    fun copyAsset(dir: File, name: String, open: () -> InputStream): File {
        val target = File(dir, name)
        if (!target.isFile) {
            if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Couldn't create $dir")
            val partial = File(dir, "$name.tmp")
            try {
                open().use { input ->
                    FileOutputStream(partial).use { output ->
                        input.copyTo(output)
                        output.fd.sync()
                    }
                }
                if (!partial.renameTo(target)) throw IOException("Couldn't rename $partial")
            } catch (e: Throwable) {
                partial.delete()
                throw e
            }
        }
        dir.listFiles()?.forEach { if (it.name != name) it.deleteRecursively() }
        return target
    }
}
