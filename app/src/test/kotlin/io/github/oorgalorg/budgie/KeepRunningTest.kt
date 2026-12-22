package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Locale

/** The rules of the maker table and the pure functions of [KeepRunning] (docs/specs/08-phone-makers.md). */
class KeepRunningTest {

    private val table = KeepRunning.TABLE
    private val allSteps = table.flatMap { entry -> entry.steps.map { entry.maker to it } }

    private fun stepsOf(maker: Maker) = table.single { it.maker == maker }.steps

    private val appInfo = OpenTarget.Action("android.settings.APPLICATION_DETAILS_SETTINGS", "package:com.example")
    private val batteryList = OpenTarget.Action("android.settings.IGNORE_BATTERY_OPTIMIZATION_SETTINGS", null)
    private val powerUsage = OpenTarget.Action("android.intent.action.POWER_USAGE_SUMMARY", null)

    // --- Table rules ---

    @Test
    fun `one entry per maker in matching order, OTHER last with no names`() {
        assertEquals(
            listOf(
                Maker.XIAOMI, Maker.SAMSUNG, Maker.HONOR, Maker.HUAWEI, Maker.OPPO,
                Maker.VIVO, Maker.ASUS, Maker.MEIZU, Maker.TRANSSION, Maker.OTHER,
            ),
            table.map { it.maker },
        )
        assertEquals(Maker.entries.toSet(), table.map { it.maker }.toSet())
        assertTrue(table.last().names.isEmpty())
        for (maker in Maker.entries) assertEquals(maker, KeepRunning.entry(maker).maker)
        assertEquals(table.first { it.maker == Maker.HUAWEI }, KeepRunning.entry(Maker.HUAWEI))
    }

    @Test
    fun `names are lowercase whole tokens, none in two entries`() {
        val names = table.flatMap { it.names }
        assertEquals(names.distinct(), names)
        for (name in names) assertTrue(name, Regex("[a-z0-9]+").matches(name))
        for (entry in table.dropLast(1)) assertTrue(entry.maker.name, entry.names.isNotEmpty())
    }

    @Test
    fun `every maker has at least one step`() {
        for (entry in table) assertTrue(entry.maker.name, entry.steps.isNotEmpty())
        assertEquals("Allow Autostart", stepsOf(Maker.XIAOMI).first().title)
        assertEquals(1, stepsOf(Maker.OTHER).size)
    }

    @Test
    fun `every step ends with app info, and app info appears once`() {
        for ((maker, step) in allSteps) {
            assertEquals("$maker ${step.title}", Fallback.APP_INFO, step.fallbacks.last())
            assertEquals("$maker ${step.title}", 1, step.fallbacks.count { it == Fallback.APP_INFO })
        }
    }

    @Test
    fun `the battery list only where the how-to describes it, and first there`() {
        for ((maker, step) in allSteps) {
            val describesList = step.howTo.contains("All apps")
            assertEquals("$maker ${step.title}", describesList, Fallback.BATTERY_LIST in step.fallbacks)
            if (describesList) assertEquals("$maker ${step.title}", Fallback.BATTERY_LIST, step.fallbacks.first())
        }
        val withList = allSteps.filter { (_, step) -> Fallback.BATTERY_LIST in step.fallbacks }
        assertEquals(
            listOf(Maker.HONOR to stepsOf(Maker.HONOR)[1], Maker.HUAWEI to stepsOf(Maker.HUAWEI)[1]),
            withList,
        )
    }

    @Test
    fun `the battery screen only for Samsung's never-sleeping step`() {
        val withPowerUsage = allSteps.filter { (_, step) -> Fallback.POWER_USAGE in step.fallbacks }
        assertEquals(listOf(Maker.SAMSUNG to stepsOf(Maker.SAMSUNG)[1]), withPowerUsage)
        assertEquals(listOf(Fallback.POWER_USAGE, Fallback.APP_INFO), stepsOf(Maker.SAMSUNG)[1].fallbacks)
    }

    @Test
    fun `screen strings are package slash full class, none twice in a step`() {
        for ((maker, step) in allSteps) {
            for (screen in step.screens) {
                assertEquals("$maker $screen", 1, screen.count { it == '/' })
                val (pkg, cls) = screen.split('/')
                assertTrue("$maker $screen", pkg.isNotEmpty())
                assertTrue("$maker $screen", cls.isNotEmpty() && !cls.startsWith("."))
                assertEquals("$maker $screen", screen.trim(), screen)
            }
            assertEquals("$maker ${step.title}", step.screens.distinct(), step.screens)
        }
    }

