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

    private fun suffixA(kept: Boolean) = if (kept) UiText(R.string.tap_to_continue) else UiText(R.string.try_again)
    private fun suffixB(kept: Boolean) = if (kept) UiText(R.string.tap_to_continue_later) else UiText(R.string.try_again_later)

    @Test fun `messages without a suffix`() {
        for (kept in listOf(true, false)) {
            assertEquals(
                listOf(UiText(R.string.not_enough_storage_mb_needed, 151L, 99L)).joined(" "),
                message(DownloadFailure.NoSpace(150_000_001, 99_999_999), kept),
            )
            assertEquals(
                listOf(UiText(R.string.not_enough_storage_mb_needed, 150L, 1L)).joined(" "),
                message(DownloadFailure.NoSpace(150_000_000, 1_000_000), kept),
            )
            assertEquals(
                listOf(UiText(R.string.not_enough_storage_mb_needed, 1L, 0L)).joined(" "),
                message(DownloadFailure.NoSpace(1, 999_999), kept),
            )
            assertEquals(
                listOf(
                    UiText(R.string.not_enough_storage_mb_needed, 600L, 3000L),
                    UiText(R.string.other_downloads_still_need_mb, 2901L),
                ).joined(" "),
                message(DownloadFailure.NoSpace(600_000_000, 3_000_000_000, 2_900_000_001), kept),
            )
            assertEquals(UiText(R.string.the_model_file_isnt_on, 404), message(DownloadFailure.Http(404), kept))
            assertEquals(UiText(R.string.the_model_file_isnt_on, 410), message(DownloadFailure.Http(410), kept))
            assertEquals(UiText(R.string.the_server_refused_the_download, 401), message(DownloadFailure.Http(401), kept))
            assertEquals(UiText(R.string.the_server_refused_the_download, 403), message(DownloadFailure.Http(403), kept))
            assertEquals(UiText(R.string.downloads_cant_start_right_now), message(DownloadFailure.CantStart, kept))
            assertEquals(UiText(R.string.the_download_was_damaged_try), message(DownloadFailure.Damaged, kept))
            assertEquals(UiText(R.string.couldnt_install_the_model_try), message(DownloadFailure.InstallFailed, kept))
        }
    }

    @Test fun `suffix A says tap to continue when the data was kept`() {
        val bases = mapOf(
            DownloadFailure.DiskFull to UiText(R.string.storage_is_full),
            DownloadFailure.Offline to UiText(R.string.no_connection),
            DownloadFailure.ConnectionLost to UiText(R.string.the_connection_was_lost),
            DownloadFailure.Http(418) to UiText(R.string.download_failed_http, 418),
            DownloadFailure.Http(400) to UiText(R.string.download_failed_http, 400),
            DownloadFailure.Http(408) to UiText(R.string.download_failed_http, 408),
            DownloadFailure.Unknown to UiText(R.string.download_failed),
        )
        for (kept in listOf(true, false)) for ((failure, base) in bases) {
            assertEquals(listOf(base, suffixA(kept)).joined(" "), message(failure, kept))
        }
    }

    @Test fun `suffix B says later`() {
        val bases = mapOf(
            DownloadFailure.Http(429) to UiText(R.string.the_server_is_busy),
            DownloadFailure.Http(500) to UiText(R.string.the_server_had_a_problem, 500),
            DownloadFailure.Http(503) to UiText(R.string.the_server_had_a_problem, 503),
            DownloadFailure.Http(599) to UiText(R.string.the_server_had_a_problem, 599),
            DownloadFailure.TimeLimit to UiText(R.string.androids_daily_time_for_downloads),
        )
        for (kept in listOf(true, false)) for ((failure, base) in bases) {
            assertEquals(listOf(base, suffixB(kept)).joined(" "), message(failure, kept))
        }
    }

    @Test fun `no message shows an exception's text, a path or a URL`() {
        val all = listOf(
            DownloadFailure.NoSpace(1, 1), DownloadFailure.DiskFull, DownloadFailure.Offline, DownloadFailure.ConnectionLost,
            DownloadFailure.Http(302), DownloadFailure.Damaged, DownloadFailure.InstallFailed, DownloadFailure.CantStart,
            DownloadFailure.TimeLimit, DownloadFailure.Unknown,
        )
        fun rawParts(text: UiText): List<String> = when (text) {
            is UiText.Raw -> listOf(text.text)
            is UiText.Res -> text.args.filterIsInstance<UiText>().flatMap(::rawParts) +
                text.args.filterIsInstance<String>()
            is UiText.Plural -> emptyList()
            is UiText.Joined -> text.parts.flatMap(::rawParts)
            is UiText.Language -> listOf(text.code)
        }
        for (failure in all) for (kept in listOf(true, false)) {
            val text = message(failure, kept)
            for (part in rawParts(text)) {
                assertFalse(part, "/" in part)
                assertFalse(part, "Exception" in part)
                assertFalse(part, "http" in part.lowercase())
            }
        }
    }
}
