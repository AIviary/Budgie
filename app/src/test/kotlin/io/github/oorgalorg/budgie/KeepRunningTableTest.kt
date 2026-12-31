package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * The whole of [KeepRunning.TABLE], written out as text and compared with the tables of
 * docs/specs/08-phone-makers.md. Any edit to the table must edit this text too: every screen string
 * is a maker's activity name and has to stay byte-identical.
 */
class KeepRunningTableTest {

    /** Names are sorted (a set's order means nothing); extras keep their order. */
    private fun render(table: List<MakerEntry>): String = buildString {
        for (entry in table) {
            appendLine("maker ${entry.maker}")
            appendLine("  label: ${entry.label.shown}")
            appendLine("  names: ${entry.names.sorted().joinToString(", ").ifEmpty { "-" }}")
            appendLine("  recents: ${entry.recentsLock}")
            entry.steps.forEachIndexed { i, step ->
                appendLine("  step ${i + 1}: ${step.title.shown}")
                appendLine("    how-to: ${step.howTo.shown}")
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
    }

    private companion object {
        val EXPECTED = """
            |maker XIAOMI
            |  label: Xiaomi, Redmi and POCO (HyperOS, MIUI)
            |  names: poco, redmi, xiaomi
            |  recents: LOCK
            |  step 1: Allow Autostart
            |    how-to: Turn on Autostart for Budgie. Without it the system won't restart the service after clearing recent apps.
            |    screen: com.miui.securitycenter/com.miui.permcenter.autostart.AutoStartManagementActivity
            |    extras: -
            |    fallbacks: APP_INFO
            |    status: XIAOMI_AUTOSTART
            |  step 2: Battery saver: No restrictions
            |    how-to: Tap Battery saver and choose "No restrictions"
            |    screen: com.miui.securitycenter/com.miui.appmanager.ApplicationsDetailsActivity
            |    screen: com.miui.powerkeeper/com.miui.powerkeeper.ui.HiddenAppsConfigActivity
            |    extras: package_name=PACKAGE_NAME, package_label=APP_LABEL
            |    fallbacks: APP_INFO
            |    status: NONE
            |maker SAMSUNG
            |  label: Samsung (One UI)
            |  names: samsung
            |  recents: KEEP_OPEN
            |  step 1: Battery: Unrestricted
            |    how-to: Tap Battery and choose "Unrestricted"
            |    screens: -
            |    extras: -
            |    fallbacks: APP_INFO
            |    status: BATTERY_ALLOWLIST
            |  step 2: Never auto sleeping apps
            |    how-to: Background usage limits → Never auto sleeping apps (Never sleeping apps on older versions) → + → Budgie. Also make sure it isn't under Sleeping or Deep sleeping apps.
            |    screen: com.samsung.android.lool/com.samsung.android.sm.battery.ui.BatteryActivity
            |    screen: com.samsung.android.sm/com.samsung.android.sm.battery.ui.BatteryActivity
            |    extras: -
            |    fallbacks: POWER_USAGE, APP_INFO
            |    status: NONE
            |maker HONOR
            |  label: Honor (MagicOS)
            |  names: honor
            |  recents: LOCK
            |  step 1: App launch: manage manually
            |    how-to: Turn off "Manage automatically" for Budgie, then keep Auto-launch, Secondary launch and Run in background on
            |    screen: com.hihonor.systemmanager/com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity
            |    screen: com.hihonor.systemmanager/com.hihonor.systemmanager.appcontrol.activity.StartupAppControlActivity
            |    extras: -
            |    fallbacks: APP_INFO
            |    status: NONE
            |  step 2: Battery optimization: Don't allow
            |    how-to: Choose "All apps", find Budgie and choose "Don't allow"
            |    screens: -
            |    extras: -
            |    fallbacks: BATTERY_LIST, APP_INFO
            |    status: BATTERY_ALLOWLIST
            |maker HUAWEI
            |  label: Huawei and older Honor (EMUI)
            |  names: huawei
            |  recents: LOCK
            |  step 1: App launch: manage manually
            |    how-to: Turn off "Manage automatically" for Budgie, then keep Auto-launch, Secondary launch and Run in background on
            |    screen: com.huawei.systemmanager/com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity
            |    screen: com.huawei.systemmanager/com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity
            |    extras: -
            |    fallbacks: APP_INFO
            |    status: NONE
            |  step 2: Battery optimization: Don't allow
            |    how-to: Choose "All apps", find Budgie and choose "Don't allow"
            |    screens: -
            |    extras: -
            |    fallbacks: BATTERY_LIST, APP_INFO
            |    status: BATTERY_ALLOWLIST
            |maker OPPO
            |  label: OPPO, OnePlus and realme (ColorOS, OxygenOS, realme UI)
            |  names: oneplus, oppo, realme
            |  recents: LOCK
            |  step 1: Allow auto launch
            |    how-to: Turn on auto launch (Auto startup) for Budgie. Where Budgie's app info opens instead, it's under Battery usage.
            |    screen: com.coloros.safecenter/com.coloros.safecenter.startupapp.StartupAppListActivity
            |    screen: com.coloros.safecenter/com.coloros.safecenter.permission.startup.StartupAppListActivity
            |    screen: com.oneplus.security/com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity
            |    extras: -
            |    fallbacks: APP_INFO
            |    status: NONE
            |  step 2: Battery: allow background activity
            |    how-to: Tap Battery usage and turn on "Allow background activity"
            |    screens: -
            |    extras: -
            |    fallbacks: APP_INFO
            |    status: NONE
            |maker VIVO
            |  label: vivo and iQOO (OriginOS, Funtouch OS)
            |  names: iqoo, vivo
            |  recents: LOCK
            |  step 1: Allow background and auto start
            |    how-to: Allow auto start and high background power consumption for Budgie
            |    screen: com.vivo.permissionmanager/com.vivo.permissionmanager.activity.BgStartUpManagerActivity
            |    screen: com.iqoo.secure/com.iqoo.secure.ui.phoneoptimize.BgStartUpManager
            |    screen: com.iqoo.secure/com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity
            |    screen: com.vivo.abe/com.vivo.applicationbehaviorengine.ui.ExcessivePowerManagerActivity
            |    extras: -
            |    fallbacks: APP_INFO
            |    status: NONE
            |  step 2: Battery: Unrestricted
            |    how-to: Tap Battery and choose "Unrestricted" or allow high background usage
            |    screens: -
            |    extras: -
            |    fallbacks: APP_INFO
            |    status: NONE
            |maker ASUS
            |  label: ASUS
            |  names: asus, asustek
            |  recents: NONE
            |  step 1: Allow auto-start
            |    how-to: Allow auto-start for Budgie
            |    screen: com.asus.mobilemanager/com.asus.mobilemanager.autostart.AutoStartActivity
            |    screen: com.asus.mobilemanager/com.asus.mobilemanager.entry.FunctionActivity
            |    extras: -
            |    fallbacks: APP_INFO
            |    status: NONE
            |  step 2: Battery: Unrestricted
            |    how-to: Tap Battery and choose "Unrestricted"
            |    screens: -
            |    extras: -
            |    fallbacks: APP_INFO
            |    status: BATTERY_ALLOWLIST
            |maker MEIZU
            |  label: Meizu (Flyme)
            |  names: meizu
            |  recents: LOCK
            |  step 1: Allow running in the background
            |    how-to: Allow Budgie to run in the background
            |    screen: com.meizu.safe/com.meizu.safe.permission.SmartBGActivity
            |    extras: -
            |    fallbacks: APP_INFO
            |    status: NONE
            |  step 2: Battery: Unrestricted
            |    how-to: Tap Battery and choose "Unrestricted"
            |    screens: -
            |    extras: -
            |    fallbacks: APP_INFO
            |    status: BATTERY_ALLOWLIST
            |maker TRANSSION
            |  label: Tecno, Infinix and itel
            |  names: infinix, itel, tecno
            |  recents: LOCK
            |  step 1: Allow auto start
            |    how-to: Turn on auto start for Budgie
            |    screen: com.transsion.phonemaster/com.cyin.himgr.autostart.AutoStartActivity
            |    extras: -
            |    fallbacks: APP_INFO
            |    status: NONE
            |  step 2: Battery: Unrestricted
            |    how-to: Tap Battery and choose "Unrestricted"
            |    screens: -
            |    extras: -
            |    fallbacks: APP_INFO
            |    status: BATTERY_ALLOWLIST
            |maker OTHER
            |  label: this phone
            |  names: -
            |  recents: NONE
            |  step 1: Battery: Unrestricted
            |    how-to: Tap App battery usage (Battery on older versions), turn on "Allow background usage" if it's there, and choose "Unrestricted"
            |    screens: -
            |    extras: -
            |    fallbacks: APP_INFO
            |    status: BATTERY_ALLOWLIST
            |""".trimMargin()
    }
}