    @Test
    fun `screens from before Android 11 and OPPO's permissions hub are gone`() {
        for ((maker, step) in allSteps) {
            for (screen in step.screens) {
                assertFalse("$maker $screen", screen.endsWith("optimize.process.ProtectActivity"))
                assertFalse("$maker $screen", screen.startsWith("com.oppo.safe/"))
                assertFalse("$maker $screen", screen.endsWith("com.coloros.privacypermissionsentry.PermissionTopActivity"))
            }
        }
    }

    @Test
    fun `Huawei and Honor each open their own system manager`() {
        val huawei = stepsOf(Maker.HUAWEI).flatMap { it.screens }
        val honor = stepsOf(Maker.HONOR).flatMap { it.screens }
        assertTrue(huawei.isNotEmpty() && honor.isNotEmpty())
        for (screen in huawei) assertTrue(screen, screen.startsWith("com.huawei.systemmanager/com.huawei.systemmanager."))
        for (screen in honor) assertTrue(screen, screen.startsWith("com.hihonor.systemmanager/com.hihonor.systemmanager."))
    }

    @Test
    fun `status sources`() {
        assertEquals(StatusSource.XIAOMI_AUTOSTART, stepsOf(Maker.XIAOMI)[0].status)
        for (step in stepsOf(Maker.OPPO) + stepsOf(Maker.VIVO)) assertEquals(step.title, StatusSource.NONE, step.status)
        assertEquals(StatusSource.BATTERY_ALLOWLIST, stepsOf(Maker.HUAWEI)[1].status)
        assertEquals(StatusSource.BATTERY_ALLOWLIST, stepsOf(Maker.HONOR)[1].status)
        assertEquals(StatusSource.BATTERY_ALLOWLIST, stepsOf(Maker.OTHER)[0].status)
        val autostart = allSteps.filter { (_, step) -> step.status == StatusSource.XIAOMI_AUTOSTART }
        assertEquals(listOf(Maker.XIAOMI), autostart.map { it.first })
    }

    @Test
    fun `recents lock for every maker`() {
        val expected = mapOf(
            Maker.XIAOMI to RecentsLock.LOCK,
            Maker.SAMSUNG to RecentsLock.KEEP_OPEN,
            Maker.HONOR to RecentsLock.LOCK,
            Maker.HUAWEI to RecentsLock.LOCK,
            Maker.OPPO to RecentsLock.LOCK,
            Maker.VIVO to RecentsLock.LOCK,
            Maker.ASUS to RecentsLock.NONE,
            Maker.MEIZU to RecentsLock.LOCK,
            Maker.TRANSSION to RecentsLock.LOCK,
            Maker.OTHER to RecentsLock.NONE,
        )
        assertEquals(expected, table.associate { it.maker to it.recentsLock })
    }

    @Test
    fun `a one-sentence how-to has no final period, several sentences have them all`() {
        for ((maker, step) in allSteps) {
            val sentences = step.howTo.contains(". ")
            assertEquals("$maker ${step.title}", sentences, step.howTo.endsWith("."))
        }
    }

    // --- detect ---

    @Test
    fun `detects the makers the old tests covered`() {
        assertEquals(Maker.XIAOMI, KeepRunning.detect("Xiaomi", "POCO"))
        assertEquals(Maker.XIAOMI, KeepRunning.detect("", "Redmi"))
        assertEquals(Maker.SAMSUNG, KeepRunning.detect("samsung", "samsung"))
        assertEquals(Maker.HONOR, KeepRunning.detect("HONOR", "HONOR"))
        assertEquals(Maker.HUAWEI, KeepRunning.detect("HUAWEI", "HUAWEI"))
        assertEquals(Maker.OPPO, KeepRunning.detect("OnePlus", "OnePlus"))
        assertEquals(Maker.OPPO, KeepRunning.detect("realme", "realme"))
        assertEquals(Maker.VIVO, KeepRunning.detect("vivo", "iQOO"))
        assertEquals(Maker.TRANSSION, KeepRunning.detect("TECNO MOBILE LIMITED", "TECNO"))
        assertEquals(Maker.OTHER, KeepRunning.detect("Google", "google"))
    }

