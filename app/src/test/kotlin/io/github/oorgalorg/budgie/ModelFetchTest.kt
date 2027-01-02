package io.github.oorgalorg.budgie

import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.net.ConnectException
import java.net.UnknownHostException
import java.nio.file.Files

/** Fetching one file (docs/specs/04-models-and-downloads.md, "Fetching one file"). */
internal class ModelFetchTest {
    private val dir: File = Files.createTempDirectory("fetch").toFile()
    private val fake = FakeFetcher()
    private val data = testBytes(200_000)
    private val remote = RemoteFile(URL, "a.bin", data.size.toLong(), sha256Hex(data))
    private val part get() = File(dir, "a.bin.part")
    private val done get() = File(dir, "a.bin")

    init { fake.serve(URL, data) }

    @After fun cleanUp() { dir.deleteRecursively() }

    /** Runs [fetchFile] for [remote]; returns the counter and the reported byte counts. */
    private fun fetch(
        counter: Sha256Counter = Sha256Counter(),
        control: DownloadControl = InstantControl(),
        file: RemoteFile = remote,
    ): Pair<Sha256Counter, List<Long>> {
        val reported = mutableListOf<Long>()
        fetchFile(fake, file, dir, counter, control) { reported += it }
        return counter to reported
    }

    private fun failureOf(control: DownloadControl = InstantControl(), block: () -> Unit = { fetch(control = control) }): DownloadFailure {
        try {
            block()
        } catch (e: DownloadException) {
            return e.failure
        }
        fail("expected a DownloadException")
        throw AssertionError()
    }

    private fun assertFetched() {
        assertArrayEquals(data, done.readBytes())
        assertFalse("the part is renamed", part.exists())
    }

    // --- A whole fetch, and resuming within it ---

    @Test fun `a fresh fetch writes the file, renames the part, and hashes it`() {
        val (counter, reported) = fetch()
        assertFetched()
        assertEquals(remote.sha256, counter.hex())
        assertEquals(data.size.toLong(), counter.count)
        assertEquals(listOf(0L), fake.fromsOf(URL))
        assertEquals(data.size.toLong(), reported.last())
        assertEquals(reported.sorted(), reported)
    }

    @Test fun `a file name can hold a folder`() {
        fetch(file = remote.copy(fileName = "tokenizer/vocab.json"))
        assertArrayEquals(data, File(dir, "tokenizer/vocab.json").readBytes())
    }

    @Test fun `any read error in the middle of a body resumes like a dropped connection`() {
        fake.script(URL, Reply(cutAfter = 70_000, cutWith = java.io.IOException("stream was reset: PROTOCOL_ERROR")))
        val control = InstantControl()
        fetch(control = control)
        assertFetched()
        assertEquals(listOf(0L, 70_000L), fake.fromsOf(URL))
        assertEquals(listOf(2_000L), control.waits)
    }

    @Test fun `a cut body is retried with Range from exactly the byte written`() {
        fake.script(URL, Reply(cutAfter = 70_000))
        val control = InstantControl()
        val (counter, _) = fetch(control = control)
        assertFetched()
        assertEquals(listOf(0L, 70_000L), fake.fromsOf(URL))
        assertEquals(remote.sha256, counter.hex())
        assertEquals(listOf(2_000L), control.waits)
    }

    @Test fun `a retry in the same process continues the counter without reading the part`() {
        fake.script(URL, Reply(cutAfter = 70_000))
        // Spoil the part's start before the resumed request: only a counter primed again would see it.
        fake.onOpen = { _, from -> if (from > 0) part.writeBytes(ByteArray(70_000)) }
        val (counter, _) = fetch()
        assertEquals("no restart: the hash came from the counter", listOf(0L, 70_000L), fake.fromsOf(URL))
        assertEquals(remote.sha256, counter.hex())
        assertTrue(done.exists())
    }

    @Test fun `a fresh counter is primed from a part that is already there`() {
        part.writeBytes(data.copyOf(70_000))
        val (counter, _) = fetch()
        assertFetched()
        assertEquals(listOf(70_000L), fake.fromsOf(URL))
        assertEquals(remote.sha256, counter.hex())
        assertEquals(data.size.toLong(), counter.count)
    }

