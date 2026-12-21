package io.github.oorgalorg.budgie

import java.io.File
import java.io.InputStream
import java.io.OutputStream

// PR 4 (docs/specs/04-models-and-downloads.md, "Staging layout", "Extracting", "Installing",
// "Cleaning up" and "Space needed"): written from the description. Only the interface is left
// here; bodies are TODO("PR 4").

/** Written, and synced, as the last step of an install; a model folder without it was interrupted. */
const val INSTALLED_MARKER = ".installed"

/** Space a download leaves free on top of what it needs, so it never fills the phone to the last byte. */
const val SPACE_MARGIN_BYTES = 50_000_000L

/** How long pruneInstalled keeps a paused download's staging folder after its newest file was written (tests prep). */
const val PARTIAL_KEEP_MS = 7L * 24 * 60 * 60 * 1000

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
): String = TODO("PR 4")

/** Extract a tar.bz2 into [outDir]: no path outside it, links and special entries skipped, a cancel checked per chunk. */
fun extractTarBz2(archive: File, outDir: File, checkCancelled: () -> Unit = {}): Unit = TODO("PR 4")

/**
 * Install the model folder in [staging] (`staging/<archive>`, else [staging] itself) as [target]:
 * check, prune, mark, rename. A broken old [target] goes to the trash first.
 */
fun installArchive(staging: File, archive: String, target: File): Unit = TODO("PR 4")

/** Delete everything in [dir] the recognizer doesn't load, keeping the marker. */
fun pruneUnusedFiles(dir: File): Unit = TODO("PR 4")

/** The bytes a download of [model] needs free, given [presentBytes] already on the phone. */
fun requiredBytes(model: Model, presentBytes: Long): Long = TODO("PR 4")

/** What [stagingRoot] already holds of [model]'s files: finished files, plus parts capped at their file's size. */
fun presentBytes(model: Model, stagingRoot: File): Long = TODO("PR 4")

/** What pruneInstalled does with a staging folder. */
enum class LeftoverAction { KEEP, TRASH }

/** What pruneInstalled does with a staging folder: KEEP (a running download, or D1 (b)'s paused one) or TRASH. */
fun leftoverAction(
    isCatalogModel: Boolean,
    installed: Boolean,
    running: Boolean,
    newestFileAgeMs: Long,
    keepPartials: Boolean,
): LeftoverAction = TODO("PR 4")

/** fsync a directory through android.system.Os, so a rename in it survives a power cut. Errors are ignored. */
fun syncDirectoryBestEffort(dir: File): Unit = TODO("PR 4")
