package io.github.oorgalorg.budgie

import androidx.annotation.StringRes

/**
 * "Keep running": the system settings each phone maker needs so the accessibility service survives
 * "clear all" and the maker's battery saving (docs/specs/08-phone-makers.md). Pure Kotlin, no
 * Android types: the Android side is [KeepRunningScreens].
 *
 * KeepRunningTableTest pins the maker screens, extras, fallbacks and status sources of
 * [KeepRunning.TABLE]; KeepRunningTest pins the table's rules and the functions.
 */
enum class Maker { XIAOMI, SAMSUNG, HONOR, HUAWEI, OPPO, VIVO, ASUS, MEIZU, TRANSSION, OTHER }

/** Public Android screens tried after a step's maker screens, in table order. */
enum class Fallback { BATTERY_LIST, POWER_USAGE, APP_INFO }

/** Where a step's status is read from. */
enum class StatusSource { NONE, BATTERY_ALLOWLIST, XIAOMI_AUTOSTART }

enum class StepStatus { DONE, TODO, UNKNOWN }

/** How the maker lets an app stay in the recent apps through "clear all". */
enum class RecentsLock { NONE, LOCK, KEEP_OPEN }

/** An extra's value, resolved for this app by [KeepRunning.candidates]. */
enum class ExtraValue { PACKAGE_NAME, APP_LABEL }

/** The table leaves out an argument that equals its default. */
data class KeepRunningStep(
    @StringRes val title: Int,
    @StringRes val howTo: Int,
    val status: StatusSource,
    /** `package/class`, the class written in full, the newest system version first. */
    val screens: List<String> = emptyList(),
    /** Sent with each of [screens], in this order. */
    val extras: Map<String, ExtraValue> = emptyMap(),
    val fallbacks: List<Fallback> = listOf(Fallback.APP_INFO),
)

data class MakerEntry(
    val maker: Maker,
    @StringRes val label: Int,
    /** Whole-word tokens of `Build.MANUFACTURER` or `Build.BRAND` that select this entry. */
    val names: Set<String>,
    val recentsLock: RecentsLock,
    val steps: List<KeepRunningStep>,
)

/**
 * One thing to try when a step is opened, in the order [KeepRunning.candidates] gives. Not named
 * `Candidate`: InsertDecision already has one.
 */
sealed interface OpenTarget {
    data class Screen(val packageName: String, val className: String, val extras: Map<String, String>) : OpenTarget

    data class Action(val action: String, val data: String?) : OpenTarget
}

object KeepRunning {

    val INTRO: Int = R.string.many_phones_stop_apps_in

    val OPEN_FAILED: Int = R.string.cant_open_this_setting_on