    @Test fun `a part longer than the file is truncated and fetched from 0`() {
        part.writeBytes(data + testBytes(500, seed = 9))
        fetch()
        assertFetched()
        assertEquals(listOf(0L), fake.fromsOf(URL))
    }

    @Test fun `a server that ignores Range restarts from 0 with the part truncated`() {
        fake.ignoresRange += URL
        fake.script(URL, Reply(cutAfter = 70_000))
        val (counter, reported) = fetch()
        assertFetched()
        assertEquals(listOf(0L, 70_000L), fake.fromsOf(URL))
        assertEquals(remote.sha256, counter.hex())
        assertEquals(data.size.toLong(), reported.last())
    }

    @Test fun `a 206 with another start or total refetches from 0 once`() {
        for (wrong in listOf("bytes 0-199999/200000", "bytes 70000-199999/300000", null)) {
            dir.listFiles()!!.forEach { it.delete() }
            fake.requests.clear()
            fake.script(URL, Reply(cutAfter = 70_000), Reply(code = 206, replaceRange = true, contentRange = wrong))
            fetch()
            assertFetched()
            assertEquals("$wrong", listOf(0L, 70_000L, 0L), fake.fromsOf(URL))
        }
    }

    @Test fun `a second unusable 206 in the same fetch is Damaged`() {
        val bad = Reply(code = 206, replaceRange = true, contentRange = "bytes 0-199999/200000")
        fake.script(URL, Reply(cutAfter = 70_000), bad, Reply(cutAfter = 70_000), bad)
        assertEquals(DownloadFailure.Damaged, failureOf())
        assertEquals(listOf(0L, 70_000L, 0L, 70_000L), fake.fromsOf(URL))
        assertFalse(done.exists())
    }

    @Test fun `a part of full size is verified without a request`() {
        part.writeBytes(data)
        val (counter, _) = fetch()
        assertFetched()
        assertEquals(emptyList<Long>(), fake.fromsOf(URL))
        assertEquals(remote.sha256, counter.hex())
    }

    @Test fun `a full-size part from an earlier attempt that fails its hash is fetched once more from 0`() {
        part.writeBytes(testBytes(data.size, seed = 4))
        fetch()
        assertFetched()
        assertEquals(listOf(0L), fake.fromsOf(URL))
    }

    @Test fun `a finished file is hashed before it is trusted`() {
        done.writeBytes(testBytes(data.size, seed = 4))
        fetch()
        assertFetched()
        assertEquals("checked, found wrong and fetched again", listOf(0L), fake.fromsOf(URL))

        fake.requests.clear()
        fetch()
        assertEquals("checked and right: no request", emptyList<Long>(), fake.fromsOf(URL))
    }

    @Test fun `a 416 for a short part refetches from 0`() {
        part.writeBytes(data.copyOf(70_000))
        fake.script(URL, Reply(code = 416, replaceRange = true, contentRange = "bytes */200000", body = ByteArray(0)))
        fetch()
        assertFetched()
        assertEquals(listOf(70_000L, 0L), fake.fromsOf(URL))
    }

    // --- Sizes ---

    @Test fun `a 200 whose Content-Length isn't the size writes nothing and is Damaged`() {
        fake.script(URL, Reply(contentLength = 199_999))
        assertEquals(DownloadFailure.Damaged, failureOf())
        assertTrue("nothing written", !part.exists() || part.length() == 0L)
        assertFalse(done.exists())
        assertEquals("not retried", listOf(0L), fake.fromsOf(URL))
    }

    @Test fun `a 200 of the wrong length is Damaged but keeps the part an earlier attempt left`() {
        part.writeBytes(data.copyOf(70_000))
        fake.ignoresRange += URL
        fake.script(URL, Reply(contentLength = 199_999))
        assertEquals(DownloadFailure.Damaged, failureOf())
        // Nothing of that response was written, and nothing showed the part's bytes to be bad.
        assertArrayEquals(data.copyOf(70_000), part.readBytes())
        assertEquals(listOf(70_000L), fake.fromsOf(URL))
    }

