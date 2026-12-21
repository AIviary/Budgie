package io.github.oorgalorg.budgie

import android.content.Context
import androidx.core.content.edit
import okhttp3.Call
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/** A single file of a model that is published as loose files instead of a tar.bz2 archive. */
data class ModelFile(val name: String, val size: Long, val sha256: String)

/**
 * [archive] is the install dir name under files/models/. Models without [files] are fetched as
 * `<archive>.tar.bz2` from the sherpa-onnx release; models with [files] download each file from
 * [baseUrl] (pinned to a commit) and verify its SHA-256, which is faster than decoding bz2 on the
 * phone. [sizeMb] is the space the installed model takes; [languages] is shown in the list.
 * Order is the order in the list: English-only models, then multilingual ones.
 */
data class Model(
    val name: String,
    val archive: String,
    val sizeMb: Int,
    val quality: String,
    val languages: String,
    /** No longer offered for download; shown only while installed, so it can be used or deleted. */
    val legacy: Boolean = false,
    val baseUrl: String? = null,
    val files: List<ModelFile> = emptyList(),
    /** SHA-256 of `<archive>.tar.bz2`, for models without [files]. */
    val archiveSha256: String? = null,
    /** How sherpa-onnx loads it; an installed catalog model is configured by this, not by guessing. */
    val family: ModelFamily,
)

/** The model kinds Budgie can configure (see [LocalTranscriber.detectModelConfig]). */
enum class ModelFamily { NEMO_CTC, NEMO_TRANSDUCER, WHISPER, MOONSHINE }

private const val HF = "https://huggingface.co"