    /** Matching order: the first entry whose name matches wins. [Maker.OTHER] is last. */
    val TABLE: List<MakerEntry> = listOf(
        MakerEntry(
            maker = Maker.XIAOMI,
            label = R.string.xiaomi_redmi_and_poco_hyperos,
            names = setOf("xiaomi", "redmi", "poco"),
            recentsLock = RecentsLock.LOCK,
            steps = listOf(
                KeepRunningStep(
                    title = R.string.allow_autostart,
                    howTo = R.string.turn_on_autostart_for_budgie,
                    screens = listOf(
                        "com.miui.securitycenter/com.miui.permcenter.autostart.AutoStartManagementActivity",
                    ),
                    status = StatusSource.XIAOMI_AUTOSTART,
                ),
                KeepRunningStep(
                    title = R.string.battery_saver_no_restrictions,
                    howTo = R.string.tap_battery_saver_and_choose,
                    screens = listOf(
                        "com.miui.securitycenter/com.miui.appmanager.ApplicationsDetailsActivity",
                        "com.miui.powerkeeper/com.miui.powerkeeper.ui.HiddenAppsConfigActivity",
                    ),
                    extras = mapOf("package_name" to ExtraValue.PACKAGE_NAME, "package_label" to ExtraValue.APP_LABEL),
                    status = StatusSource.NONE,
                ),
            ),
        ),
        MakerEntry(
            maker = Maker.SAMSUNG,
            label = R.string.samsung_one_ui,
            names = setOf("samsung"),
            recentsLock = RecentsLock.KEEP_OPEN,
            steps = listOf(
                KeepRunningStep(
                    title = R.string.battery_unrestricted,
                    howTo = R.string.tap_battery_and_choose_unrestricted,
                    status = StatusSource.BATTERY_ALLOWLIST,
                ),
                KeepRunningStep(
                    title = R.string.never_auto_sleeping_apps,
                    howTo = R.string.background_usage_limits_never_auto,
                    screens = listOf(
                        "com.samsung.android.lool/com.samsung.android.sm.battery.ui.BatteryActivity",
                        "com.samsung.android.sm/com.samsung.android.sm.battery.ui.BatteryActivity",
                    ),
                    fallbacks = listOf(Fallback.POWER_USAGE, Fallback.APP_INFO),
                    status = StatusSource.NONE,
                ),
            ),
        ),
        MakerEntry(
            maker = Maker.HONOR,
            label = R.string.honor_magicos,
            names = setOf("honor"),
            recentsLock = RecentsLock.LOCK,
            steps = listOf(
                KeepRunningStep(
                    title = R.string.app_launch_manage_manually,
                    howTo = R.string.turn_off_manage_automatically_for,
                    screens = listOf(
                        "com.hihonor.systemmanager/com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                        "com.hihonor.systemmanager/com.hihonor.systemmanager.appcontrol.activity.StartupAppControlActivity",
                    ),
                    status = StatusSource.NONE,
                ),
                KeepRunningStep(
                    title = R.string.battery_optimization_dont_allow,
                    howTo = R.string.choose_all_apps_find_budgie,
                    fallbacks = listOf(Fallback.BATTERY_LIST, Fallback.APP_INFO),
                    status = StatusSource.BATTERY_ALLOWLIST,
                ),
            ),
        ),
        MakerEntry(
            maker = Maker.HUAWEI,
            label = R.string.huawei_and_older_honor_emui,
            names = setOf("huawei"),
            recentsLock = RecentsLock.LOCK,
            steps = listOf(
                KeepRunningStep(
                    title = R.string.app_launch_manage_manually,
                    howTo = R.string.turn_off_manage_automatically_for,
                    screens = listOf(
                        "com.huawei.systemmanager/com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                        "com.huawei.systemmanager/com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity",
                    ),
                    status = StatusSource.NONE,
                ),
                KeepRunningStep(
                    title = R.string.battery_optimization_dont_allow,
                    howTo = R.string.choose_all_apps_find_budgie,
                    fallbacks = listOf(Fallback.BATTERY_LIST, Fallback.APP_INFO),
                    status = StatusSource.BATTERY_ALLOWLIST,
                ),
            ),
        ),
        MakerEntry(
            maker = Maker.OPPO,
            label = R.string.oppo_oneplus_and_realme_coloros,
            names = setOf("oppo", "realme", "oneplus"),
            recentsLock = RecentsLock.LOCK,
            steps = listOf(
                KeepRunningStep(
                    title = R.string.allow_auto_launch,
                    howTo = R.string.turn_on_auto_launch_auto,
                    screens = listOf(
                        "com.coloros.safecenter/com.coloros.safecenter.startupapp.StartupAppListActivity",
                        "com.coloros.safecenter/com.coloros.safecenter.permission.startup.StartupAppListActivity",
                        "com.oneplus.security/com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity",
                    ),
                    status = StatusSource.NONE,
                ),
                KeepRunningStep(
                    title = R.string.battery_allow_background_activity,
                    howTo = R.string.tap_battery_usage_and_turn,
                    status = StatusSource.NONE,
                ),
            ),
        ),
        MakerEntry(
            maker = Maker.VIVO,
            label = R.string.vivo_and_iqoo_originos_funtouch,
            names = setOf("vivo", "iqoo"),
            recentsLock = RecentsLock.LOCK,
            steps = listOf(
                KeepRunningStep(
                    title = R.string.allow_background_and_auto_start,
                    howTo = R.string.allow_auto_start_and_high,
                    screens = listOf(
                        "com.vivo.permissionmanager/com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
                        "com.iqoo.secure/com.iqoo.secure.ui.phoneoptimize.BgStartUpManager",
                        "com.iqoo.secure/com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity",
                        "com.vivo.abe/com.vivo.applicationbehaviorengine.ui.ExcessivePowerManagerActivity",
                    ),
                    status = StatusSource.NONE,
                ),
                KeepRunningStep(
                    title = R.string.battery_unrestricted,
                    howTo = R.string.tap_battery_and_choose_unrestricted_or,
                    status = StatusSource.NONE,
                ),
            ),
        ),
        MakerEntry(
            maker = Maker.ASUS,
            label = R.string.asus,
            names = setOf("asus", "asustek"),
            recentsLock = RecentsLock.NONE,
            steps = listOf(
                KeepRunningStep(
                    title = R.string.allow_auto_start,
                    howTo = R.string.allow_auto_start_for_budgie,
                    screens = listOf(
                        "com.asus.mobilemanager/com.asus.mobilemanager.autostart.AutoStartActivity",
                        "com.asus.mobilemanager/com.asus.mobilemanager.entry.FunctionActivity",
                    ),
                    status = StatusSource.NONE,
                ),
                KeepRunningStep(
                    title = R.string.battery_unrestricted,
                    howTo = R.string.tap_battery_and_choose_unrestricted,
                    status = StatusSource.BATTERY_ALLOWLIST,
                ),
            ),
        ),
        MakerEntry(
            maker = Maker.MEIZU,
            label = R.string.meizu_flyme,
            names = setOf("meizu"),
            recentsLock = RecentsLock.LOCK,
            steps = listOf(
                KeepRunningStep(
                    title = R.string.allow_running_in_the_background,
                    howTo = R.string.allow_budgie_to_run_in,
                    screens = listOf(
                        "com.meizu.safe/com.meizu.safe.permission.SmartBGActivity",
                    ),
                    status = StatusSource.NONE,
                ),
                KeepRunningStep(
                    title = R.string.battery_unrestricted,
                    howTo = R.string.tap_battery_and_choose_unrestricted,
                    status = StatusSource.BATTERY_ALLOWLIST,
                ),
            ),
        ),
        MakerEntry(
            maker = Maker.TRANSSION,
            label = R.string.tecno_infinix_and_itel,
            names = setOf("tecno", "infinix", "itel"),
            recentsLock = RecentsLock.LOCK,
            steps = listOf(
                KeepRunningStep(
                    title = R.string.allow_auto_start_spaced,
                    howTo = R.string.turn_on_auto_start_for,
                    screens = listOf(
                        "com.transsion.phonemaster/com.cyin.himgr.autostart.AutoStartActivity",
                    ),
                    status = StatusSource.NONE,
                ),
                KeepRunningStep(
                    title = R.string.battery_unrestricted,
                    howTo = R.string.tap_battery_and_choose_unrestricted,
                    status = StatusSource.BATTERY_ALLOWLIST,
                ),
            ),
        ),
        MakerEntry(
            maker = Maker.OTHER,
            label = R.string.this_phone,
            names = emptySet(),
            recentsLock = RecentsLock.NONE,
            steps = listOf(
                KeepRunningStep(
                    title = R.string.battery_unrestricted,
                    howTo = R.string.tap_app_battery_usage_battery,
                    status = StatusSource.BATTERY_ALLOWLIST,
                ),
            ),
        ),
    )