    @Test
    fun `detects the makers the old tests missed`() {
        assertEquals(Maker.ASUS, KeepRunning.detect("asus", "asus"))
        assertEquals(Maker.ASUS, KeepRunning.detect("ASUSTeK Computer Inc.", ""))
        assertEquals(Maker.MEIZU, KeepRunning.detect("Meizu", "meizu"))
        assertEquals(Maker.TRANSSION, KeepRunning.detect("INFINIX MOBILITY LIMITED", "Infinix"))
        assertEquals(Maker.TRANSSION, KeepRunning.detect("itel", "itel"))
        assertEquals(Maker.OPPO, KeepRunning.detect("OPPO", "OPPO"))
    }

    @Test
    fun `every name selects its maker, from the manufacturer or the brand`() {
        for (entry in table) {
            for (name in entry.names) {
                assertEquals(name, entry.maker, KeepRunning.detect(name, ""))
                assertEquals(name, entry.maker, KeepRunning.detect("", name))
                assertEquals(name, entry.maker, KeepRunning.detect(name.uppercase(), "Unknown"))
                assertEquals(name, entry.maker, KeepRunning.detect("Some Corp.", "${name.uppercase()}-Phone"))
            }
        }
    }

    @Test
    fun `Honor phones made by Huawei get Huawei's entry`() {
        assertEquals(Maker.HUAWEI, KeepRunning.detect("HUAWEI", "HONOR"))
    }

    @Test
    fun `names match whole words only`() {
        assertEquals(Maker.OTHER, KeepRunning.detect("Kitel", "Kitel"))
        assertEquals(Maker.OTHER, KeepRunning.detect("Vivolink", "Vivolink"))
        assertEquals(Maker.OTHER, KeepRunning.detect("Samsungite", "x"))
        assertEquals(Maker.OTHER, KeepRunning.detect("Spoco", "Honorable"))
        assertEquals(Maker.OTHER, KeepRunning.detect("Asustekx", "realmes"))
    }

    @Test
    fun `tokens split at anything that isn't a lowercase letter or a digit`() {
        assertEquals(Maker.XIAOMI, KeepRunning.detect("Foo_Xiaomi", ""))
        assertEquals(Maker.VIVO, KeepRunning.detect("", "vivo/iqoo-2"))
        assertEquals(Maker.OPPO, KeepRunning.detect("  OnePlus  ", ""))
        assertEquals(Maker.SAMSUNG, KeepRunning.detect("Samsung\u00A0Electronics", ""))
    }

    @Test
    fun `the manufacturer decides before the brand`() {
        assertEquals(Maker.XIAOMI, KeepRunning.detect("Xiaomi", "HONOR"))
        assertEquals(Maker.MEIZU, KeepRunning.detect("Meizu", "Xiaomi"))
        assertEquals(Maker.TRANSSION, KeepRunning.detect("itel", "samsung"))
        assertEquals(Maker.OPPO, KeepRunning.detect("Unknown Ltd", "realme"))
    }

    @Test
    fun `within one name, table order decides between two makers`() {
        assertEquals(Maker.HONOR, KeepRunning.detect("Huawei Honor", ""))
        assertEquals(Maker.XIAOMI, KeepRunning.detect("Poco Samsung", ""))
    }

    @Test
    fun `empty names give OTHER`() {
        assertEquals(Maker.OTHER, KeepRunning.detect("", ""))
        assertEquals(Maker.OTHER, KeepRunning.detect(" ", "-"))
    }

    @Test
    fun `detection doesn't depend on the default locale`() {
        val saved = Locale.getDefault()
        try {
            Locale.setDefault(Locale.forLanguageTag("tr-TR"))
            assertEquals(Maker.TRANSSION, KeepRunning.detect("ITEL", "ITEL"))
            assertEquals(Maker.XIAOMI, KeepRunning.detect("XIAOMI", ""))
            assertEquals(Maker.TRANSSION, KeepRunning.detect("", "INFINIX"))
        } finally {
            Locale.setDefault(saved)
        }
    }

    // --- candidates ---