val MODEL_CATALOG = listOf(
    Model("Parakeet 110M", "sherpa-onnx-nemo-parakeet_tdt_ctc_110m-en-36000-int8",
        132, "★★★ Best value", "English only",
        archiveSha256 = "17f945007b52ccd8b7200ffc7c5652e9e8e961dfdf479cefcabd06cf5703630b",
        family = ModelFamily.NEMO_CTC),
    Model("Moonshine Tiny", "sherpa-onnx-moonshine-tiny-en-int8",
        124, "★★☆ Fast", "English only",
        baseUrl = "$HF/csukuangfj/sherpa-onnx-moonshine-tiny-en-int8/resolve/bf2b762c076d8ea61e2af0b3851c9564fb77552e",
        files = listOf(
            ModelFile("preprocess.onnx", 6_800_738, "f33addce61a143460fe753b5ee5b7db255e5140b5b779c065b94f6c83ff0bf4e"),
            ModelFile("encode.int8.onnx", 18_249_187, "8774dfba578de027ec6595c2c654a0836434489bc963a0db124a7f181f571acb"),
            ModelFile("uncached_decode.int8.onnx", 53_216_096, "216737000dd5881a17aa043f6bbd286add33e4c3b0ae257153e2ec15438bdc41"),
            ModelFile("cached_decode.int8.onnx", 45_264_830, "2aff28bba6a03d8dcf5c9feac45462629bae37317442299f28115ad09da773f6"),
            ModelFile("tokens.txt", 436_688, "1165c2aeb9f72f457a83be2d459a09054f27490acd9b41bd43794dfd25e296ea"),
        ),
        family = ModelFamily.MOONSHINE),
    Model("Whisper Base", "sherpa-onnx-whisper-base",
        161, "★★★ Many languages", "99 languages",
        baseUrl = "$HF/csukuangfj/sherpa-onnx-whisper-base/resolve/bb53ee204431c90d314c1cc08d28d23e5b7927cc",
        files = listOf(
            ModelFile("base-encoder.int8.onnx", 29_120_534, "0b8fb1304b6109976038efff5ace81720e00386f3ff6b54ee8c75291ca0a1e11"),
            ModelFile("base-decoder.int8.onnx", 130_672_026, "9759d217388a01b3a4c7c15533201067b48ae819c4daafc8624e64b9409dc02d"),
            ModelFile("base-tokens.txt", 816_730, "b34b360dbb493e781e479794586d661700670d65564001f23024971d1f2fa126"),
        ),
        family = ModelFamily.WHISPER),
    Model("Whisper Small", "sherpa-onnx-whisper-small",
        375, "★★★★ Many languages", "99 languages",
        baseUrl = "$HF/csukuangfj/sherpa-onnx-whisper-small/resolve/8f3c18b358db4d1f2fc1eae49d75cd20989e4309",
        files = listOf(
            ModelFile("small-encoder.int8.onnx", 112_442_483, "4cbe7b22fa9026b843b60a68640c747de05bafb1a11b57edc0e66c232d9f33a9"),
            ModelFile("small-decoder.int8.onnx", 262_226_114, "acad50b5c782696e91b55914cc5ab4f756f1532f76e22aa6fc615f39fb69a8ee"),
            ModelFile("small-tokens.txt", 816_730, "b34b360dbb493e781e479794586d661700670d65564001f23024971d1f2fa126"),
        ),
        family = ModelFamily.WHISPER),
    Model("Parakeet 0.6B", "sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8",
        671, "★★★★ Best quality", "25 European languages",
        baseUrl = "$HF/csukuangfj/sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8/resolve/2bda32ec70b097a55adaa07d9a7173915b43cc78",
        files = listOf(
            ModelFile("encoder.int8.onnx", 652_184_281, "acfc2b4456377e15d04f0243af540b7fe7c992f8d898d751cf134c3a55fd2247"),
            ModelFile("decoder.int8.onnx", 11_845_275, "179e50c43d1a9de79c8a24149a2f9bac6eb5981823f2a2ed88d655b24248db4e"),
            ModelFile("joiner.int8.onnx", 6_355_277, "3164c13fc2821009440d20fcb5fdc78bff28b4db2f8d0f0b329101719c0948b3"),
            ModelFile("tokens.txt", 93_939, "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d"),
        ),
        family = ModelFamily.NEMO_TRANSDUCER),
    Model("Parakeet Ultra", "sherpa-onnx-parakeet-ultra-int8",
        630, "★★★★★ Most accurate", "25 European languages",
        baseUrl = "$HF/mldecode/parakeet-ultra-onnx-int8/resolve/3282a6e32885b431c1543d58c7710e6e3412eac0",
        files = listOf(
            ModelFile("encoder.int8.onnx", 611_879_344, "181382735a719c75076d13658dc4418de4b566aef39935ca0f8f55da16928f4e"),
            ModelFile("decoder.int8.onnx", 12_257_685, "0ba8ace2de04bb2d9a6b20ed2d67138c23df4a385f268438df0ff200502de77a"),
            ModelFile("joiner.int8.onnx", 5_281_747, "20ae4350c2484ba607d94f08ef25ae3ead762d8aaf70753758ffcc504e255ebb"),
            ModelFile("tokens.txt", 93_939, "d58544679ea4bc6ac563d1f545eb7d474bd6cfa467f0a6e2c1dc1c7d37e3c35d"),
        ),
        family = ModelFamily.NEMO_TRANSDUCER),
    // Replaced by the multilingual Whisper Base; listed only while still installed.
    Model("Whisper Base (English, older)", "sherpa-onnx-whisper-base.en",
        161, "★★★", "English only", legacy = true,
        baseUrl = "$HF/csukuangfj/sherpa-onnx-whisper-base.en/resolve/59eea950fc76df2453efb57e6c0fd334548e8ffe",
        files = listOf(
            ModelFile("base.en-encoder.int8.onnx", 29_120_534, "ef6b936f4c9b1d90a3b68634b60c4ed8576b26172b33c2535ec0e933c9edb823"),
            ModelFile("base.en-decoder.int8.onnx", 130_669_978, "f7162ad6db2dbef16cfaeaa7f945b9d7dd9c1b8d472f6aca82f2273d185e4d41"),
            ModelFile("base.en-tokens.txt", 835_554, "306cd27f03c1a714eca7108e03d66b7dc042abe8c258b44c199a7ed9838dd930"),
        ),
        family = ModelFamily.WHISPER),
)

sealed class DownloadState {
    data class Downloading(val progress: Float) : DownloadState()
    object Extracting : DownloadState()
    object Done : DownloadState()
    data class Error(val message: String) : DownloadState()
    object Cancelled : DownloadState()
}

/** Thrown inside a download that [ModelDownloader.cancel] stopped. */
class DownloadCancelledException : IOException("Download cancelled")

/**
 * Downloads run on background threads and outlive the activity that started them. Their state is
 * kept here, so a new screen can show progress via [state] and [addListener], and a second
 * download of the same model is refused while one is running.
 */
object ModelDownloader {
    private const val BASE_URL =
        "https://github.com/k2-fsa/sherpa-onnx/releases/download/asr-models"

    /** Written as the last step of an install; a model dir without it was interrupted. */
    const val INSTALLED_MARKER = ".installed"

    private val stateLock = Any()
    private val active = ConcurrentHashMap<String, DownloadState>()
    private val running = ConcurrentHashMap.newKeySet<String>()
    private val listeners = CopyOnWriteArrayList<(Model, DownloadState) -> Unit>()
    /** Archives whose download was cancelled; checked between chunks and archive entries. */
    private val cancelled = ConcurrentHashMap.newKeySet<String>()
    /** The HTTP request each download is reading, so a cancel stops a stalled read at once. */
    private val calls = ConcurrentHashMap<String, Call>()