    fun entry(maker: Maker): MakerEntry = TABLE.first { it.maker == maker }

    /** Manufacturer first, then brand; whole lowercase tokens; [Maker.OTHER] when nothing matches. */
    fun detect(manufacturer: String, brand: String): Maker =
        matchTokens(manufacturer) ?: matchTokens(brand) ?: Maker.OTHER

    private val NOT_TOKEN = Regex("[^a-z0-9]+")

    // lowercase() is locale-independent, so a Turkish phone still reads "ITEL" as "itel".
    private fun tokensOf(name: String): Set<String> =
        name.lowercase().split(NOT_TOKEN).filterTo(HashSet()) { it.isNotEmpty() }

    private fun matchTokens(name: String): Maker? {
        val tokens = tokensOf(name)
        if (tokens.isEmpty()) return null
        return TABLE.firstOrNull { maker -> maker.names.any { it in tokens } }?.maker
    }

    /** The step's maker screens with their extras resolved, then its fallbacks; app info last. */
    fun candidates(step: KeepRunningStep, packageName: String): List<OpenTarget> {
        val resolvedExtras = step.extras.mapValues { (_, value) ->
            when (value) {
                ExtraValue.PACKAGE_NAME -> packageName
                // The same literal in test builds: it only helps the maker's screen find the row.
                ExtraValue.APP_LABEL -> APP_LABEL
            }
        }
        val screens = step.screens.map { component ->
            val slash = component.indexOf('/')
            OpenTarget.Screen(component.substring(0, slash), component.substring(slash + 1), resolvedExtras)
        }
        val actions = step.fallbacks.map { fallback ->
            when (fallback) {
                Fallback.BATTERY_LIST -> OpenTarget.Action(ACTION_BATTERY_LIST, null)
                Fallback.POWER_USAGE -> OpenTarget.Action(ACTION_POWER_USAGE, null)
                Fallback.APP_INFO -> OpenTarget.Action(ACTION_APP_INFO, "package:$packageName")
            }
        }
        return screens + actions
    }

