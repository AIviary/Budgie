package io.github.oorgalorg.budgie

import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.util.concurrent.Executor

/** The service's pure parts (docs/specs/04-models-and-downloads.md, "The service"). */
internal class DownloadServiceTest {
    private fun model(name: String, archive: String) = Model(
        name, archive, 10, "★", "English only", ModelFamily.WHISPER,
        ModelSource.Archive("https://example.test/$archive.tar.bz2", 1, "0".repeat(64)),
    )

    private val first = model("Model A", "a")
    private val second = model("Model B", "b")
    private val catalog = listOf(first, second)

    @Before fun setUp() {
        ModelDownloader.resetForTest()
        ModelDownloader.callbackExecutor = Executor { it.run() }
    }

    @After fun tearDown() = ModelDownloader.resetForTest()

    @Test fun `nothing running means no notification`() {
        assertNull(summarizeDownloads(emptyMap(), catalog))
    }

    @Test fun `one download shows its name and percent, or installing`() {
        assertEquals(
            DownloadNotification("Downloading Model A", 37, false),
            summarizeDownloads(mapOf("a" to DownloadState.Downloading(0.375f)), catalog),
        )
        assertEquals(DownloadNotification("Installing Model B", 0, true), summarizeDownloads(mapOf("b" to DownloadState.Extracting), catalog))
        // Clamped, and an archive that isn't in the catalog shows as itself.
        assertEquals(DownloadNotification("Downloading Model A", 100, false), summarizeDownloads(mapOf("a" to DownloadState.Downloading(1.2f)), catalog))
        assertEquals(DownloadNotification("Downloading Model A", 0, false), summarizeDownloads(mapOf("a" to DownloadState.Downloading(-0.5f)), catalog))
        assertEquals(DownloadNotification("Downloading other", 50, false), summarizeDownloads(mapOf("other" to DownloadState.Downloading(0.5f)), catalog))
    }

    @Test fun `several downloads show their count and mean percent`() {
        assertEquals(
            DownloadNotification("Downloading 2 models", 30, false),
            summarizeDownloads(mapOf("a" to DownloadState.Downloading(0.2f), "b" to DownloadState.Downloading(0.4f)), catalog),
        )
        // An extracting one counts as 100.
        assertEquals(
            DownloadNotification("Downloading 2 models", 60, false),
            summarizeDownloads(mapOf("a" to DownloadState.Downloading(0.2f), "b" to DownloadState.Extracting), catalog),
        )
        assertEquals(
            DownloadNotification("Installing 2 models", 0, true),
            summarizeDownloads(mapOf("a" to DownloadState.Extracting, "b" to DownloadState.Extracting), catalog),
        )
    }

    @Test fun `the catalog is the default`() {
        val parakeet = MODEL_CATALOG.first()
        assertEquals(
            DownloadNotification("Downloading ${parakeet.name}", 10, false),
            summarizeDownloads(mapOf(parakeet.archive to DownloadState.Downloading(0.1f))),
        )
    }

    @Test fun `a refused foreground start drops only its own reservation`() {
        assertTrue(ModelDownloader.reserve(first))
        assertTrue(ModelDownloader.reserve(second))
        ModelDownloader.selectWhenDone(second)
        val events = mutableListOf<Pair<String, DownloadState>>()
        ModelDownloader.addListener { m, s -> events += m.archive to s }
        cancelRefusedForegroundStart(second)
        assertEquals(DownloadState.Downloading(0f), ModelDownloader.state(first))
        assertNull(ModelDownloader.state(second))
        assertTrue("a" in ModelDownloader.activeDownloads())
        assertFalse("b" in ModelDownloader.activeDownloads())
        assertNull(ModelDownloader.pendingSelection())
        val cantStart = "Downloads can't start right now. Try again later."
        assertEquals(cantStart, ModelDownloader.lastError(second))
        assertEquals(listOf("b" to DownloadState.Error(cantStart)), events)
        // Without a model nothing changes.
        cancelRefusedForegroundStart(null)
        assertEquals(DownloadState.Downloading(0f), ModelDownloader.state(first))
    }

    @Test fun `start results`() {
        assertEquals(listOf("STARTED", "ALREADY_RUNNING", "NO_SPACE", "REFUSED"), StartResult.entries.map { it.name })
    }
}
