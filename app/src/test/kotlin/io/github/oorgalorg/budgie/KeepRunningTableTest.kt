package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The maker table's contract with phone settings: matching names, recents lock, screen components,
 * extras, fallbacks and status sources. Titles and how-tos are resource IDs, not English wording.
 */
class KeepRunningTableTest {

    private fun render(table: List<MakerEntry>): String = buildString {
        for (entry in table) {
            appendLine("maker ${entry.maker}")
            appendLine("  names: ${entry.names.sorted().joinToString(", ").ifEmpty { "-" }}")
            appendLine("  recents: ${entry.recentsLock}")
            entry.steps.forEachIndexed { i, step ->
                appendLine("  step ${i + 1}")
                if (step.screens.isEmpty()) appendLine("    screens: -")
                step.screens.forEach { appendLine("    screen: $it") }
                val extras = step.extras.entries.joinToString(", ") { (key, value) -> "$key=$value" }
                appendLine("    extras: ${extras.ifEmpty { "-" }}")
                appendLine("    fallbacks: ${step.fallbacks.joinToString(", ")}")
                appendLine("    status: ${step.status}")
            }
        }
    }

    @Test
    fun `the table is exactly the description's`() {
        assertEquals(EXPECTED, render(KeepRunning.TABLE))
        for (entry in KeepRunning.TABLE) {
            assertTrue(entry.label != 0)
            for (step in entry.steps) {
                assertTrue(step.title != 0)
                assertTrue(step.howTo != 0)
            }
        }
    }

    private companion object {
        val EXPECTED = """
            |maker XIAOMI
            |  names: poco, redmi, xiaomi
            |  recents: LOCK
            |  step 1
            |    screen: com.miui.securitycenter/com.miui.permcenter.autostart.AutoStartManagementActivity
            |    extras: -
            |    fallbacks: APP_INFO
            |    status: XIAOMI_AUTOSTART
            |  step 2
            |    screen: com.miui.securitycenter/com.miui.appmanager.ApplicationsDetailsActivity
            |    screen: com.miui.powerkeeper/com.miui.powerkeeper.ui.HiddenAppsConfigActivity
            |    extras: package_name=PACKAGE_NAME, package_label=APP_LABEL
            |    fallbacks: APP_INFO
            |    status: NONE
            |maker SAMSUNG
            |  names: samsung
            |  recents: KEEP_OPEN
            |  step 1
            |    screens: -
            |    extras: -
            |    fallbacks: APP_INFO
            |    status: BATTERY_ALLOWLIST
            |  step 2
            |    screen: com.samsung.android.lool/com.samsung.android.sm.battery.ui.BatteryActivity
            |    screen: com.samsung.android.sm/com.samsung.android.sm.battery.ui.BatteryActivity
            |    extras: -
            |    fallbacks: POWER_USAGE, APP_INFO
            |    status: NONE
            |maker HONOR
            |  names: honor
            |  recents: LOCK
            |  step 1
            |    screen: com.hihonor.systemmanager/com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity
            |    screen: com.hihonor.systemmanager/com.hihonor.systemmanager.appcontrol.activity.StartupAppControlActivity
            |    extras: -
            |    fallbacks: APP_INFO
            |    status: NONE
            |  step 2
            |    screens: -
            |    extras: -
            |    fallbacks: BATTERY_LIST, APP_INFO
            |    status: BATTERY_ALLOWLIST
            |maker HUAWEI
            |  names: huawei
            |  recents: LOCK
            |  step 1
            |    screen: com.huawei.systemmanager/com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity
            |    screen: com.huawei.systemmanager/com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity
            |    extras: -
            |    fallbacks: APP_INFO
            |    status: NONE
            |  step 2
            |    screens: -
            |    extras: -
            |    fallbacks: BATTERY_LIST, APP_INFO
            |    status: BATTERY_ALLOWLIST
            |maker OPPO
            |  names: oneplus, oppo, realme
            |  recents: LOCK
            |  step 1
            |    screen: com.coloros.safecenter/com.coloros.safecenter.startupapp.StartupAppListActivity
            |    screen: com.coloros.safecenter/com.coloros.safecenter.permission.startup.StartupAppListActivity
            |    screen: com.oneplus.security/com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity
            |    extras: -
            |    fallbacks: APP_INFO
            |    status: NONE
            |  step 2
            |    screens: -
            |    extras: -
            |    fallbacks: APP_INFO
            |    status: NONE
            |maker VIVO
            |  names: iqoo, vivo
            |  recents: LOCK
            |  step 1
            |    screen: com.vivo.permissionmanager/com.vivo.permissionmanager.activity.BgStartUpManagerActivity
            |    screen: com.iqoo.secure/com.iqoo.secure.ui.phoneoptimize.BgStartUpManager
            |    screen: com.iqoo.secure/com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity
            |    screen: com.vivo.abe/com.vivo.applicationbehaviorengine.ui.ExcessivePowerManagerActivity
            |    extras: -
            |    fallbacks: APP_INFO
            |    status: NONE
            |  step 2
            |    screens: -
            |    extras: -
            |    fallbacks: APP_INFO
            |    status: NONE
            |maker ASUS
            |  names: asus, asustek
            |  recents: NONE
            |  step 1
            |    screen: com.asus.mobilemanager/com.asus.mobilemanager.autostart.AutoStartActivity
            |    screen: com.asus.mobilemanager/com.asus.mobilemanager.entry.FunctionActivity
            |    extras: -
            |    fallbacks: APP_INFO
            |    status: NONE
            |  step 2
            |    screens: -
            |    extras: -
            |    fallbacks: APP_INFO
            |    status: BATTERY_ALLOWLIST
            |maker MEIZU
            |  names: meizu
            |  recents: LOCK
            |  step 1
            |    screen: com.meizu.safe/com.meizu.safe.permission.SmartBGActivity
            |    extras: -
            |    fallbacks: APP_INFO
            |    status: NONE
            |  step 2
            |    screens: -
            |    extras: -
            |    fallbacks: APP_INFO
            |    status: BATTERY_ALLOWLIST
            |maker TRANSSION
            |  names: infinix, itel, tecno
            |  recents: LOCK
            |  step 1
            |    screen: com.transsion.phonemaster/com.cyin.himgr.autostart.AutoStartActivity
            |    extras: -
            |    fallbacks: APP_INFO
            |    status: NONE
            |  step 2
            |    screens: -
            |    extras: -
            |    fallbacks: APP_INFO
            |    status: BATTERY_ALLOWLIST
            |maker OTHER
            |  names: -
            |  recents: NONE
            |  step 1
            |    screens: -
            |    extras: -
            |    fallbacks: APP_INFO
            |    status: BATTERY_ALLOWLIST
            |""".trimMargin()
    }
}