    /** Calls only the reader [source] needs; [StatusSource.NONE] calls neither. */
    fun status(source: StatusSource, allowlisted: () -> Boolean?, autostartMode: () -> Int?): StepStatus =
        when (source) {
            StatusSource.NONE -> StepStatus.UNKNOWN
            StatusSource.BATTERY_ALLOWLIST -> when (allowlisted()) {
                true -> StepStatus.DONE
                false -> StepStatus.TODO
                null -> StepStatus.UNKNOWN
            }
            StatusSource.XIAOMI_AUTOSTART -> when (autostartMode()) {
                null -> StepStatus.UNKNOWN
                MODE_ALLOWED -> StepStatus.DONE
                else -> StepStatus.TODO
            }
        }

    /** D1 (a): "Done · <how-to>" once done, else the how-to alone. */
    fun subtitle(status: StepStatus, @StringRes howTo: Int): UiText =
        if (status == StepStatus.DONE) UiText(R.string.done_with, UiText(howTo)) else UiText(howTo)

    /** Null for [RecentsLock.NONE]. */
    fun recentsNote(lock: RecentsLock): Int? = when (lock) {
        RecentsLock.NONE -> null
        RecentsLock.LOCK -> LOCK_NOTE
        RecentsLock.KEEP_OPEN -> KEEP_OPEN_NOTE
    }

    fun closingNote(@StringRes label: Int): UiText =
        UiText(R.string.settings_for_if_a_steps, UiText(label))

    private val LOCK_NOTE: Int = R.string.also_lock_budgie_in_the

    private val KEEP_OPEN_NOTE: Int = R.string.also_keep_budgie_open_in

    private const val APP_LABEL = "Budgie"

    /** AppOpsManager.MODE_ALLOWED, written out so this file stays free of Android types. */
    private const val MODE_ALLOWED = 0

    // Android's own constants as literals, so the JVM tests never need android.jar.
    private const val ACTION_APP_INFO = "android.settings.APPLICATION_DETAILS_SETTINGS"
    private const val ACTION_BATTERY_LIST = "android.settings.IGNORE_BATTERY_OPTIMIZATION_SETTINGS"
    private const val ACTION_POWER_USAGE = "android.intent.action.POWER_USAGE_SUMMARY"
}
