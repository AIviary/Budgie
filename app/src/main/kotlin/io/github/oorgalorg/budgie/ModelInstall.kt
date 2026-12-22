package io.github.oorgalorg.budgie

import android.system.Os
import android.system.OsConstants
import android.util.Log
import org.apache.commons.compress.archivers.tar.TarArchiveEntry
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.archivers.tar.TarConstants
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.concurrent.atomic.AtomicLong

// docs/specs/04-models-and-downloads.md, "Staging layout", "Extracting", "Installing",
// "Cleaning up" and "Space needed".

/** Written, and synced, as the last step of an install; a model folder without it was interrupted. */
const val INSTALLED_MARKER = ".installed"

/** Space a download leaves free on top of what it needs, so it never fills the phone to the last byte. */
const val SPACE_MARGIN_BYTES = 50_000_000L

/**
 * How long pruneInstalled keeps a paused download's staging folder after its last attempt (the
 * newest time in the folder): long enough to come back to, short enough not to hold space forever.
 */
const val PARTIAL_KEEP_MS = 7L * 24 * 60 * 60 * 1000

private const val INSTALL_TAG = "ModelInstall"

/** `files/model-downloads`: one staging root per model being downloaded or paused. */
internal fun stagingParent(filesDir: File) = File(filesDir, "model-downloads")

internal fun stagingRoot(filesDir: File, model: Model) = File(stagingParent(filesDir), model.archive)

/** `files/model-trash`, next to `files/models`: folders wait here, renamed, until they are deleted. */
internal fun trashDir(filesDir: File) = File(filesDir, "model-trash")

private val trashSerial = AtomicLong()

/**
 * Renames [dir] into the trash under [filesDir], so it is gone from its place at once; the
 * caller deletes what this returns, outside any lock. Null when the rename failed.
 */
internal fun moveToTrash(filesDir: File, dir: File): File? {
    val trash = trashDir(filesDir)
    if (!trash.isDirectory && !trash.mkdirs()) return null
    val slot = File(trash, "${dir.name}-${System.currentTimeMillis()}-${trashSerial.incrementAndGet()}")
    return slot.takeIf { dir.renameTo(it) }
}

/**
 * Copy [src] to [dst] and hash it. Checks [isCancelled] before each chunk; a body that would pass
 * [maxBytes] throws DownloadException(Damaged) before the excess is written. Returns the lowercase
 * SHA-256 hex.
 */
fun copyWithSha256(
    src: InputStream,
    dst: OutputStream,
    isCancelled: () -> Boolean = { false },
    maxBytes: Long = Long.MAX_VALUE,
    onProgress: (Long) -> Unit = {},
): String {
    val sha = MessageDigest.getInstance("SHA-256")
    val buffer = ByteArray(FETCH_CHUNK)
    var copied = 0L
    while (true) {
        if (isCancelled()) throw DownloadCancelledException()
        val n = src.read(buffer)
        if (n < 0) break
        if (copied + n > maxBytes) throw DownloadException(DownloadFailure.Damaged)
        dst.write(buffer, 0, n)
        sha.update(buffer, 0, n)
        copied += n
        onProgress(copied)
    }
    return toHex(sha.digest())
}

/** Extract a tar.bz2 into [outDir]: no path outside it, links and special entries skipped, a cancel checked per chunk. */
fun extractTarBz2(archive: File, outDir: File, checkCancelled: () -> Unit = {}) {
    if (!outDir.isDirectory && !outDir.mkdirs()) throw IOException("Can't create ${outDir.name}")
    val root = outDir.canonicalFile
    val inside = root.path + File.separator
    // The file stream is closed by itself: the bz2 reader's constructor reads the header and may throw.
    FileInputStream(archive).use { raw ->
        val tar = damagedIfUnreadable { TarArchiveInputStream(BZip2CompressorInputStream(BufferedInputStream(raw, FETCH_CHUNK))) }
        tar.use {
            val buffer = ByteArray(FETCH_CHUNK)
            while (true) {
                checkCancelled()
                val entry: TarArchiveEntry = damagedIfUnreadable<TarArchiveEntry?> { tar.nextEntry } ?: break
                val dest = File(root, entry.name).canonicalFile
                if (dest != root && !dest.path.startsWith(inside)) throw UnsafeArchiveEntry(entry.name)
                when {
                    entry.isDirectory -> if (!dest.isDirectory && !dest.mkdirs()) throw IOException("Can't create ${entry.name}")
                    // By the type flag: isFile() also holds for FIFOs and devices.
                    entry.linkFlag == TarConstants.LF_NORMAL || entry.linkFlag == TarConstants.LF_OLDNORM ->
                        writeEntry(tar, dest, buffer, checkCancelled)
                    else -> Log.w(INSTALL_TAG, "Skipped archive entry ${entry.name} (type ${entry.linkFlag.toInt().toChar()})")
                }
            }
        }
    }
}

private fun writeEntry(tar: TarArchiveInputStream, dest: File, buffer: ByteArray, checkCancelled: () -> Unit) {
    dest.parentFile?.let { if (!it.isDirectory && !it.mkdirs()) throw IOException("Can't create ${it.name}") }
    FileOutputStream(dest).use { out ->
        while (true) {
            checkCancelled()
            val n = damagedIfUnreadable { tar.read(buffer) }
            if (n < 0) break
            out.write(buffer, 0, n)
        }
        out.fd.sync()
    }
}

/** Reading the archive: a format error means the file isn't the archive it should be. */
private inline fun <T> damagedIfUnreadable(read: () -> T): T = try {
    read()
} catch (e: IOException) {
    throw DownloadException(DownloadFailure.Damaged, e)
} catch (e: IllegalArgumentException) {
    throw DownloadException(DownloadFailure.Damaged, e)
}

