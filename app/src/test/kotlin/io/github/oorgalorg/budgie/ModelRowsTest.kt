package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a model row shows (docs/specs/04-models-and-downloads.md, "The model row"). */
internal class ModelRowsTest {
    private val whisper = MODEL_CATALOG.first { it.archive == "sherpa-onnx-whisper-small" }
    private val legacy = MODEL_CATALOG.first { it.legacy }

    private fun row(
        model: Model = whisper,
        installed: Boolean = false,
        download: DownloadState? = null,
        lastError: UiText? = null,
        paused: Float? = null,
        selected: String? = null,
        pending: String? = null,
        deleting: Boolean = false,
        style: RowStyle = RowStyle.LIST,
        memory: PhoneMemory = PhoneMemory.FROM_6_GB,
        suggested: Suggested? = null,
    ) = modelRowState(ModelRowInput(model, installed, download, lastError, paused, selected, pending, deleting, style, memory, "th", suggested))

    private val both = RowStyle.entries

    @Test fun `legacy models show only while installed, and never in the assistant`() {
        assertFalse(row(model = legacy, style = RowStyle.LIST).visible)
        assertTrue(row(model = legacy, installed = true, style = RowStyle.LIST).visible)
        assertFalse(row(model = legacy, style = RowStyle.SETUP).visible)
        assertFalse(row(model = legacy, installed = true, style = RowStyle.SETUP).visible)
        for (style in both) {
            assertTrue(row(style = style).visible)
            assertTrue(row(installed = true, style = style).visible)
        }
    }

    @Test fun `the list's radio shows installed models and checks the selected one`() {
        assertFalse(row().radioVisible)
        assertTrue(row(installed = true).radioVisible)
        assertTrue(row(installed = true, selected = whisper.archive).checked)
        assertFalse(row(installed = true, selected = "other").checked)
        assertFalse("not installed: never checked", row(selected = whisper.archive).checked)
        assertFalse("the list ignores the pending selection", row(installed = true, pending = whisper.archive).checked)
    }

    @Test fun `the assistant's radio always shows, and the pending selection wins`() {
        val setup = RowStyle.SETUP
        assertTrue(row(style = setup).radioVisible)
        assertTrue(row(style = setup, selected = whisper.archive).checked)
        assertTrue(row(style = setup, selected = "other", pending = whisper.archive).checked)
        assertFalse(row(style = setup, selected = whisper.archive, pending = "other").checked)
        assertFalse(row(style = setup).checked)
    }

    @Test fun `progress shows the whole percent, clamped, or indeterminate while installing`() {
        for (style in both) {
            assertEquals(RowProgress.Hidden, row(style = style).progress)
            assertEquals(RowProgress.Hidden, row(installed = true, style = style).progress)
            assertEquals(RowProgress.Percent(0), row(download = DownloadState.Downloading(0f), style = style).progress)
            assertEquals(RowProgress.Percent(25), row(download = DownloadState.Downloading(0.256f), style = style).progress)
            assertEquals(RowProgress.Percent(99), row(download = DownloadState.Downloading(0.999f), style = style).progress)
            assertEquals(RowProgress.Percent(100), row(download = DownloadState.Downloading(1.5f), style = style).progress)
            assertEquals(RowProgress.Percent(0), row(download = DownloadState.Downloading(-0.2f), style = style).progress)
            assertEquals(RowProgress.Indeterminate, row(download = DownloadState.Extracting, style = style).progress)
        }
    }