    @Test
    fun `Xiaomi's battery step sends this app's name and label to both screens`() {
        val extras = mapOf("package_name" to "com.example", "package_label" to "Budgie")
        assertEquals(
            listOf(
                OpenTarget.Screen("com.miui.securitycenter", "com.miui.appmanager.ApplicationsDetailsActivity", extras),
                OpenTarget.Screen("com.miui.powerkeeper", "com.miui.powerkeeper.ui.HiddenAppsConfigActivity", extras),
                appInfo,
            ),
            KeepRunning.candidates(stepsOf(Maker.XIAOMI)[1], "com.example"),
        )
        val screen = KeepRunning.candidates(stepsOf(Maker.XIAOMI)[1], "com.example").first() as OpenTarget.Screen
        assertEquals(listOf("package_name", "package_label"), screen.extras.keys.toList())
    }

    @Test
    fun `the label stays Budgie in test builds, the package follows the app`() {
        val test = KeepRunning.candidates(stepsOf(Maker.XIAOMI)[1], "io.github.oorgalorg.budgie.test")
        assertEquals(
            mapOf("package_name" to "io.github.oorgalorg.budgie.test", "package_label" to "Budgie"),
            (test.first() as OpenTarget.Screen).extras,
        )
        assertEquals(
            OpenTarget.Action("android.settings.APPLICATION_DETAILS_SETTINGS", "package:io.github.oorgalorg.budgie.test"),
            test.last(),
        )
    }

    @Test
    fun `Xiaomi's autostart step sends no extras`() {
        assertEquals(
            listOf(
                OpenTarget.Screen(
                    "com.miui.securitycenter", "com.miui.permcenter.autostart.AutoStartManagementActivity", emptyMap(),
                ),
                appInfo,
            ),
            KeepRunning.candidates(stepsOf(Maker.XIAOMI)[0], "com.example"),
        )
    }

    @Test
    fun `Huawei and Honor's battery step opens the battery list before app info`() {
        assertEquals(listOf(batteryList, appInfo), KeepRunning.candidates(stepsOf(Maker.HUAWEI)[1], "com.example"))
        assertEquals(listOf(batteryList, appInfo), KeepRunning.candidates(stepsOf(Maker.HONOR)[1], "com.example"))
    }

    @Test
    fun `Samsung's never-sleeping step tries Device care, then Android's battery screen, then app info`() {
        assertEquals(
            listOf(
                OpenTarget.Screen("com.samsung.android.lool", "com.samsung.android.sm.battery.ui.BatteryActivity", emptyMap()),
                OpenTarget.Screen("com.samsung.android.sm", "com.samsung.android.sm.battery.ui.BatteryActivity", emptyMap()),
                powerUsage,
                appInfo,
            ),
            KeepRunning.candidates(stepsOf(Maker.SAMSUNG)[1], "com.example"),
        )
    }

    @Test
    fun `other phones open app info only`() {
        assertEquals(listOf(appInfo), KeepRunning.candidates(stepsOf(Maker.OTHER)[0], "com.example"))
    }

    @Test
    fun `for every step the screens come in table order, then the actions, app info last`() {
        for ((maker, step) in allSteps) {
            val candidates = KeepRunning.candidates(step, "com.example")
            val label = "$maker ${step.title}"
            assertEquals(label, step.screens.size + step.fallbacks.size, candidates.size)
            val screens = candidates.take(step.screens.size)
            assertEquals(label, step.screens, screens.map { (it as OpenTarget.Screen).let { s -> "${s.packageName}/${s.className}" } })
            val expectedExtras = step.extras.mapValues { (_, value) ->
                when (value) {
                    ExtraValue.PACKAGE_NAME -> "com.example"
                    ExtraValue.APP_LABEL -> "Budgie"
                }
            }
            for (screen in screens) assertEquals(label, expectedExtras, (screen as OpenTarget.Screen).extras)
            val actions = candidates.drop(step.screens.size)
            assertTrue(label, actions.all { it is OpenTarget.Action })
            val expectedActions = step.fallbacks.map {
                when (it) {
                    Fallback.BATTERY_LIST -> batteryList
                    Fallback.POWER_USAGE -> powerUsage
                    Fallback.APP_INFO -> appInfo
                }
            }
            assertEquals(label, expectedActions, actions)
            assertEquals(label, appInfo, candidates.last())
        }
    }

