package io.github.oorgalorg.budgie

/**
 * "Keep running": the system settings each phone maker needs so the accessibility service survives
 * "clear all" and the maker's battery saving (docs/specs/08-phone-makers.md). Pure Kotlin, no
 * Android types: the Android side is [KeepRunningScreens].
 *
 * PR 8 (tests prep): the types and [KeepRunning.TABLE] are written out as data from the
 * description; every function body is the implementer's. KeepRunningTableTest pins the table,
 * KeepRunningTest the rules and the functions.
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

data class KeepRunningStep(
    val title: String,
    val howTo: String,
    /** `package/class`, the class written in full, the newest system version first. */
    val screens: List<String>,
    /** Sent with each of [screens], in this order. */
    val extras: Map<String, ExtraValue>,
    val fallbacks: List<Fallback>,
    val status: StatusSource,
)

data class MakerEntry(
    val maker: Maker,
    val label: String,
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

    const val INTRO = "Many phones stop apps in the background to save battery, or when you clear the recent apps. Android then often doesn't restart Budgie: the accessibility settings show it as not working until you turn it off and on again. These settings prevent that."

    const val OPEN_FAILED = "Can't open this setting on this phone"

    /** Matching order: the first entry whose name matches wins. [Maker.OTHER] is last. */
    val TABLE: List<MakerEntry> = listOf(
        MakerEntry(
            maker = Maker.XIAOMI,
            label = "Xiaomi, Redmi and POCO (HyperOS, MIUI)",
            names = setOf("xiaomi", "redmi", "poco"),
            recentsLock = RecentsLock.LOCK,
            steps = listOf(
                KeepRunningStep(
                    title = "Allow Autostart",
                    howTo = "Turn on Autostart for Budgie. Without it the system won't restart the service after clearing recent apps.",
                    screens = listOf(
                        "com.miui.securitycenter/com.miui.permcenter.autostart.AutoStartManagementActivity",
                    ),
                    extras = emptyMap(),
                    fallbacks = listOf(Fallback.APP_INFO),
                    status = StatusSource.XIAOMI_AUTOSTART,
                ),
                KeepRunningStep(
                    title = "Battery saver: No restrictions",
                    howTo = "Tap Battery saver and choose \"No restrictions\"",
                    screens = listOf(
                        "com.miui.securitycenter/com.miui.appmanager.ApplicationsDetailsActivity",
                        "com.miui.powerkeeper/com.miui.powerkeeper.ui.HiddenAppsConfigActivity",
                    ),
                    extras = mapOf("package_name" to ExtraValue.PACKAGE_NAME, "package_label" to ExtraValue.APP_LABEL),
                    fallbacks = listOf(Fallback.APP_INFO),
                    status = StatusSource.NONE,
                ),
            ),
        ),
        MakerEntry(
            maker = Maker.SAMSUNG,
            label = "Samsung (One UI)",
            names = setOf("samsung"),
            recentsLock = RecentsLock.KEEP_OPEN,
            steps = listOf(
                KeepRunningStep(
                    title = "Battery: Unrestricted",
                    howTo = "Tap Battery and choose \"Unrestricted\"",
                    screens = emptyList(),
                    extras = emptyMap(),
                    fallbacks = listOf(Fallback.APP_INFO),
                    status = StatusSource.BATTERY_ALLOWLIST,
                ),
                KeepRunningStep(
                    title = "Never auto sleeping apps",
                    howTo = "Background usage limits → Never auto sleeping apps (Never sleeping apps on older versions) → + → Budgie. Also make sure it isn't under Sleeping or Deep sleeping apps.",
                    screens = listOf(
                        "com.samsung.android.lool/com.samsung.android.sm.battery.ui.BatteryActivity",
                        "com.samsung.android.sm/com.samsung.android.sm.battery.ui.BatteryActivity",
                    ),
                    extras = emptyMap(),
                    fallbacks = listOf(Fallback.POWER_USAGE, Fallback.APP_INFO),
                    status = StatusSource.NONE,
                ),
            ),
        ),
        MakerEntry(
            maker = Maker.HONOR,
            label = "Honor (MagicOS)",
            names = setOf("honor"),
            recentsLock = RecentsLock.LOCK,
            steps = listOf(
                KeepRunningStep(
                    title = "App launch: manage manually",
                    howTo = "Turn off \"Manage automatically\" for Budgie, then keep Auto-launch, Secondary launch and Run in background on",
                    screens = listOf(
                        "com.hihonor.systemmanager/com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                        "com.hihonor.systemmanager/com.hihonor.systemmanager.appcontrol.activity.StartupAppControlActivity",
                    ),
                    extras = emptyMap(),
                    fallbacks = listOf(Fallback.APP_INFO),
                    status = StatusSource.NONE,
                ),
                KeepRunningStep(
                    title = "Battery optimization: Don't allow",
                    howTo = "Choose \"All apps\", find Budgie and choose \"Don't allow\"",
                    screens = emptyList(),
                    extras = emptyMap(),
                    fallbacks = listOf(Fallback.BATTERY_LIST, Fallback.APP_INFO),
                    status = StatusSource.BATTERY_ALLOWLIST,
                ),
            ),
        ),
        MakerEntry(
            maker = Maker.HUAWEI,
            label = "Huawei and older Honor (EMUI)",
            names = setOf("huawei"),
            recentsLock = RecentsLock.LOCK,
            steps = listOf(
                KeepRunningStep(
                    title = "App launch: manage manually",
                    howTo = "Turn off \"Manage automatically\" for Budgie, then keep Auto-launch, Secondary launch and Run in background on",
                    screens = listOf(
                        "com.huawei.systemmanager/com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity",
                        "com.huawei.systemmanager/com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity",
                    ),
                    extras = emptyMap(),
                    fallbacks = listOf(Fallback.APP_INFO),
                    status = StatusSource.NONE,
                ),
                KeepRunningStep(
                    title = "Battery optimization: Don't allow",
                    howTo = "Choose \"All apps\", find Budgie and choose \"Don't allow\"",
                    screens = emptyList(),
                    extras = emptyMap(),
                    fallbacks = listOf(Fallback.BATTERY_LIST, Fallback.APP_INFO),
                    status = StatusSource.BATTERY_ALLOWLIST,
                ),
            ),
        ),
        MakerEntry(
            maker = Maker.OPPO,
            label = "OPPO, OnePlus and realme (ColorOS, OxygenOS, realme UI)",
            names = setOf("oppo", "realme", "oneplus"),
            recentsLock = RecentsLock.LOCK,
            steps = listOf(
                KeepRunningStep(
                    title = "Allow auto launch",
                    howTo = "Turn on auto launch (Auto startup) for Budgie. Where Budgie's app info opens instead, it's under Battery usage.",
                    screens = listOf(
                        "com.coloros.safecenter/com.coloros.safecenter.startupapp.StartupAppListActivity",
                        "com.coloros.safecenter/com.coloros.safecenter.permission.startup.StartupAppListActivity",
                        "com.oneplus.security/com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity",
                    ),
                    extras = emptyMap(),
                    fallbacks = listOf(Fallback.APP_INFO),
                    status = StatusSource.NONE,
                ),
                KeepRunningStep(
                    title = "Battery: allow background activity",
                    howTo = "Tap Battery usage and turn on \"Allow background activity\"",
                    screens = emptyList(),
                    extras = emptyMap(),
                    fallbacks = listOf(Fallback.APP_INFO),
                    status = StatusSource.NONE,
                ),
            ),
        ),
        MakerEntry(
            maker = Maker.VIVO,
            label = "vivo and iQOO (OriginOS, Funtouch OS)",
            names = setOf("vivo", "iqoo"),
            recentsLock = RecentsLock.LOCK,
            steps = listOf(
                KeepRunningStep(
                    title = "Allow background and auto start",
                    howTo = "Allow auto start and high background power consumption for Budgie",
                    screens = listOf(
                        "com.vivo.permissionmanager/com.vivo.permissionmanager.activity.BgStartUpManagerActivity",
                        "com.iqoo.secure/com.iqoo.secure.ui.phoneoptimize.BgStartUpManager",
                        "com.iqoo.secure/com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity",
                        "com.vivo.abe/com.vivo.applicationbehaviorengine.ui.ExcessivePowerManagerActivity",
                    ),
                    extras = emptyMap(),
                    fallbacks = listOf(Fallback.APP_INFO),
                    status = StatusSource.NONE,
                ),
                KeepRunningStep(
                    title = "Battery: Unrestricted",
                    howTo = "Tap Battery and choose \"Unrestricted\" or allow high background usage",
                    screens = emptyList(),
                    extras = emptyMap(),
                    fallbacks = listOf(Fallback.APP_INFO),
                    status = StatusSource.NONE,
                ),
            ),
        ),
        MakerEntry(
            maker = Maker.ASUS,
            label = "ASUS",
            names = setOf("asus", "asustek"),
            recentsLock = RecentsLock.NONE,
            steps = listOf(
                KeepRunningStep(
                    title = "Allow auto-start",
                    howTo = "Allow auto-start for Budgie",
                    screens = listOf(
                        "com.asus.mobilemanager/com.asus.mobilemanager.autostart.AutoStartActivity",
                        "com.asus.mobilemanager/com.asus.mobilemanager.entry.FunctionActivity",
                    ),
                    extras = emptyMap(),
                    fallbacks = listOf(Fallback.APP_INFO),
                    status = StatusSource.NONE,
                ),
                KeepRunningStep(
                    title = "Battery: Unrestricted",
                    howTo = "Tap Battery and choose \"Unrestricted\"",
                    screens = emptyList(),
                    extras = emptyMap(),
                    fallbacks = listOf(Fallback.APP_INFO),
                    status = StatusSource.BATTERY_ALLOWLIST,
                ),
            ),
        ),
        MakerEntry(
            maker = Maker.MEIZU,
            label = "Meizu (Flyme)",
            names = setOf("meizu"),
            recentsLock = RecentsLock.LOCK,
            steps = listOf(
                KeepRunningStep(
                    title = "Allow running in the background",
                    howTo = "Allow Budgie to run in the background",
                    screens = listOf(
                        "com.meizu.safe/com.meizu.safe.permission.SmartBGActivity",
                    ),
                    extras = emptyMap(),
                    fallbacks = listOf(Fallback.APP_INFO),
                    status = StatusSource.NONE,
                ),
                KeepRunningStep(
                    title = "Battery: Unrestricted",
                    howTo = "Tap Battery and choose \"Unrestricted\"",
                    screens = emptyList(),
                    extras = emptyMap(),
                    fallbacks = listOf(Fallback.APP_INFO),
                    status = StatusSource.BATTERY_ALLOWLIST,
                ),
            ),
        ),
        MakerEntry(
            maker = Maker.TRANSSION,
            label = "Tecno, Infinix and itel",
            names = setOf("tecno", "infinix", "itel"),
            recentsLock = RecentsLock.LOCK,
            steps = listOf(
                KeepRunningStep(
                    title = "Allow auto start",
                    howTo = "Turn on auto start for Budgie",
                    screens = listOf(
                        "com.transsion.phonemaster/com.cyin.himgr.autostart.AutoStartActivity",
                    ),
                    extras = emptyMap(),
                    fallbacks = listOf(Fallback.APP_INFO),
                    status = StatusSource.NONE,
                ),
                KeepRunningStep(
                    title = "Battery: Unrestricted",
                    howTo = "Tap Battery and choose \"Unrestricted\"",
                    screens = emptyList(),
                    extras = emptyMap(),
                    fallbacks = listOf(Fallback.APP_INFO),
                    status = StatusSource.BATTERY_ALLOWLIST,
                ),
            ),
        ),
        MakerEntry(
            maker = Maker.OTHER,
            label = "this phone",
            names = emptySet(),
            recentsLock = RecentsLock.NONE,
            steps = listOf(
                KeepRunningStep(
                    title = "Battery: Unrestricted",
                    howTo = "Tap App battery usage (Battery on older versions), turn on \"Allow background usage\" if it's there, and choose \"Unrestricted\"",
                    screens = emptyList(),
                    extras = emptyMap(),
                    fallbacks = listOf(Fallback.APP_INFO),
                    status = StatusSource.BATTERY_ALLOWLIST,
                ),
            ),
        ),
    )

    fun entry(maker: Maker): MakerEntry = TABLE.first { it.maker == maker }

    /** Manufacturer first, then brand; whole lowercase tokens; [Maker.OTHER] when nothing matches. */
    fun detect(manufacturer: String, brand: String): Maker =
        matchTokens(manufacturer) ?: matchTokens(brand) ?: Maker.OTHER

    // lowercase() is locale-independent, so a Turkish phone still reads "ITEL" as "itel".
    private fun tokensOf(name: String): Set<String> =
        name.lowercase().split(NOT_TOKEN).filterTo(HashSet()) { it.isNotEmpty() }

    private val NOT_TOKEN = Regex("[^a-z0-9]+")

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
    fun subtitle(status: StepStatus, howTo: String): String =
        if (status == StepStatus.DONE) "Done \u00B7 $howTo" else howTo

    /** Null for [RecentsLock.NONE]. */
    fun recentsNote(lock: RecentsLock): String? = when (lock) {
        RecentsLock.NONE -> null
        RecentsLock.LOCK -> LOCK_NOTE
        RecentsLock.KEEP_OPEN -> KEEP_OPEN_NOTE
    }

    fun closingNote(label: String): String =
        "Settings for $label. If a step's screen doesn't exist on this phone, Budgie's app info opens instead. Makers move these settings between versions: if the screen that opens doesn't have it, search the phone's settings for its name."

    private const val LOCK_NOTE = "Also lock Budgie in the recent apps: open this screen, open the recent apps, then long-press (or swipe down on) Budgie and tap the lock. \"Clear all\" then leaves it running."

    private const val KEEP_OPEN_NOTE = "Also keep Budgie open in the recent apps: open this screen, open the recent apps, tap Budgie's icon above its preview and choose \"Keep open\". \"Close all\" then leaves it running."

    private const val APP_LABEL = "Budgie"

    /** AppOpsManager.MODE_ALLOWED, written out so this file stays free of Android types. */
    private const val MODE_ALLOWED = 0

    // Android's own constants as literals, so the JVM tests never need android.jar.
    private const val ACTION_APP_INFO = "android.settings.APPLICATION_DETAILS_SETTINGS"
    private const val ACTION_BATTERY_LIST = "android.settings.IGNORE_BATTERY_OPTIMIZATION_SETTINGS"
    private const val ACTION_POWER_USAGE = "android.intent.action.POWER_USAGE_SUMMARY"
}