    @Test fun `the subtitle shows progress, installing, the error, the pause or the model`() {
        for (style in both) {
            assertEquals(RowSubtitle.Progress(50), row(download = DownloadState.Downloading(0.5f), lastError = ui("old"), style = style).subtitle)
            assertEquals(RowSubtitle.Progress(100), row(download = DownloadState.Downloading(2f), style = style).subtitle)
            assertEquals(RowSubtitle.Installing, row(download = DownloadState.Extracting, style = style).subtitle)
            assertEquals(RowSubtitle.Failed(ui("No connection. Tap to continue.")), row(lastError = ui("No connection. Tap to continue."), paused = 0.4f, style = style).subtitle)
            assertEquals(RowSubtitle.Paused(45), row(paused = 0.456f, style = style).subtitle)
        }
        fun lines(row: ModelRowState) = (row.subtitle as RowSubtitle.Info).lines
        val modelLines = listOf(
            UiText(R.string.accuracy_fair),
            UiText(R.string.languages_whisper_including, UiText.Language("th")),
            UiText(R.string.fit_runs_well),
        )
        for (style in both) {
            assertEquals(modelLines + UiText(R.string.download_size, whisper.sizeMb), lines(row(style = style)))
            assertEquals(modelLines + UiText(R.string.model_installed, whisper.sizeMb), lines(row(installed = true, style = style)))
            assertEquals(
                "an installed model doesn't show an old error",
                modelLines + UiText(R.string.model_installed, whisper.sizeMb),
                lines(row(installed = true, lastError = ui("x"), style = style)),
            )
        }
        val issues = listOf(UiText(R.string.issue_fair, UiText.Language("th")), UiText(R.string.fit_may_be_slow))
        val second = row(style = RowStyle.SETUP, memory = PhoneMemory.UNDER_6_GB, suggested = Suggested(whisper, ui("Why"), issues))
        assertEquals(ui("Why"), (second.subtitle as RowSubtitle.Info).reason)
        assertEquals(issues, second.subtitle.issues)
        assertEquals(
            "said in red, so not again",
            listOf(
                UiText(R.string.accuracy_fair),
                UiText(R.string.languages_whisper_including, UiText.Language("th")),
                UiText(R.string.download_size, whisper.sizeMb),
            ),
            lines(second),
        )
    }

    @Test fun `the button downloads or cancels, in both styles`() {
        for (style in both) {
            val idle = row(style = style)
            assertEquals(RowButton.DOWNLOAD, idle.button)
            assertEquals(UiText(R.string.download_named, whisper.name), idle.buttonDescription)
            for (running in listOf(DownloadState.Downloading(0.3f), DownloadState.Extracting)) {
                val busy = row(download = running, style = style)
                assertEquals(RowButton.CANCEL, busy.button)
                assertEquals(UiText(R.string.cancel_download_of, whisper.name), busy.buttonDescription)
            }
            val installed = row(installed = true, style = style)
            assertEquals(RowButton.NONE, installed.button)
            assertNull(installed.buttonDescription)
            assertEquals(RowButton.DOWNLOAD, row(paused = 0.3f, style = style).button)
        }
        assertEquals("a legacy model isn't offered", RowButton.NONE, row(model = legacy).button)
        assertNull(row(model = legacy).buttonDescription)
    }

    @Test fun `delete shows in the list for installed models and paused downloads`() {
        val installed = row(installed = true)
        assertEquals(RowDelete.INSTALLED, installed.delete)
        assertEquals(UiText(R.string.delete_named, whisper.name), installed.deleteDescription)
        assertEquals(RowDelete.INSTALLED, row(model = legacy, installed = true).delete)
        assertEquals(RowDelete.NONE, row(installed = true, deleting = true).delete)
        assertEquals(RowDelete.NONE, row(installed = true, download = DownloadState.Downloading(0.1f)).delete)
        val paused = row(paused = 0.4f)
        assertEquals(RowDelete.PARTIAL, paused.delete)
        assertEquals(UiText(R.string.delete_the_paused_download_of, whisper.name), paused.deleteDescription)
        assertEquals(RowDelete.NONE, row(paused = 0.4f, download = DownloadState.Downloading(0.4f)).delete)
        val plain = row()
        assertEquals(RowDelete.NONE, plain.delete)
        assertNull(plain.deleteDescription)
        for (input in listOf(row(installed = true, style = RowStyle.SETUP), row(paused = 0.4f, style = RowStyle.SETUP))) {
            assertEquals("the assistant has no delete", RowDelete.NONE, input.delete)
            assertNull(input.deleteDescription)
        }
    }

    @Test fun `a tap selects, picks, downloads or does nothing`() {
        for (style in both) {
            assertEquals(RowTap.SELECT, row(installed = true, style = style).tap)
            assertEquals(RowTap.SELECT, row(installed = true, selected = whisper.archive, style = style).tap)
            assertEquals(RowTap.PICK, row(download = DownloadState.Downloading(0.2f), style = style).tap)
            assertEquals(RowTap.PICK, row(download = DownloadState.Extracting, style = style).tap)
            assertEquals(RowTap.DOWNLOAD, row(style = style).tap)
            assertEquals(RowTap.DOWNLOAD, row(paused = 0.2f, lastError = ui("x"), style = style).tap)
            assertEquals(RowTap.NONE, row(installed = true, deleting = true, style = style).tap)
            assertEquals(RowTap.NONE, row(download = DownloadState.Downloading(0.2f), deleting = true, style = style).tap)
        }
        assertEquals(RowTap.NONE, row(model = legacy).tap)
        assertEquals(RowTap.SELECT, row(model = legacy, installed = true).tap)
    }
}