    @Test fun `a body that runs past the file on a resumed part deletes the part`() {
        part.writeBytes(data.copyOf(70_000))
        val tooLong = data.copyOfRange(70_000, data.size) + testBytes(500, seed = 6)
        fake.script(URL, Reply(body = tooLong, contentLength = -1))
        assertEquals(DownloadFailure.Damaged, failureOf())
        assertFalse("bytes written from a bad body go with their part", part.exists())
        assertEquals(listOf(70_000L), fake.fromsOf(URL))
    }

    @Test fun `a body longer than the file stops at its size and is Damaged`() {
        fake.script(URL, Reply(body = data + testBytes(1_000, seed = 5), contentLength = -1))
        assertEquals(DownloadFailure.Damaged, failureOf())
        assertTrue("never past the size", !part.exists() || part.length() <= data.size)
        assertFalse(done.exists())
        assertEquals(listOf(0L), fake.fromsOf(URL))
    }

    @Test fun `a body that ends early without an error resumes`() {
        fake.script(URL, Reply(cutAfter = 70_000, cutCleanly = true))
        val control = InstantControl()
        fetch(control = control)
        assertFetched()
        assertEquals(listOf(0L, 70_000L), fake.fromsOf(URL))
        assertEquals(listOf(2_000L), control.waits)
    }

    // --- Hashes ---

    @Test fun `a hash mismatch on a fresh fetch is Damaged and deletes the part`() {
        fake.serve(URL, testBytes(data.size, seed = 2))
        assertEquals(DownloadFailure.Damaged, failureOf())
        assertFalse(part.exists())
        assertFalse(done.exists())
        assertEquals(listOf(0L), fake.fromsOf(URL))
    }

    @Test fun `a hash mismatch after a resume fetches once more from 0`() {
        val spoiled = data.copyOfRange(70_000, data.size).also { it[10] = (it[10] + 1).toByte() }
        fake.script(URL, Reply(cutAfter = 70_000), Reply(body = spoiled))
        fetch()
        assertFetched()
        assertEquals(listOf(0L, 70_000L, 0L), fake.fromsOf(URL))
    }

    @Test fun `a second hash mismatch after the fresh start is Damaged`() {
        val spoiledTail = data.copyOfRange(70_000, data.size).also { it[10] = (it[10] + 1).toByte() }
        val spoiledWhole = data.copyOf().also { it[10] = (it[10] + 1).toByte() }
        fake.script(URL, Reply(cutAfter = 70_000), Reply(body = spoiledTail), Reply(body = spoiledWhole))
        assertEquals(DownloadFailure.Damaged, failureOf())
        assertEquals(listOf(0L, 70_000L, 0L), fake.fromsOf(URL))
        assertFalse(part.exists())
        assertFalse(done.exists())
    }

    // --- Retries ---

    @Test fun `a 404 fails at once with its code`() {
        val control = InstantControl()
        val missing = remote.copy(url = "https://example.test/missing.bin")
        assertEquals(DownloadFailure.Http(404), failureOf(control) { fetch(control = control, file = missing) })
        assertEquals(listOf(0L), fake.fromsOf(missing.url))
        assertEquals(emptyList<Long>(), control.waits)
    }

    @Test fun `a 503 is retried after 2, 5 and 15 seconds, then fails`() {
        fake.always[URL] = Reply(code = 503, body = ByteArray(0))
        val control = InstantControl()
        assertEquals(DownloadFailure.Http(503), failureOf(control))
        assertEquals(listOf(2_000L, 5_000L, 15_000L), control.waits)
        assertEquals(4, fake.fromsOf(URL).size)
    }

    @Test fun `no connection when opening is retried`() {
        fake.script(URL, Reply(failOpen = UnknownHostException("example.test")), Reply(failOpen = ConnectException("refused")))
        val control = InstantControl()
        fetch(control = control)
        assertFetched()
        assertEquals(listOf(2_000L, 5_000L), control.waits)
    }

