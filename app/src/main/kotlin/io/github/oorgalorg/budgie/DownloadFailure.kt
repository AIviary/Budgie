package io.github.oorgalorg.budgie

import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import okhttp3.internal.http2.ConnectionShutdownException
import okhttp3.internal.http2.StreamResetException

// docs/specs/04-models-and-downloads.md, "Error messages".

/** Why a download ended without success. [ErrorMessages.download] turns it into the row's text. */
sealed interface DownloadFailure {
    /** [freeBytes] is what the phone has free; [promisedBytes] of it other running downloads still need. */
    data class NoSpace(val neededBytes: Long, val freeBytes: Long, val promisedBytes: Long = 0) : DownloadFailure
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
        /**
         * The kind of failure [t] stands for. The thrown exception decides first; its causes are
         * looked at only when it says nothing itself (an IOException that wraps ENOSPC, say).
         */
        fun of(t: Throwable): DownloadFailure {
            val chain = generateSequence(t) { it.cause }.take(MAX_CAUSES).toList()
            return chain.firstNotNullOfOrNull(::kindOf) ?: DownloadFailure.Unknown
        }

        private const val MAX_CAUSES = 8

        private fun kindOf(e: Throwable): DownloadFailure? {
            val text = e.message.orEmpty()
            return when {
                e is DownloadException -> e.failure
                e is UnsafeArchiveEntry -> DownloadFailure.Damaged
                // Only an I/O error's text: any other exception may quote a file name or a server's words.
                e is IOException && ("ENOSPC" in text || text.contains("No space left on device", ignoreCase = true)) ->
                    DownloadFailure.DiskFull
                // ConnectException and NoRouteToHostException are SocketExceptions too: these first.
                e is UnknownHostException || e is ConnectException || e is NoRouteToHostException -> DownloadFailure.Offline
                e is SocketTimeoutException || e is SocketException || e is EOFException || e is SSLException ->
                    DownloadFailure.ConnectionLost
                // A reset HTTP/2 stream or a closing connection; the CDNs behind Hugging Face and GitHub speak HTTP/2.
                // By type, not by name: R8 renames these classes in release builds.
                e is StreamResetException || e is ConnectionShutdownException -> DownloadFailure.ConnectionLost
                // OkHttp's words for a connection that closed in the middle of a response.
                e is IOException && text.contains("unexpected end of stream", ignoreCase = true) -> DownloadFailure.ConnectionLost
                else -> null
            }
        }
    }
}

/** A failure whose kind the code already knows. */
class DownloadException(val failure: DownloadFailure, cause: Throwable? = null) : java.io.IOException(cause)

/** Thrown inside a download that was cancelled: a cancel, not a failure. */
class DownloadCancelledException : java.io.IOException("Download cancelled")

/** An archive entry whose path leads out of the folder it is extracted into. */
class UnsafeArchiveEntry(name: String) : IllegalArgumentException("Archive entry outside the target folder: $name")
