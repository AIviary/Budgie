package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.EOFException
import java.io.IOException
import java.net.ConnectException
import java.net.NoRouteToHostException
import java.net.SocketException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import okhttp3.internal.http2.ConnectionShutdownException
import okhttp3.internal.http2.ErrorCode
import okhttp3.internal.http2.StreamResetException

/** Failure kinds and their messages (docs/specs/04-models-and-downloads.md, "Error messages"). */
internal class DownloadFailureTest {

    @Test fun `of sorts exceptions into the table's kinds`() {
        val cases = listOf(
            IOException("write failed: ENOSPC (No space left on device)") to DownloadFailure.DiskFull,
            IOException("No space left on device") to DownloadFailure.DiskFull,
            IOException("write failed", IOException("ENOSPC")) to DownloadFailure.DiskFull,
            UnknownHostException("huggingface.co") to DownloadFailure.Offline,
            ConnectException("Failed to connect to huggingface.co/1.2.3.4:443") to DownloadFailure.Offline,
            NoRouteToHostException("No route to host") to DownloadFailure.Offline,
            SocketTimeoutException("timeout") to DownloadFailure.ConnectionLost,
            SocketException("Connection reset") to DownloadFailure.ConnectionLost,
            EOFException() to DownloadFailure.ConnectionLost,
            SSLException("Read error: ssl=0x7b: I/O error during system call") to DownloadFailure.ConnectionLost,
            IOException("unexpected end of stream on https://cdn-lfs.hf.co/...") to DownloadFailure.ConnectionLost,
            RuntimeException("something odd") to DownloadFailure.Unknown,
            IOException("something else") to DownloadFailure.Unknown,
        )
        for ((thrown, kind) in cases) assertEquals("$thrown", kind, DownloadFailure.of(thrown))
    }

    @Test fun `HTTP-2 stream resets and shutdowns are a lost connection`() {
        assertEquals(DownloadFailure.ConnectionLost, DownloadFailure.of(StreamResetException(ErrorCode.CANCEL)))
        assertEquals(DownloadFailure.ConnectionLost, DownloadFailure.of(StreamResetException(ErrorCode.INTERNAL_ERROR)))
        assertEquals(DownloadFailure.ConnectionLost, DownloadFailure.of(ConnectionShutdownException()))
        assertEquals(DownloadFailure.ConnectionLost, DownloadFailure.of(IOException("wrapped", StreamResetException(ErrorCode.REFUSED_STREAM))))
    }

    @Test fun `only an I-O error's text says the disk is full`() {
        assertEquals(DownloadFailure.Unknown, DownloadFailure.of(IllegalStateException("ENOSPC in a file name")))
        assertEquals(DownloadFailure.Unknown, DownloadFailure.of(RuntimeException("No space left on device")))
        assertEquals(DownloadFailure.DiskFull, DownloadFailure.of(RuntimeException("wrapped", IOException("write failed: ENOSPC"))))
    }

    @Test fun `a DownloadException carries its kind`() {
        val kinds = listOf(
            DownloadFailure.Damaged, DownloadFailure.InstallFailed, DownloadFailure.Http(503),
            DownloadFailure.NoSpace(10, 5), DownloadFailure.ConnectionLost, DownloadFailure.TimeLimit,
        )
        for (kind in kinds) {
            assertEquals(kind, DownloadFailure.of(DownloadException(kind)))
            assertEquals(kind, DownloadFailure.of(DownloadException(kind, SocketException("Connection reset"))))
        }
        assertTrue(DownloadException(DownloadFailure.Damaged) is IOException)
        assertEquals("Download cancelled", DownloadCancelledException().message)
    }

    private fun message(failure: DownloadFailure, kept: Boolean) = ErrorMessages.download(failure, kept)

    @Test fun `messages without a suffix`() {
        for (kept in listOf(true, false)) {
            assertEquals("Not enough storage: 151 MB needed, 99 MB free.", message(DownloadFailure.NoSpace(150_000_001, 99_999_999), kept))
            assertEquals("Not enough storage: 150 MB needed, 1 MB free.", message(DownloadFailure.NoSpace(150_000_000, 1_000_000), kept))
            assertEquals("Not enough storage: 1 MB needed, 0 MB free.", message(DownloadFailure.NoSpace(1, 999_999), kept))
            assertEquals(
                "the space other downloads still need is named (round-2 review)",
                "Not enough storage: 600 MB needed, 3000 MB free. Other downloads still need 2901 MB of it.",
                message(DownloadFailure.NoSpace(600_000_000, 3_000_000_000, 2_900_000_001), kept),
            )
            assertEquals("The model file isn't on the server (HTTP 404).", message(DownloadFailure.Http(404), kept))
            assertEquals("The model file isn't on the server (HTTP 410).", message(DownloadFailure.Http(410), kept))
            assertEquals("The server refused the download (HTTP 401).", message(DownloadFailure.Http(401), kept))
            assertEquals("The server refused the download (HTTP 403).", message(DownloadFailure.Http(403), kept))
            assertEquals("Downloads can't start right now. Try again later.", message(DownloadFailure.CantStart, kept))
            assertEquals("The download was damaged. Try again.", message(DownloadFailure.Damaged, kept))
            assertEquals("Couldn't install the model. Try again.", message(DownloadFailure.InstallFailed, kept))
        }
    }

    @Test fun `suffix A says tap to continue when the data was kept`() {
        val bases = mapOf(
            DownloadFailure.DiskFull to "Storage is full.",
            DownloadFailure.Offline to "No connection.",
            DownloadFailure.ConnectionLost to "The connection was lost.",
            DownloadFailure.Http(418) to "Download failed (HTTP 418).",
            DownloadFailure.Http(400) to "Download failed (HTTP 400).",
            DownloadFailure.Http(408) to "Download failed (HTTP 408).",
            DownloadFailure.Unknown to "Download failed.",
        )
        for ((failure, base) in bases) {
            assertEquals("$base Tap to continue.", message(failure, kept = true))
            assertEquals("$base Try again.", message(failure, kept = false))
        }
    }

    @Test fun `suffix B says later`() {
        val bases = mapOf(
            DownloadFailure.Http(429) to "The server is busy.",
            DownloadFailure.Http(500) to "The server had a problem (HTTP 500).",
            DownloadFailure.Http(503) to "The server had a problem (HTTP 503).",
            DownloadFailure.Http(599) to "The server had a problem (HTTP 599).",
            DownloadFailure.TimeLimit to "Android's daily time for downloads is used up.",
        )
        for ((failure, base) in bases) {
            assertEquals("$base Tap to continue later.", message(failure, kept = true))
            assertEquals("$base Try again later.", message(failure, kept = false))
        }
    }

    @Test fun `no message shows an exception's text, a path or a URL`() {
        val all = listOf(
            DownloadFailure.NoSpace(1, 1), DownloadFailure.DiskFull, DownloadFailure.Offline, DownloadFailure.ConnectionLost,
            DownloadFailure.Http(302), DownloadFailure.Damaged, DownloadFailure.InstallFailed, DownloadFailure.CantStart,
            DownloadFailure.TimeLimit, DownloadFailure.Unknown,
        )
        for (failure in all) for (kept in listOf(true, false)) {
            val text = message(failure, kept)
            assertFalse(text, "/" in text.replace("HTTP", ""))
            assertFalse(text, "Exception" in text)
            assertTrue(text, text.endsWith("."))
        }
    }
}