    fun modelDir(ctx: Context, model: Model) =
        File(LocalTranscriber.modelsDir(ctx), model.archive)

    /** Installs from before the marker existed count if all model files are there. */
    fun isInstalled(ctx: Context, model: Model): Boolean {
        val dir = modelDir(ctx, model)
        return File(dir, INSTALLED_MARKER).exists() || (dir.isDirectory && LocalTranscriber.hasModelFiles(dir))
    }

    /** Current state of a running download, or null if none is running. */
    fun state(model: Model): DownloadState? = active[model.archive]

    /** Why each model's last download failed; see [lastError]. */
    private val lastErrors = ConcurrentHashMap<String, String>()

    /**
     * The message of [model]'s last failed download, until its next download starts. Kept here
     * because a screen may be closed when the download fails, or rebuilt afterwards.
     */
    fun lastError(model: Model): String? = lastErrors[model.archive]

    /** Snapshot of all reserved or running downloads. */
    fun activeDownloads(): Map<String, DownloadState> = active.toMap()

    /** Reserve a download slot before the foreground service starts. Returns false if already active. */
    fun reserve(model: Model): Boolean = synchronized(stateLock) {
        if (active.containsKey(model.archive)) return false
        cancelled.remove(model.archive)
        lastErrors.remove(model.archive)
        active[model.archive] = DownloadState.Downloading(0f)
        true
    }

    /** Release an unstarted reservation. Has no effect once [download] is running. */
    fun cancelReservation(model: Model) {
        synchronized(stateLock) {
            if (model.archive !in running) { active.remove(model.archive); cancelled.remove(model.archive) }
        }
    }

    /** See [selectWhenDone]. */
    private var pendingSelection: String? = null

    /**
     * The user started [model]'s download in order to use it: make it the selected model once it is
     * installed. [download] does that itself before it reports [DownloadState.Done], so it works
     * with every screen closed, and [DownloadService] then loads it. Only the latest request
     * counts; a failed or cancelled download drops its request.
     */
    fun selectWhenDone(model: Model) = synchronized(stateLock) { pendingSelection = model.archive }

    /** The archive [selectWhenDone] was last called for, while its download is still running. */
    fun pendingSelection(): String? = synchronized(stateLock) { pendingSelection }

    /** The user picked an installed model instead: a running download no longer takes the selection. */
    fun clearPendingSelection() = synchronized(stateLock) { pendingSelection = null }

    /** A download of [archive] ended: true if it was the one to select, which is then forgotten. */
    internal fun takePendingSelection(archive: String): Boolean = synchronized(stateLock) {
        (pendingSelection == archive).also { if (it) pendingSelection = null }
    }

    /** Listeners are called on a background thread. */
    fun addListener(listener: (Model, DownloadState) -> Unit) { listeners += listener }
    fun removeListener(listener: (Model, DownloadState) -> Unit) { listeners -= listener }

    /**
     * Tell every listener. One that throws is logged: on the download thread its exception would
     * fail the download, or, for the final state, end the process.
     */
    private fun notifyListeners(model: Model, state: DownloadState) {
        for (listener in listeners) {
            runCatching { listener(model, state) }
                .onFailure { android.util.Log.e("ModelDownloader", "A download listener failed", it) }
        }
    }