    @Test fun `an attempt that wrote PROGRESS_RESET_BYTES resets the retry count`() {
        val big = testBytes(3 * RetryPolicy.PROGRESS_RESET_BYTES.toInt(), seed = 3)
        val file = RemoteFile(URL, "a.bin", big.size.toLong(), sha256Hex(big))
        fake.serve(URL, big)
        fake.script(URL, Reply(cutAfter = 100), Reply(cutAfter = 100), Reply(cutAfter = RetryPolicy.PROGRESS_RESET_BYTES + 50_000), Reply(cutAfter = 100))
        val control = InstantControl()
        fetch(control = control, file = file)
        assertArrayEquals(big, done.readBytes())
        assertEquals(listOf(2_000L, 5_000L, 2_000L, 5_000L), control.waits)
    }

    @Test fun `restarts from 0 that never get further than before run out of retries`() {
        // A server or proxy that ignores Range, on a connection that drops at the same place each time.
        val big = testBytes(3 shl 20, seed = 3)
        val file = RemoteFile(URL, "a.bin", big.size.toLong(), sha256Hex(big))
        fake.serve(URL, big)
        fake.ignoresRange += URL
        fake.always[URL] = Reply(cutAfter = RetryPolicy.PROGRESS_RESET_BYTES / 2)
        // Instead of looping for ever if the count kept resetting, a tenth request ends the test.
        fake.onOpen = { _, _ -> if (fake.requests.size > 10) throw IllegalStateException("still retrying") }
        val control = InstantControl()
        assertEquals(DownloadFailure.ConnectionLost, failureOf(control) { fetch(control = control, file = file) })
        assertEquals("the first cut got further, then three that didn't", listOf(2_000L, 5_000L, 15_000L), control.waits)
        assertEquals(listOf(0L, RetryPolicy.PROGRESS_RESET_BYTES / 2, RetryPolicy.PROGRESS_RESET_BYTES / 2, RetryPolicy.PROGRESS_RESET_BYTES / 2), fake.fromsOf(URL))
    }

    @Test fun `a deliberate start from 0 counts progress from 0 again`() {
        // A full-size part that fails its hash is fetched once more from 0. Each attempt then gets
        // more than PROGRESS_RESET_BYTES further, which is progress even though none reaches the old part's end.
        val big = testBytes(5 * RetryPolicy.PROGRESS_RESET_BYTES.toInt(), seed = 7)
        val file = RemoteFile(URL, "a.bin", big.size.toLong(), sha256Hex(big))
        fake.serve(URL, big)
        part.writeBytes(testBytes(big.size, seed = 8))
        val step = RetryPolicy.PROGRESS_RESET_BYTES + 100_000
        fake.script(URL, Reply(cutAfter = step), Reply(cutAfter = step), Reply(cutAfter = step), Reply(cutAfter = step))
        val control = InstantControl()
        fetch(control = control, file = file)
        assertArrayEquals(big, done.readBytes())
        assertEquals(listOf(2_000L, 2_000L, 2_000L, 2_000L), control.waits)
        assertEquals(listOf(0L, step, 2 * step, 3 * step, 4 * step), fake.fromsOf(URL))
    }

    // --- Cancel and stop ---

    /** Runs [fetch] on a thread and returns what it threw, or null. */
    private fun fetchOnThread(control: DownloadControl, whileRunning: () -> Unit): Throwable? {
        var thrown: Throwable? = null
        val thread = Thread { try { fetch(control = control) } catch (t: Throwable) { thrown = t } }
        thread.start()
        whileRunning()
        thread.join(3_000)
        assertFalse("the fetch ended", thread.isAlive)
        return thrown
    }

    @Test fun `a cancel during a stalled body ends with DownloadCancelledException`() {
        fake.script(URL, Reply(cutAfter = 70_000, stall = true))
        val control = InstantControl()
        val thrown = fetchOnThread(control) {
            assertTrue(fake.awaitStall())
            control.cancel()
        }
        assertTrue("$thrown", thrown is DownloadCancelledException)
        assertEquals("the request's cancel action ran", 1, fake.cancelCalls.get())
        assertEquals(emptyList<Long>(), control.waits)
        assertEquals(1, fake.requests.size)
    }

