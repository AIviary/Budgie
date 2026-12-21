package io.github.oorgalorg.budgie

// PR 4 (docs/specs/04-models-and-downloads.md, "Error messages"): written from the description.
// Only the interface is left here; bodies are TODO("PR 4").

/** Why a download ended without success. [ErrorMessages.download] turns it into the row's text. */
sealed interface DownloadFailure {
    data class NoSpace(val neededBytes: Long, val freeBytes: Long) : DownloadFailure
    data object DiskFull : DownloadFailure
    data object Offline : DownloadFailure
    data object ConnectionLost : DownloadFailure
    data class Http(val code: Int) : DownloadFailure
    data object Damaged : DownloadFailure
    data object InstallFailed : DownloadFailure
    data object CantStart : DownloadFailure
    data object TimeLimit : DownloadFailure
    data object Unknown : DownloadFailure

    companion object Classify {
        /** The kind of failure [t] stands for (the table in "Error messages"). */
        fun of(t: Throwable): DownloadFailure = TODO("PR 4")
    }
}

/** A failure whose kind the code already knows. */
class DownloadException(val failure: DownloadFailure, cause: Throwable? = null) : java.io.IOException(cause)

/** Thrown inside a download that was cancelled: a cancel, not a failure. */
class DownloadCancelledException : java.io.IOException("Download cancelled")