    /** Start downloading and installing [model]. Returns false if it is already downloading. */
    fun download(ctx: Context, model: Model): Boolean {
        val cancelledEarly = synchronized(stateLock) {
            if (model.archive in running) return false
            if (cancelled.remove(model.archive)) {
                active.remove(model.archive)
                true
            } else {
                running.add(model.archive)
                lastErrors.remove(model.archive)
                active.putIfAbsent(model.archive, DownloadState.Downloading(0f))
                false
            }
        }
        if (cancelledEarly) {
            takePendingSelection(model.archive)
            notifyListeners(model, DownloadState.Cancelled)
            return false
        }
        val appCtx = ctx.applicationContext
        // Only report download progress when the whole percentage changes, not per 16 KB chunk.
        var lastPercent = -1
        val onState: (DownloadState) -> Unit = { state ->
            val percent = (state as? DownloadState.Downloading)?.let { (it.progress * 100).toInt() }
            if (percent == null || percent != lastPercent) {
                percent?.let { lastPercent = it }
                if (state is DownloadState.Downloading || state is DownloadState.Extracting) {
                    active[model.archive] = state
                }
                notifyListeners(model, state)
            }
        }
        try {
            Thread {
                val result = try {
                    if (model.files.isEmpty()) downloadArchive(appCtx, model, onState)
                    else downloadFiles(appCtx, model, onState)
                    DownloadState.Done
                } catch (e: Exception) {
                    // A cancelled call fails with its own IOException ("Canceled"), not ours.
                    if (model.archive in cancelled) DownloadState.Cancelled
                    else DownloadState.Error(e.message ?: "Unknown error")
                } finally {
                    synchronized(stateLock) {
                        running.remove(model.archive)
                        active.remove(model.archive)
                        cancelled.remove(model.archive)
                        calls.remove(model.archive)
                    }
                }
                if (result is DownloadState.Error) lastErrors[model.archive] = result.message
                // Before the listeners hear of it, so they all see the new selection.
                if (takePendingSelection(model.archive) && result is DownloadState.Done) {
                    Prefs.of(appCtx).edit { putString(Prefs.MODEL_NAME, model.archive) }
                }
                onState(result)
            }.start()
        } catch (t: Throwable) {
            synchronized(stateLock) {
                running.remove(model.archive)
                active.remove(model.archive)
            }
            throw t
        }
        return true
    }

    fun activeCount() = active.size

    /** Stop a running download; it ends with [DownloadState.Cancelled] and leaves nothing on disk. */
    fun cancel(model: Model) {
        synchronized(stateLock) {
            if (!active.containsKey(model.archive)) return
            // A reservation whose thread hasn't started yet: [download] sees the mark and refuses.
            cancelled += model.archive
        }
        calls[model.archive]?.cancel()
    }

    fun cancelAll() = MODEL_CATALOG.filter { active.containsKey(it.archive) }.forEach(::cancel)

    private fun checkCancelled(archive: String) {
        if (archive in cancelled) throw DownloadCancelledException()
    }

    /**
     * Delete files the recognizer doesn't load: full-precision copies next to the int8 files and
     * test recordings. Whisper Base shrinks from 433 MB to 161 MB this way.
     */
    fun pruneUnusedFiles(dir: File) {
        val used = LocalTranscriber.usedFiles(dir) ?: return
        val keep = used.map { it.canonicalFile }.toSet()
        dir.listFiles()?.forEach { file ->
            if (file.name != INSTALLED_MARKER && file.canonicalFile !in keep) file.deleteRecursively()
        }
    }

    /**
     * Prune installs made before [pruneUnusedFiles] existed, and delete what downloads that were
     * killed (the process ended, the phone restarted) left behind: their staging folder and
     * archive, up to several hundred MB that nothing else removes. Cheap when there is nothing to do.
     */
    fun pruneInstalled(ctx: Context) {
        for (model in MODEL_CATALOG) {
            if (isInstalled(ctx, model) && state(model) == null) pruneUnusedFiles(modelDir(ctx, model))
        }
        val leftovers = File(ctx.filesDir, STAGING_DIR).listFiles().orEmpty().map { it to it.name } +
            ctx.cacheDir.listFiles { f -> f.name.endsWith(ARCHIVE_SUFFIX) }.orEmpty().map { it to it.name.removeSuffix(ARCHIVE_SUFFIX) }
        for ((file, archive) in leftovers) {
            // Under the lock a download can't be reserved meanwhile, and a reserved one is skipped.
            synchronized(stateLock) { if (!active.containsKey(archive)) file.deleteRecursively() }
        }
    }

    /** Delete an installed model. Refused (false) while it is downloading. */
    fun delete(ctx: Context, model: Model): Boolean {
        if (active.containsKey(model.archive)) return false
        return modelDir(ctx, model).deleteRecursively()
    }

    private const val STAGING_DIR = "model-downloads"
    private const val ARCHIVE_SUFFIX = ".tar.bz2"

    private fun stagingDir(ctx: Context, model: Model) =
        File(ctx.filesDir, "$STAGING_DIR/${model.archive}")

    private fun downloadArchive(ctx: Context, model: Model, onState: (DownloadState) -> Unit) {
        val url = "$BASE_URL/${model.archive}.tar.bz2"
        val tmpFile = File(ctx.cacheDir, "${model.archive}$ARCHIVE_SUFFIX")
        val staging = stagingDir(ctx, model)
        try {
            val sha = downloadFile(model.archive, url, tmpFile) { done, total ->
                if (total > 0) onState(DownloadState.Downloading(done.toFloat() / total))
            }
            val expected = requireNotNull(model.archiveSha256) { "No checksum for ${model.name}" }
            if (!sha.equals(expected, ignoreCase = true)) throw IOException("Checksum mismatch for ${model.archive}.tar.bz2")
            onState(DownloadState.Extracting)
            staging.deleteRecursively()
            extractTarBz2(tmpFile, staging) { checkCancelled(model.archive) }
            checkCancelled(model.archive)
            installArchive(staging, model.archive, modelDir(ctx, model))
        } finally {
            tmpFile.delete()
            staging.deleteRecursively()
        }
    }