    @Test fun `a cancel during a retry wait ends it at once`() {
        fake.always[URL] = Reply(code = 503, body = ByteArray(0))
        val control = DownloadControl()
        val started = System.nanoTime()
        val thrown = fetchOnThread(control) {
            val until = System.nanoTime() + 3_000_000_000L
            while (fake.requests.isEmpty() && System.nanoTime() < until) Thread.sleep(5)
            Thread.sleep(100)
            control.cancel()
        }
        assertTrue("$thrown", thrown is DownloadCancelledException)
        assertTrue("well before the 2 s wait ends", (System.nanoTime() - started) / 1_000_000 < 1_500)
        assertEquals(1, fake.requests.size)
    }

    @Test fun `a stop during a body ends with its failure and keeps the part`() {
        fake.script(URL, Reply(cutAfter = 70_000, stall = true))
        val control = InstantControl()
        val thrown = fetchOnThread(control) {
            assertTrue(fake.awaitStall())
            control.stop(DownloadFailure.TimeLimit)
        }
        assertEquals(DownloadFailure.TimeLimit, (thrown as DownloadException).failure)
        assertEquals(70_000L, part.length())
        assertEquals(1, fake.cancelCalls.get())
    }

    // --- The pure rules ---

    @Test fun `parseContentRange reads bytes first-last over total`() {
        assertEquals(ContentRange(0, 99, 100), parseContentRange("bytes 0-99/100"))
        assertEquals(ContentRange(70_000, 199_999, 200_000), parseContentRange("bytes 70000-199999/200000"))
        assertEquals(ContentRange(5, 9, null), parseContentRange("bytes 5-9/*"))
        for (bad in listOf(null, "", "bytes */100", "bytes 9-5/100", "bytes a-b/c", "items 0-9/10", "bytes 0-9", "0-9/10")) {
            assertNull("$bad", parseContentRange(bad))
        }
    }

    @Test fun `startOffset is the part's length unless the part is too long`() {
        assertEquals(0L, startOffset(0, 100))
        assertEquals(50L, startOffset(50, 100))
        assertEquals(100L, startOffset(100, 100))
        assertEquals(0L, startOffset(101, 100))
    }

    @Test fun `planResponse follows the response rules`() {
        val size = 1_000L
        fun plan(from: Long, code: Int, range: String?, length: Long) = planResponse(from, size, code, range, length)
        // 206 with the range asked for: append.
        assertEquals(ResponsePlan.Append, plan(100, 206, "bytes 100-999/1000", 900))
        assertEquals(ResponsePlan.Append, plan(100, 206, "bytes 100-999/*", -1))
        assertEquals(ResponsePlan.Append, plan(100, 206, "bytes 100-999/1000", -1))
        assertEquals(ResponsePlan.Append, plan(0, 206, "bytes 0-999/1000", 1000))
        // 206 with anything else: ask again from 0.
        assertEquals(ResponsePlan.Refetch, plan(100, 206, "bytes 0-999/1000", 1000))
        assertEquals(ResponsePlan.Refetch, plan(100, 206, "bytes 100-999/2000", 900))
        assertEquals(ResponsePlan.Refetch, plan(100, 206, "bytes 100-998/1000", 899))
        assertEquals(ResponsePlan.Refetch, plan(100, 206, "bytes 100-999/1000", 899))
        assertEquals(ResponsePlan.Refetch, plan(100, 206, null, 900))
        // 200: the whole file, unless its length says it is another file.
        assertEquals(ResponsePlan.Restart, plan(100, 200, null, 1000))
        assertEquals(ResponsePlan.Restart, plan(0, 200, null, 1000))
        assertEquals(ResponsePlan.Restart, plan(0, 200, null, -1))
        assertEquals(ResponsePlan.Fail(DownloadFailure.Damaged), plan(0, 200, null, 999))
        assertEquals(ResponsePlan.Fail(DownloadFailure.Damaged), plan(100, 200, null, 1001))
        // 416: from 0 (a part with every byte is verified before any request).
        assertEquals(ResponsePlan.Refetch, plan(100, 416, "bytes */1000", 0))
        // Anything else is an HTTP failure with its code.
        for (code in listOf(201, 204, 301, 304, 401, 403, 404, 408, 429, 500, 503)) {
            assertEquals("$code", ResponsePlan.Fail(DownloadFailure.Http(code)), plan(100, code, null, -1))
        }
    }

