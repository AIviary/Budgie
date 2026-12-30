package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class OverlayDisplaysTest {
    private val main = screen(id = 0, name = "Built-in Screen", width = 1920, height = 1080)
    private val bottom = screen(id = 4, name = "Screen-2", width = 1240, height = 1080)
    private val off = screen(id = 4, name = "Screen-2", width = 1240, height = 1080, state = OverlayDisplays.STATE_OFF)
    private val privateDisplay = screen(id = 7, name = "Virtual", flags = OverlayDisplays.FLAG_PRIVATE)
    /** Flags from the Thor dump: secure, protected buffers, presentation, trusted. */
    private val thorBottom = screen(
        id = 4, name = "Screen-2", width = 1240, height = 1080,
        flags = (1 shl 0) or (1 shl 1) or (1 shl 3) or (1 shl 7),
    )

    @Test fun `the main screen stores an empty key`() {
        assertEquals("", OverlayDisplays.storedKey(main))
        assertEquals("Screen-2", OverlayDisplays.storedKey(bottom))
        assertEquals("Display 2", OverlayDisplays.storedKey(screen(id = 2, name = "")))
    }

    @Test fun `a private or off display is not eligible`() {
        assertTrue(OverlayDisplays.eligible(main))
        assertTrue(OverlayDisplays.eligible(bottom))
        assertTrue(OverlayDisplays.eligible(thorBottom))
        assertFalse(OverlayDisplays.eligible(off))
        assertFalse(OverlayDisplays.eligible(privateDisplay))
        assertFalse(OverlayDisplays.eligible(screen(id = 4, name = "Screen-2", valid = false)))
    }

    @Test fun `pick uses the stored name and falls back to the main screen`() {
        val screens = listOf(main, bottom)
        assertEquals(main, OverlayDisplays.pick("", screens))
        assertEquals(bottom, OverlayDisplays.pick("Screen-2", screens))
        assertEquals(main, OverlayDisplays.pick("Screen-2", listOf(main, off)))
        assertEquals(main, OverlayDisplays.pick("Missing", screens))
    }

    @Test fun `choices list the main screen first and skip private displays`() {
        val labels = OverlayDisplays.choices(listOf(main, thorBottom, privateDisplay, off))
        assertEquals(
            listOf("" to "Main screen", "Screen-2" to "Screen-2 (1240×1080)"),
            labels,
        )
    }

    private fun screen(
        id: Int,
        name: String,
        flags: Int = 0,
        state: Int = 2,
        valid: Boolean = true,
        width: Int = 1080,
        height: Int = 1920,
    ) = OverlayScreen(id, name, flags, state, valid, width, height)
}