    /**
     * Move the model dir extracted into [staging] (the archive's top-level dir [archive]) to
     * [target], marking it installed. The move is a rename, so [target] is either complete or absent.
     */
    fun installArchive(staging: File, archive: String, target: File) {
        val extracted = File(staging, archive).takeIf { it.isDirectory } ?: staging
        if (!LocalTranscriber.hasModelFiles(extracted)) throw IOException("Archive contains no usable model")
        pruneUnusedFiles(extracted)
        File(extracted, INSTALLED_MARKER).createNewFile()
        moveIntoPlace(extracted, target)
    }

    /** Download loose files into a staging dir (outside models/) and move it into place once all hashes match. */
    private fun downloadFiles(ctx: Context, model: Model, onState: (DownloadState) -> Unit) {
        val baseUrl = requireNotNull(model.baseUrl) { "No download URL for ${model.name}" }
        val staging = stagingDir(ctx, model)
        staging.deleteRecursively()
        staging.mkdirs()
        try {
            val total = model.files.sumOf { it.size }
            var finished = 0L
            for (file in model.files) {
                val sha = downloadFile(model.archive, "$baseUrl/${file.name}", File(staging, file.name)) { done, _ ->
                    onState(DownloadState.Downloading((finished + done).toFloat() / total))
                }
                if (!sha.equals(file.sha256, ignoreCase = true))
                    throw IOException("Checksum mismatch for ${file.name}")
                finished += file.size
            }
            checkCancelled(model.archive)
            File(staging, INSTALLED_MARKER).createNewFile()
            moveIntoPlace(staging, modelDir(ctx, model))
        } finally {
            staging.deleteRecursively()
        }
    }

    private fun moveIntoPlace(source: File, target: File) {
        target.parentFile?.mkdirs()
        target.deleteRecursively()
        if (!source.renameTo(target)) throw IOException("Couldn't move the model into place")
    }

    /** Download [url] to [dest], reporting (bytes so far, content length). Returns the SHA-256 hex of the body. */
    private fun downloadFile(archive: String, url: String, dest: File, onProgress: (Long, Long) -> Unit): String {
        checkCancelled(archive)
        val call = Http.client.newCall(Request.Builder().url(url).build())
        calls[archive] = call
        // A cancel between the check above and the line before would otherwise be missed.
        checkCancelled(archive)
        call.execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body
            val total = body.contentLength()
            return body.byteStream().use { src ->
                FileOutputStream(dest).use { dst ->
                    copyWithSha256(src, dst, isCancelled = { archive in cancelled }) { onProgress(it, total) }
                }
            }
        }
    }
    /** Copy [src] to [dst], reporting bytes copied so far. Returns the lowercase SHA-256 hex of the data. */
    fun copyWithSha256(
        src: InputStream, dst: OutputStream, isCancelled: () -> Boolean = { false }, onProgress: (Long) -> Unit = {},
    ): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buf = ByteArray(16384)
        var copied = 0L
        var n: Int
        while (src.read(buf).also { n = it } != -1) {
            if (isCancelled()) throw DownloadCancelledException()
            dst.write(buf, 0, n)
            digest.update(buf, 0, n)
            copied += n
            onProgress(copied)
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** Extract tar.bz2 to outDir. Validates paths to prevent traversal. */
    fun extractTarBz2(archive: File, outDir: File, checkCancelled: () -> Unit = {}) {
        outDir.mkdirs()
        val root = outDir.canonicalPath
        // The file stream has a use of its own: the bz2 reader's constructor reads the header and can throw.
        FileInputStream(archive).use { file ->
            TarArchiveInputStream(BZip2CompressorInputStream(BufferedInputStream(file))).use { tar ->
                generateSequence { tar.nextEntry }.forEach { entry ->
                    checkCancelled()
                    val dest = File(outDir, entry.name)
                    val destPath = dest.canonicalPath
                    require(destPath == root || destPath.startsWith(root + File.separator)) {
                        "Path traversal: ${entry.name}"
                    }
                    if (entry.isDirectory) dest.mkdirs()
                    else {
                        dest.parentFile?.mkdirs()
                        FileOutputStream(dest).use { tar.copyTo(it) }
                    }
                }
            }
        }
    }
}
