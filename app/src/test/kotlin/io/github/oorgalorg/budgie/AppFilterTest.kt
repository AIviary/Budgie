package io.github.oorgalorg.budgie

import android.view.accessibility.AccessibilityEvent.TYPE_VIEW_FOCUSED
import android.view.accessibility.AccessibilityEvent.TYPE_WINDOWS_CHANGED
import android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_CONTENT_CHANGED
import android.view.accessibility.AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED
import android.view.accessibility.AccessibilityEvent.WINDOWS_CHANGE_ACTIVE
import android.view.accessibility.AccessibilityEvent.WINDOWS_CHANGE_ADDED
import android.view.accessibility.AccessibilityEvent.WINDOWS_CHANGE_BOUNDS
import android.view.accessibility.AccessibilityEvent.WINDOWS_CHANGE_FOCUSED
import android.view.accessibility.AccessibilityEvent.WINDOWS_CHANGE_REMOVED
import android.view.accessibility.AccessibilityEvent.WINDOWS_CHANGE_TITLE
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The app list: where the button may show, and what the service follows for it. */
class AppFilterTest {
    private val none = AppFilter(onlyListed = false, apps = emptySet())
    private val hidden = AppFilter(onlyListed = false, apps = setOf("com.bank", "com.game"))
    private val only = AppFilter(onlyListed = true, apps = setOf("com.chat"))

    @Test fun `an empty list allows every app in both modes`() {
        for (filter in listOf(none, none.copy(onlyListed = true))) {
            assertFalse(filter.isActive)
            assertTrue(filter.allows("com.chat"))
            assertTrue(filter.allows(null))
        }
    }

    @Test fun `hide mode refuses only the listed apps`() {
        assertFalse(hidden.allows("com.bank"))
        assertTrue(hidden.allows("com.chat"))
        assertTrue("an app not known yet", hidden.allows(null))
    }

    @Test fun `show-only mode allows only the listed apps`() {
        assertTrue(only.allows("com.chat"))
        assertFalse(only.allows("com.bank"))
        assertFalse("an app not known yet", only.allows(null))
    }

    @Test fun `package names are compared whole`() {
        assertTrue(hidden.allows("com.bank.notes"))
        assertTrue(hidden.allows("com.Bank"))
    }

    @Test fun `the stored list round-trips and skips blank lines`() {
        val apps = setOf("com.b", "com.a")
        assertEquals("com.a\ncom.b", AppFilter.format(apps))
        assertEquals(apps, AppFilter.parse(AppFilter.format(apps)))
        assertEquals(setOf("com.a", "com.b"), AppFilter.parse(" com.a \r\n\n com.b\n"))
        assertEquals(emptySet<String>(), AppFilter.parse(AppFilter.format(emptySet())))
    }

    @Test fun `the prefs give the filter, and an unknown mode hides`() {
        assertEquals(none, AppFilter.from(FakePrefs()))
        assertEquals(hidden, AppFilter.from(FakePrefs(Prefs.APP_LIST to "com.bank\ncom.game")))
        assertEquals(only, AppFilter.from(FakePrefs(Prefs.APP_LIST to "com.chat", Prefs.APP_LIST_MODE to "show")))
        assertFalse(AppFilter.from(FakePrefs(Prefs.APP_LIST to "com.chat", Prefs.APP_LIST_MODE to "later")).onlyListed)
        assertEquals(setOf("app_list", "app_list_mode"), AppFilter.KEYS)
    }

    @Test fun `the summary counts the apps`() {
        assertEquals(UiText(R.string.the_floating_button_can_show), none.summary())
        assertEquals(UiText(R.string.the_floating_button_can_show), none.copy(onlyListed = true).summary())
        assertEquals(UiText.Plural(R.plurals.hidden_in_apps, 2), hidden.summary())
        assertEquals(UiText.Plural(R.plurals.shown_only_in_apps, 1), only.summary())
    }

    @Test fun `an app's own row says what the list means there, and a tap turns it around`() {
        assertEquals(UiText(R.string.hidden_here), hidden.describe("com.bank"))
        assertEquals(UiText(R.string.shows_here), hidden.describe("com.chat"))
        assertEquals(UiText(R.string.shows_here), only.describe("com.chat"))
        assertEquals(UiText(R.string.hidden_here), only.describe("com.bank"))
        // An empty list hides nothing, also in "only" mode.
        assertEquals(UiText(R.string.shows_in_every_app_tap), none.copy(onlyListed = true).describe("com.chat"))
        assertEquals(UiText(R.string.shows_here), none.describe("com.chat"))
        assertEquals(setOf("com.game"), hidden.toggled("com.bank"))
        assertEquals(setOf("com.chat", "com.bank"), only.toggled("com.bank"))
    }

    @Test fun `listed apps come first, by name, and one no longer installed stays`() {
        val installed = listOf(
            AppEntry("com.z", "zebra"), AppEntry("com.a", "Apple"), AppEntry("com.m", "Mail"),
            // Two launcher icons of one app.
            AppEntry("com.a", "Apple"),
        )
        assertEquals(
            listOf(AppEntry("com.gone", "com.gone", installed = false), AppEntry("com.z", "zebra"), AppEntry("com.a", "Apple"), AppEntry("com.m", "Mail")),
            appEntries(installed, setOf("com.z", "com.gone")),
        )
    }

