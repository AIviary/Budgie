package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The service's pure parts (docs/specs/04-models-and-downloads.md, "The service"). */
internal class DownloadServiceTest {
    private fun model(name: String, archive: String) = Model(
        name, archive, 10, Accuracy.FAIR, ModelLanguages.ENGLISH, ModelFamily.WHISPER,
        ModelSource.Archive("https://example.test/$archive.tar.bz2", 1, "0".repeat(64)),
    )

    private val first = model("Model A", "a")
    private val second = model("Model B", "b")
    private val catalog = listOf(first, second)

    @Test fun `nothing running means no notification`() {
        assertNull(summarizeDownloads(emptyMap(), catalog))
    }

    @Test fun `one download shows its name and percent, or installing`() {
        assertShown(
            DownloadNotification(ui("Downloading Model A"), 37, false),
            summarizeDownloads(mapOf("a" to DownloadState.Downloading(0.375f)), catalog),
        )
        assertShown(DownloadNotification(ui("Installing Model B"), 0, true), summarizeDownloads(mapOf("b" to DownloadState.Extracting), catalog))
        // Clamped, and an archive that isn't in the catalog shows as itself.
        assertShown(DownloadNotification(ui("Downloading Model A"), 100, false), summarizeDownloads(mapOf("a" to DownloadState.Downloading(1.2f)), catalog))
        assertShown(DownloadNotification(ui("Downloading Model A"), 0, false), summarizeDownloads(mapOf("a" to DownloadState.Downloading(-0.5f)), catalog))
        assertShown(DownloadNotification(ui("Downloading other"), 50, false), summarizeDownloads(mapOf("other" to DownloadState.Downloading(0.5f)), catalog))
    }

    @Test fun `several downloads show their count and mean percent`() {
        assertShown(
            DownloadNotification(ui("Downloading 2 models"), 30, false),
            summarizeDownloads(mapOf("a" to DownloadState.Downloading(0.2f), "b" to DownloadState.Downloading(0.4f)), catalog),
        )
        // An extracting one counts as 100.
        assertShown(
            DownloadNotification(ui("Downloading 2 models"), 60, false),
            summarizeDownloads(mapOf("a" to DownloadState.Downloading(0.2f), "b" to DownloadState.Extracting), catalog),
        )
        assertShown(
            DownloadNotification(ui("Installing 2 models"), 0, true),
            summarizeDownloads(mapOf("a" to DownloadState.Extracting, "b" to DownloadState.Extracting), catalog),
        )
    }

    @Test fun `the catalog is the default`() {
        val parakeet = MODEL_CATALOG.first()
        assertShown(
            DownloadNotification(ui("Downloading ${parakeet.name}"), 10, false),
            summarizeDownloads(mapOf(parakeet.archive to DownloadState.Downloading(0.1f))),
        )
    }

    @Test fun `start results`() {
        assertEquals(listOf("STARTED", "ALREADY_RUNNING", "NO_SPACE", "REFUSED"), StartResult.entries.map { it.name })
    }
}