    // --- status ---

    private val noAllowlist: () -> Boolean? = { fail("read the battery allowlist"); null }
    private val noAutostart: () -> Int? = { fail("read the Autostart app op"); null }

    @Test
    fun `NONE is unknown and reads nothing`() {
        assertEquals(StepStatus.UNKNOWN, KeepRunning.status(StatusSource.NONE, noAllowlist, noAutostart))
    }

    @Test
    fun `the battery allowlist reads only the allowlist`() {
        assertEquals(StepStatus.DONE, KeepRunning.status(StatusSource.BATTERY_ALLOWLIST, { true }, noAutostart))
        assertEquals(StepStatus.TODO, KeepRunning.status(StatusSource.BATTERY_ALLOWLIST, { false }, noAutostart))
        assertEquals(StepStatus.UNKNOWN, KeepRunning.status(StatusSource.BATTERY_ALLOWLIST, { null }, noAutostart))
    }

    @Test
    fun `Xiaomi Autostart reads only the app op, and only mode 0 is done`() {
        assertEquals(StepStatus.DONE, KeepRunning.status(StatusSource.XIAOMI_AUTOSTART, noAllowlist) { 0 })
        for (mode in listOf(1, 2, 3, 4, -1, 10008)) {
            assertEquals("mode $mode", StepStatus.TODO, KeepRunning.status(StatusSource.XIAOMI_AUTOSTART, noAllowlist) { mode })
        }
        assertEquals(StepStatus.UNKNOWN, KeepRunning.status(StatusSource.XIAOMI_AUTOSTART, noAllowlist) { null })
    }

    @Test
    fun `each reader is called at most once`() {
        var allowlistReads = 0
        var autostartReads = 0
        KeepRunning.status(StatusSource.BATTERY_ALLOWLIST, { allowlistReads++; true }, noAutostart)
        KeepRunning.status(StatusSource.XIAOMI_AUTOSTART, noAllowlist) { autostartReads++; 0 }
        assertEquals(1, allowlistReads)
        assertEquals(1, autostartReads)
    }

    // --- texts ---

    @Test
    fun `a done step keeps its how-to after the status word`() {
        val howTo = "Tap Battery and choose \"Unrestricted\""
        assertEquals("Done \u00B7 Tap Battery and choose \"Unrestricted\"", KeepRunning.subtitle(StepStatus.DONE, howTo))
        assertEquals(howTo, KeepRunning.subtitle(StepStatus.TODO, howTo))
        assertEquals(howTo, KeepRunning.subtitle(StepStatus.UNKNOWN, howTo))
    }

    @Test
    fun `recents notes`() {
        assertEquals(
            "Also lock Budgie in the recent apps: open this screen, open the recent apps, then long-press (or swipe down on) Budgie and tap the lock. \"Clear all\" then leaves it running.",
            KeepRunning.recentsNote(RecentsLock.LOCK),
        )
        assertEquals(
            "Also keep Budgie open in the recent apps: open this screen, open the recent apps, tap Budgie's icon above its preview and choose \"Keep open\". \"Close all\" then leaves it running.",
            KeepRunning.recentsNote(RecentsLock.KEEP_OPEN),
        )
        assertNull(KeepRunning.recentsNote(RecentsLock.NONE))
    }

    @Test
    fun `the closing note names the maker and says what to do when the wrong screen opens`() {
        assertEquals(
            "Settings for Samsung (One UI). If a step's screen doesn't exist on this phone, the next screen Budgie knows opens instead, ending at Budgie's app info. Makers move these settings between versions: if the screen that opens doesn't have it, search the phone's settings for its name.",
            KeepRunning.closingNote("Samsung (One UI)"),
        )
        for (entry in table) {
            assertTrue(entry.maker.name, KeepRunning.closingNote(entry.label).startsWith("Settings for ${entry.label}. "))
        }
    }

    @Test
    fun `intro and failure texts`() {
        assertEquals(
            "Many phones stop apps in the background to save battery, or when you clear the recent apps. Android then often doesn't restart Budgie: the accessibility settings show it as not working until you turn it off and on again. These settings prevent that.",
            KeepRunning.INTRO,
        )
        assertEquals("Can't open this setting on this phone", KeepRunning.OPEN_FAILED)
    }
}