/**
 * Install the model folder in [staging] (`staging/<archive>`, else [staging] itself) as [target]:
 * check, prune, mark, rename. A broken old [target] goes to the trash first.
 */
fun installArchive(staging: File, archive: String, target: File) {
    val nested = File(staging, archive)
    installFolder(if (nested.isDirectory) nested else staging, archive, target)
}

/**
 * The install shared by both kinds of model. [archive] names the model even when [folder] has
 * another name (`unpacked/`, or a staging root), so a catalog model is checked by its family.
 */
internal fun installFolder(folder: File, archive: String, target: File, syncDirectory: (File) -> Unit = ::syncDirectoryBestEffort) {
    if (!LocalTranscriber.hasModelFiles(folder, archive)) {
        throw DownloadException(DownloadFailure.InstallFailed, IOException("Archive contains no usable model"))
    }
    pruneUnusedFiles(folder, archive)
    // The files' names are on disk before the marker that vouches for them.
    syncDirectory(folder)
    writeMarker(folder)
    val models = target.parentFile ?: throw DownloadException(DownloadFailure.InstallFailed)
    if (!models.isDirectory && !models.mkdirs()) throw DownloadException(DownloadFailure.InstallFailed, IOException("Can't create models"))
    // Under files/, model-trash is next to models.
    val filesDir = models.parentFile ?: models
    // A broken older folder in the way: out of the way by a rename. If even that fails, it is
    // deleted where it is, on this download thread (review round 2), its marker first so no
    // half-deleted folder counts as installed; what can't be deleted makes the rename below fail.
    var old: File? = null
    if (target.exists()) {
        old = moveToTrash(filesDir, target)
        if (old == null) {
            Log.w(INSTALL_TAG, "Couldn't move the old ${target.name} to the trash; deleting it in place")
            File(target, INSTALLED_MARKER).delete()
            target.deleteRecursively()
        }
    }
    if (!folder.renameTo(target)) {
        throw DownloadException(DownloadFailure.InstallFailed, IOException("Can't move ${folder.name} into place"))
    }
    syncDirectory(models)
    old?.deleteRecursively()
    Log.i(INSTALL_TAG, "Installed $archive")
}

/** Writes the install marker and syncs it, so it is on disk before the folder moves into place. */
internal fun writeMarker(folder: File) {
    FileOutputStream(File(folder, INSTALLED_MARKER)).use { it.fd.sync() }
}

/** Delete everything in [dir] the recognizer doesn't load, keeping the marker. */
fun pruneUnusedFiles(dir: File) = pruneUnusedFiles(dir, dir.name)

/** [pruneUnusedFiles] for a folder that holds the model [archive] under another name. */
internal fun pruneUnusedFiles(dir: File, archive: String) {
    val used = LocalTranscriber.usedFiles(dir, archive) ?: return
    val keep = used.mapTo(HashSet()) { it.canonicalPath }
    keep += File(dir, INSTALLED_MARKER).canonicalPath
    for (entry in dir.listFiles().orEmpty()) {
        if (entry.canonicalPath in keep) continue
        Log.i(INSTALL_TAG, "Pruned ${entry.name} from ${dir.name}")
        entry.deleteRecursively()
    }
}

/** The bytes a download of [model] needs free, given [presentBytes] already on the phone. */
fun requiredBytes(model: Model, presentBytes: Long): Long {
    val missing = (model.downloads.sumOf { it.size } - presentBytes).coerceAtLeast(0)
    // An archive and its unpacked tree are both on the phone until the install.
    val unpacked = if (model.source is ModelSource.Archive) model.sizeMb * 1_000_000L else 0L
    return missing + unpacked + SPACE_MARGIN_BYTES
}

/** What [stagingRoot] already holds of [model]'s files: finished files, plus parts capped at their file's size. */
fun presentBytes(model: Model, stagingRoot: File): Long = model.downloads.sumOf { remote ->
    val finished = File(stagingRoot, remote.fileName)
    val part = File(stagingRoot, remote.fileName + ".part")
    when {
        finished.isFile -> finished.length().coerceAtMost(remote.size)
        part.isFile -> part.length().coerceAtMost(remote.size)
        else -> 0L
    }
}

/** What pruneInstalled does with a staging folder. */
enum class LeftoverAction { KEEP, TRASH }

/** What pruneInstalled does with a staging folder: KEEP (a running download, or D1 (b)'s paused one) or TRASH. */
fun leftoverAction(
    isCatalogModel: Boolean,
    installed: Boolean,
    running: Boolean,
    newestFileAgeMs: Long,
    keepPartials: Boolean,
): LeftoverAction = when {
    running -> LeftoverAction.KEEP
    keepPartials && isCatalogModel && !installed && newestFileAgeMs < PARTIAL_KEEP_MS -> LeftoverAction.KEEP
    else -> LeftoverAction.TRASH
}

/** fsync a directory through android.system.Os, so a rename in it survives a power cut. Errors are ignored. */
fun syncDirectoryBestEffort(dir: File) {
    try {
        val fd = Os.open(dir.path, OsConstants.O_RDONLY, 0)
        try {
            Os.fsync(fd)
        } finally {
            Os.close(fd)
        }
    } catch (e: Exception) {
        // Best effort: some file systems refuse to sync a directory, and the JVM tests have no Os.
        Log.w(INSTALL_TAG, "Couldn't sync ${dir.name}: ${e.javaClass.simpleName}")
    } catch (e: LinkageError) {
        Log.w(INSTALL_TAG, "Couldn't sync ${dir.name}: ${e.javaClass.simpleName}")
    }
}