    @Test fun `the counter hashes like SHA-256, in any number of pieces`() {
        val counter = Sha256Counter()
        assertEquals(0L, counter.count)
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", counter.hex())
        val abc = "xabcx".toByteArray()
        counter.update(abc, 1, 2)
        val middle = counter.hex()
        counter.update(abc, 3, 1)
        assertEquals("ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad", counter.hex())
        assertEquals(3L, counter.count)
        assertEquals("fb8e20fc2e4c3f248c60c39bd652f3c1347298bb977b8b4d5903b85055620603", middle)
        counter.reset()
        assertEquals(0L, counter.count)
        assertEquals("e3b0c44298fc1c149afbf4c8996fb92427ae41e4649b934ca495991b7852b855", counter.hex())
    }

    @Test fun `a counter filled from a file equals the counter that wrote those bytes`() {
        val file = File(dir, "p.part").apply { writeBytes(data) }
        val written = Sha256Counter().apply { update(data, 0, 123_456) }
        val primed = Sha256Counter().apply { fillFrom(file, 123_456) { false } }
        assertEquals(written.count, primed.count)
        assertEquals(written.hex(), primed.hex())
        try {
            Sha256Counter().fillFrom(file, 123_456) { true }
            fail("a cancelled priming throws")
        } catch (_: DownloadCancelledException) {
        }
    }

    @Test fun `the retry policy waits 2, 5 and 15 seconds and retries only passing failures`() {
        assertEquals(listOf(2_000L, 5_000L, 15_000L, null), (1..4).map { RetryPolicy.delayMs(it) })
        val retried = listOf(
            DownloadFailure.ConnectionLost, DownloadFailure.Offline, DownloadFailure.Http(408),
            DownloadFailure.Http(429), DownloadFailure.Http(500), DownloadFailure.Http(503), DownloadFailure.Http(599),
        )
        val notRetried = listOf(
            DownloadFailure.Damaged, DownloadFailure.DiskFull, DownloadFailure.InstallFailed,
            DownloadFailure.NoSpace(1, 0), DownloadFailure.Http(400), DownloadFailure.Http(401),
            DownloadFailure.Http(403), DownloadFailure.Http(404), DownloadFailure.Http(410),
        )
        for (f in retried) assertTrue("$f", RetryPolicy.retryable(f))
        for (f in notRetried) assertFalse("$f", RetryPolicy.retryable(f))
    }

    @Test fun `a control waits unless it was cancelled or stopped`() {
        val control = DownloadControl()
        assertTrue(control.await(10))
        assertFalse(control.isCancelled)
        assertNull(control.stopFailure)
        var cancels = 0
        control.register { cancels++ }
        control.cancel()
        assertEquals("cancel runs the current request's cancel action", 1, cancels)
        assertTrue(control.isCancelled)
        val started = System.nanoTime()
        assertFalse(control.await(10_000))
        assertTrue((System.nanoTime() - started) / 1_000_000 < 1_000)
        var late = 0
        control.register { late++ }
        assertEquals("a request registered after the cancel is cancelled at once", 1, late)

        val stopped = DownloadControl()
        var stopCancels = 0
        stopped.register { stopCancels++ }
        stopped.stop(DownloadFailure.TimeLimit)
        assertEquals(1, stopCancels)
        assertEquals(DownloadFailure.TimeLimit, stopped.stopFailure)
        assertFalse(stopped.isCancelled)
        assertFalse(stopped.await(10_000))
    }

    @Test fun `a cancel from another thread wakes a wait`() {
        val control = DownloadControl()
        Thread { Thread.sleep(100); control.cancel() }.start()
        val started = System.nanoTime()
        assertFalse(control.await(10_000))
        assertTrue((System.nanoTime() - started) / 1_000_000 < 2_000)
    }

    private companion object {
        const val URL = "https://example.test/a.bin"
    }
}