    @Test fun `the hot bar list keeps only the apps that already remember a pick`() {
        val installed = listOf(
            AppEntry("com.z", "zebra"), AppEntry("com.a", "Apple"), AppEntry("com.m", "Mail"),
        )
        assertEquals(
            listOf(AppEntry("com.a", "Apple"), AppEntry("com.gone", "com.gone", installed = false)),
            configuredApps(installed, setOf("com.a", "com.gone")),
        )
        assertEquals(emptyList<AppEntry>(), configuredApps(installed, emptySet()))
    }

    @Test fun `hot bar search finds installed apps with no saved settings`() {
        val installed = listOf(
            AppEntry("com.z", "zebra"), AppEntry("com.a", "Apple"), AppEntry("com.m", "Mail"),
        )
        assertEquals(
            listOf(AppEntry("com.a", "Apple")),
            hotBarVisibleApps(installed, setOf("com.a"), ""),
        )
        assertEquals(
            listOf(AppEntry("com.m", "Mail")),
            hotBarVisibleApps(installed, setOf("com.a"), "mail"),
        )
        assertEquals(
            listOf(AppEntry("com.z", "zebra")),
            hotBarVisibleApps(installed, emptySet(), "zeb"),
        )
    }

    @Test fun `the app in front is followed only when the answer needs it`() {
        for (hooks in listOf(true, false)) for (typing in listOf(true, false)) {
            assertFalse(followsFrontApp(typing, hooks, none))
        }
        assertFalse("the input names its app", followsFrontApp(onlyWhileTyping = true, hasHooks = true, filter = hidden))
        assertTrue(followsFrontApp(onlyWhileTyping = true, hasHooks = false, filter = hidden))
        assertTrue(followsFrontApp(onlyWhileTyping = false, hasHooks = true, filter = hidden))
        assertTrue(followsFrontApp(onlyWhileTyping = false, hasHooks = false, filter = only))
    }

    @Test fun `the hot bar's memory follows the app in front only where nothing else names it`() {
        for (hooks in listOf(true, false)) for (typing in listOf(true, false)) {
            assertEquals(!hooks && !typing, followsFrontApp(typing, hooks, none, remembersByApp = true))
        }
    }

    @Test fun `Android is asked for no more events than needed`() {
        assertEquals(0, wantedEvents(onlyWhileTyping = false, hasHooks = true, followsApp = false))
        assertEquals(0, wantedEvents(onlyWhileTyping = false, hasHooks = false, followsApp = false))
        assertEquals(TYPE_WINDOWS_CHANGED, wantedEvents(onlyWhileTyping = true, hasHooks = true, followsApp = false))
        val legacy = TYPE_WINDOWS_CHANGED or TYPE_WINDOW_STATE_CHANGED or TYPE_VIEW_FOCUSED
        assertEquals(legacy, wantedEvents(onlyWhileTyping = true, hasHooks = false, followsApp = false))
        assertEquals(legacy, wantedEvents(onlyWhileTyping = true, hasHooks = false, followsApp = true))
        // Content changes come often: only while a field that can disappear unnoticed is watched.
        assertEquals(
            TYPE_WINDOWS_CHANGED or TYPE_WINDOW_CONTENT_CHANGED,
            wantedEvents(onlyWhileTyping = true, hasHooks = true, followsApp = false, watchesField = true),
        )
        assertEquals(0, wantedEvents(onlyWhileTyping = false, hasHooks = true, followsApp = false, watchesField = true))
        val apps = TYPE_WINDOWS_CHANGED or TYPE_WINDOW_STATE_CHANGED
        assertEquals(apps, wantedEvents(onlyWhileTyping = false, hasHooks = true, followsApp = true))
        assertEquals(apps, wantedEvents(onlyWhileTyping = false, hasHooks = false, followsApp = true))
        // Hide the button while the keyboard is open: window events, also in "always" mode.
        assertEquals(
            TYPE_WINDOWS_CHANGED,
            wantedEvents(onlyWhileTyping = false, hasHooks = true, followsApp = false, watchesKeyboard = true),
        )
    }

    @Test fun `which window changes matter`() {
        for (change in listOf(0, WINDOWS_CHANGE_ADDED, WINDOWS_CHANGE_REMOVED, WINDOWS_CHANGE_ADDED or WINDOWS_CHANGE_BOUNDS)) {
            assertTrue("$change", changesKeyboard(change))
            assertTrue("$change", changesFrontApp(change))
        }
        assertFalse(changesKeyboard(WINDOWS_CHANGE_FOCUSED))
        assertTrue(changesFrontApp(WINDOWS_CHANGE_FOCUSED or WINDOWS_CHANGE_ACTIVE))
        for (change in listOf(WINDOWS_CHANGE_BOUNDS, WINDOWS_CHANGE_TITLE)) assertFalse("$change", changesFrontApp(change))
    }
}
