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
        assertEquals(
            DownloadNotification(UiText(R.string.downloading_named, "Model A"), 37, false),
            summarizeDownloads(mapOf("a" to DownloadState.Downloading(0.375f)), catalog),
        )
        assertEquals(
            DownloadNotification(UiText(R.string.installing_named, "Model B"), 0, true),
            summarizeDownloads(mapOf("b" to DownloadState.Extracting), catalog),
        )
        // Clamped, and an archive that isn't in the catalog shows as itself.
        assertEquals(
            DownloadNotification(UiText(R.string.downloading_named, "Model A"), 100, false),
            summarizeDownloads(mapOf("a" to DownloadState.Downloading(1.2f)), catalog),
        )
        assertEquals(
            DownloadNotification(UiText(R.string.downloading_named, "Model A"), 0, false),
            summarizeDownloads(mapOf("a" to DownloadState.Downloading(-0.5f)), catalog),
        )
        assertEquals(
            DownloadNotification(UiText(R.string.downloading_named, "other"), 50, false),
            summarizeDownloads(mapOf("other" to DownloadState.Downloading(0.5f)), catalog),
        )
    }

    @Test fun `several downloads show their count and mean percent`() {
        assertEquals(
            DownloadNotification(UiText.Plural(R.plurals.downloading_models, 2), 30, false),
            summarizeDownloads(mapOf("a" to DownloadState.Downloading(0.2f), "b" to DownloadState.Downloading(0.4f)), catalog),
        )
        // An extracting one counts as 100.
        assertEquals(
            DownloadNotification(UiText.Plural(R.plurals.downloading_models, 2), 60, false),
            summarizeDownloads(mapOf("a" to DownloadState.Downloading(0.2f), "b" to DownloadState.Extracting), catalog),
        )
        assertEquals(
            DownloadNotification(UiText.Plural(R.plurals.installing_models, 2), 0, true),
            summarizeDownloads(mapOf("a" to DownloadState.Extracting, "b" to DownloadState.Extracting), catalog),
        )
    }

    @Test fun `the catalog is the default`() {
        val offered = MODEL_CATALOG.first()
        assertEquals(
            DownloadNotification(UiText(R.string.downloading_named, offered.name), 10, false),
            summarizeDownloads(mapOf(offered.archive to DownloadState.Downloading(0.1f))),
        )
    }
}
