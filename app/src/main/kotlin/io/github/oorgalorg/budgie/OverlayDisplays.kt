package io.github.oorgalorg.budgie

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.hardware.display.DisplayManager
import android.os.Build
import android.view.Display
import android.view.WindowManager
import android.view.accessibility.AccessibilityWindowInfo

/**
 * Which display the floating button uses. The stored value is empty for the main screen, else
 * the display name. Display ids are not stable across devices.
 */
internal data class OverlayScreen(
    val id: Int,
    val name: String,
    val flags: Int,
    val state: Int,
    val valid: Boolean,
    val width: Int,
    val height: Int,
)

internal object OverlayDisplays {
    /** Stored value for the default display. */
    const val MAIN = ""

    // Values from android.view.Display, kept here so the rules stay JVM-testable.
    // FLAG_PRIVATE is 1<<2. Bit 0 is FLAG_SUPPORTS_PROTECTED_BUFFERS, which the Thor's screens set.
    const val FLAG_PRIVATE = 1 shl 2
    const val STATE_OFF = 1

    fun storedKey(screen: OverlayScreen): String =
        if (screen.id == Display.DEFAULT_DISPLAY) MAIN
        else screen.name.ifBlank { "Display ${screen.id}" }

    fun eligible(screen: OverlayScreen): Boolean =
        screen.valid && screen.flags and FLAG_PRIVATE == 0 && screen.state != STATE_OFF

    fun pick(stored: String, screens: List<OverlayScreen>): OverlayScreen {
        val main = screens.first { it.id == Display.DEFAULT_DISPLAY }
        if (stored.isEmpty()) return main
        return screens.firstOrNull { eligible(it) && storedKey(it) == stored } ?: main
    }

    fun choices(screens: List<OverlayScreen>): List<Pair<String, UiText>> {
        val shown = screens.filter { it.id == Display.DEFAULT_DISPLAY || eligible(it) }
        return shown.map { screen ->
            val key = storedKey(screen)
            val label = if (key == MAIN) UiText(R.string.main_screen) else UiText.Raw("${storedKey(screen)} (${screen.width}×${screen.height})")
            key to label
        }
    }

    fun screens(context: Context): List<OverlayScreen> {
        val manager = context.getSystemService(DisplayManager::class.java) ?: return emptyList()
        return manager.displays.map(::from)
    }

    fun chosen(context: Context, stored: String): Display {
        val manager = context.getSystemService(DisplayManager::class.java)
        val screens = screens(context)
        val picked = if (screens.any { it.id == Display.DEFAULT_DISPLAY }) pick(stored, screens) else null
        val id = picked?.id ?: Display.DEFAULT_DISPLAY
        return manager?.getDisplay(id) ?: manager?.getDisplay(Display.DEFAULT_DISPLAY)
            ?: error("No default display")
    }

    fun windowContext(service: AccessibilityService, display: Display): Context {
        val type = WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY
        return if (Build.VERSION.SDK_INT >= 31) {
            service.createWindowContext(display, type, null)
        } else {
            service.createDisplayContext(display).createWindowContext(type, null)
        }
    }

    private fun from(display: Display): OverlayScreen {
        val mode = display.mode
        return OverlayScreen(
            id = display.displayId,
            name = display.name.orEmpty(),
            flags = display.flags,
            state = display.state,
            valid = display.isValid,
            width = mode.physicalWidth,
            height = mode.physicalHeight,
        )
    }
}

/** Interactive windows on every display. [AccessibilityService.getWindows] is the default display only. */
internal fun AccessibilityService.allInteractiveWindows(): List<AccessibilityWindowInfo> = try {
    val byDisplay = windowsOnAllDisplays
    ArrayList<AccessibilityWindowInfo>().also { out ->
        for (i in 0 until byDisplay.size()) out.addAll(byDisplay.valueAt(i))
    }
} catch (_: Exception) {
    windows
}
