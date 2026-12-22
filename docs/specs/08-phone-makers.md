# 08 — Keeping the service alive: the phone-maker list

Status: **approved on 2026-12-21, with D1 (a): a step that is done shows "Done · <how-to>".**
Plan: [rewrite-plan.md](../rewrite-plan.md), PR 8. Review findings: [legacy-code-review.md](../legacy-code-review.md) §1.1–§1.9 and §1's test gaps.

This description is the only source for the new code. It says what the code must do, not how the old code did it.

## Scope

Inherited lines counted with `scripts/inherited_lines.py` at `7fc6842`: `BackgroundSettings.kt` 139 (every line with content), `BackgroundSettingsTest.kt` 27, `BackgroundSettingsActivity.kt` 11, `SettingsScreen.addBackgroundSteps` 11. All of it is evilknivel's 1.3.0 commit `b3b2d7e`, apart from the `onCreate` override lines (phone-whisper).

### Rewritten from this description

1. **`KeepRunning.kt` (new, pure Kotlin, no Android imports).** The maker table, maker detection, `candidates`, the status rule, and the texts. Replaces `BackgroundSettings.kt`, which is deleted.
2. **`KeepRunningScreens.kt` (new, Android side).** Detection from `Build`, reading each step's status, opening a step's screens.
3. **`SystemScreens.kt` (new).** One shared "start the first screen that opens, else a toast" helper (§1.3).
4. **`KeepRunningActivity.kt`.** Replaces `BackgroundSettingsActivity.kt` (deleted). The manifest entry is renamed with it.
5. **`SettingsScreen.addKeepRunningSteps()`.** Replaces `addBackgroundSteps()`. PR 6 left that function untouched for this PR.
6. **Tests.** `BackgroundSettingsTest.kt` is deleted. `KeepRunningTest.kt` and `KeepRunningTableTest.kt` are written from this description.

### Changed as callers (only as far as the new names need)

| File | Owner | Change |
|---|---|---|
| `MainActivity` | PR 7 | The "Keep running" row's subtitle reads the label from `KeepRunningScreens.current().label`. The text stays "Background and battery settings for <label>". |
| `SetupWizardActivity` | PR 7 | The "Keep running" page shows `text(KeepRunning.INTRO)`, then calls `addKeepRunningSteps()`. |
| `AccessibilityDisclosure` | PR 6 | Its private start-or-toast function goes. `openSettings` and `openAppInfo` call `startFirst` with one intent each, and keep their own failure texts (§1.3). |
| `AndroidManifest.xml` | — | `.BackgroundSettingsActivity` becomes `.KeepRunningActivity`, still `exported="false"`. |

Renaming the activity is safe. An update force-stops the app, which ends its activities, so a task from before the update reopens from `MainActivity`. Nothing else names the activity: the tile and the notices open `MainActivity`.

## Behaviour

### Why this exists

Many phone makers stop background apps on top of Android's own battery saving. "Clear all" in the recent apps (HyperOS's OneKeyClean and the like) kills every process that isn't exempt. Android restarts a killed accessibility service only if the maker's system lets the app start again. Otherwise the service stays in Android's "crashed" list, and the accessibility settings show Budgie as not working until it is switched off and on. Verified on a Xiaomi with HyperOS (1.3.0, `b3b2d7e`): with Autostart allowed, the service was rebound within 5 s.

Keep running lists, for the detected maker, the system settings that prevent this, and opens them. The makers' screens are not public API. Each step tries known screens from several system versions, then public Android screens.

### Where it shows

- **Main screen:** the "Keep running" row (battery icon), subtitle "Background and battery settings for <label>", opens `KeepRunningActivity`.
- **`KeepRunningActivity`:** title "Keep running". A `note` with `INTRO`, then the steps (below).
- **Setup assistant:** the "Keep running" page shows `INTRO` as body text, then the same steps.

`INTRO` (unchanged): "Many phones stop apps in the background to save battery, or when you clear the recent apps. Android then often doesn't restart Budgie: the accessibility settings show it as not working until you turn it off and on again. These settings prevent that."

### The steps on screen (`addKeepRunningSteps`)

For the detected maker:
1. One row per step, from `settingsRow`. The title is "<n>. <step title>", numbered from 1. The subtitle is always visible.
   - A tap opens the step (see "Opening a step").
   - The subtitle is set on every refresh (`onRefresh`, so on resume and after each change) from the step's status: `subtitle(status, howTo)`. The status is read once per step per refresh.
2. If the maker has a way to keep an app in the recent apps, a `note` with that maker's recents text (below).
3. A closing `note`: `closingNote(label)`.

Rows use the shared row helpers and theme colors, and `regroup` gives them their card shapes. Notes end the group.

### Step status

Each step has a **status source** in the table:

| Source | Read with | Result |
|---|---|---|
| `NONE` | nothing | `UNKNOWN` |
| `BATTERY_ALLOWLIST` | `PowerManager.isIgnoringBatteryOptimizations(packageName)` | true: `DONE`; false: `TODO`; no `PowerManager`: `UNKNOWN` |
| `XIAOMI_AUTOSTART` | Xiaomi's Autostart app op (below) | mode 0 (`MODE_ALLOWED`): `DONE`; any other mode: `TODO`; the read failed: `UNKNOWN` |

- **Xiaomi Autostart.** Xiaomi stores Autostart as its own app op, code `10008`. The read calls the hidden `AppOpsManager.checkOpNoThrow(int op, int uid, String packageName)` through reflection, with this app's uid (`Process.myUid()`) and package. It is not public API: any exception (no such method, hidden-API refusal, an exception inside the call) or a non-integer result is a failed read. The first failure in a process is logged at warn level; later ones are not logged. *(review round 1)* The log names the class of the exception the call threw (for the reflective call, the exception thrown inside it, unwrapped from `InvocationTargetException`), or gives a short reason for a missing `AppOpsManager` or a non-integer result. *(review round 1)* The method is looked up once per process; a failed lookup is remembered (and logged once), so each refresh only invokes it. The method is a framework method, so R8 needs no keep rule.
- **`UNKNOWN` where Android's allowlist doesn't reflect the maker's setting (§1.6).** On vivo and on ColorOS (OPPO, OnePlus, realme), the maker's "background activity" toggle is separate from Android's battery optimization allowlist. Android could say the app is exempt while the maker's toggle is off, or the reverse. Those steps now use `NONE`, so their rows never claim "Done".
- **Row subtitle** (D1, recommended option): `DONE` shows "Done · <how-to>"; `TODO` and `UNKNOWN` show the how-to alone.
- A status read never throws to the screen: every exception becomes `UNKNOWN`.

### Opening a step

`candidates(step, packageName)` is a pure function that gives the order to try:
1. **The step's maker screens**, in table order (the newest system version first). Each carries the step's extras, resolved for this app.
2. **The step's fallbacks**, in table order. They carry no extras.
   - `BATTERY_LIST`: Android's battery optimization list (`android.settings.IGNORE_BATTERY_OPTIMIZATION_SETTINGS`, no data).
   - `POWER_USAGE`: Android's battery screen (`android.intent.action.POWER_USAGE_SUMMARY`, no data).
   - `APP_INFO`: Budgie's app info (`android.settings.APPLICATION_DETAILS_SETTINGS`, data `package:<packageName>`).

Rules the table must keep (tests pin them):
- **Every step's last fallback is `APP_INFO`, and nothing comes after it.** App info opens on every phone, so anything after it would never be tried (§1.1). On Android 12+, app info has the Battery entry with "Unrestricted".
- **`BATTERY_LIST` only where the step's how-to describes that list, and then first** (before app info). This is the Huawei and Honor battery step. Their how-to ("Choose \"All apps\", …") describes the list, and app info would always open first otherwise (`24aa749`).
- **`POWER_USAGE` only for Samsung's never-sleeping step,** before app info (§1.5). Where neither Device care screen opens, Android's battery screen still leads to Background usage limits; app info doesn't have that list.

Opening (`KeepRunningScreens.open(activity, step)`):
- Each candidate becomes an intent: a screen becomes an explicit component with its extras as string extras; an action gets its data URI, if any. Every intent gets `FLAG_ACTIVITY_NEW_TASK`, as today, so the maker's screen opens in its own task and Budgie's task stays as it was in the recent apps (the recents-lock note relies on that).
- `startFirst` tries them in order: the first that starts ends the search. `ActivityNotFoundException` (not on this system version) and `SecurityException` (some makers' screens exist but aren't exported) move on to the next, and so does any other `RuntimeException` *(review round 1)*. If none starts, a long toast says "Can't open this setting on this phone".
- No `<queries>` entry is needed: explicit components and these actions don't depend on package visibility.
- Budgie doesn't use `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`, which Google Play restricts. The user changes the setting on the system screen.

### `startFirst` (§1.3)

`fun Activity.startFirst(intents: List<Intent>, failure: String): Boolean`, in `SystemScreens.kt`. It tries `startActivity` on each intent in order and returns true at the first that starts. `ActivityNotFoundException` and `SecurityException` move on to the next intent. *(review round 1, owner's decision)* Any other `RuntimeException` from `startActivity` moves on too: an unknown maker's ROM could throw something else from a non-public screen, and a tap must never crash. Checked exceptions can't come from `startActivity`, and `Error`s are not caught. If none starts, it shows `failure` as a long toast and returns false. It adds no flags of its own.

It logs at info level, tag "Budgie":
- each intent refused, with its target and the exception's class name;
- *(review round 1)* at warn level instead, an intent refused with any other `RuntimeException`, with its target and the class name;
- the one that opened.

The target is the component as `package/class`, else the action. Only Budgie's own package appears in the data, so nothing private is logged.

`AccessibilityDisclosure.openSettings` and `openAppInfo` use it with one intent each, so they now also survive a `SecurityException`. Their failure texts stay "Can't open the accessibility settings on this phone" and "Can't open the app info screen on this phone".

### Maker detection

`detect(manufacturer, brand): Maker` is pure:
1. Each name is lowercased with `Locale.ROOT` (Kotlin's `lowercase()`), then split into tokens at every character that isn't `a`–`z` or `0`–`9`. Empty tokens are dropped. So "TECNO MOBILE LIMITED" gives `tecno`, `mobile`, `limited`; a Turkish default locale doesn't change "ITEL".
2. **The manufacturer decides first.** Walk the table in order and take the first entry with a name equal to one of the manufacturer's tokens.
3. Only if no entry matches the manufacturer, do the same with the brand.
4. Otherwise `OTHER`.

What this changes:
- **Whole words, not substrings (§1 test gaps).** "itel" no longer matches inside a longer word, and "vivo" no longer matches inside one either.
- **Honor phones made by Huawei (§1.8).** These report manufacturer `HUAWEI` and brand `HONOR`. They now get Huawei's entry, whose system manager is `com.huawei.systemmanager`. Phones from Honor (manufacturer `HONOR`) keep Honor's entry. Under minSdk 30 few such phones remain, but the rule costs nothing.

`KeepRunningScreens.current()` detects once per process, from `Build.MANUFACTURER` and `Build.BRAND` (null read as ""), and returns that maker's table entry.

### The table

Each entry: maker, label, names (the tokens matched), recents lock, and steps. Each step: title, how-to, maker screens (`package/class`, newest first), extras, fallbacks and status source. The label appears in the main-screen subtitle and the closing note.

Extras: Xiaomi's battery step sends `package_name` = Budgie's package and `package_label` = "Budgie" to both of its screens. HyperOS's app details screen and MIUI's battery saver list use them to show Budgie. "Budgie" is a literal, also in test builds.

"Confirmed" says what was seen on a real phone, from the git history and the changelog. Everything marked *best effort* comes from dontkillmyapp.com and makers' known screen names, and was never checked on that maker's phone.

#### Makers, in matching order

| Maker | Label | Names | Recents lock |
|---|---|---|---|
| `XIAOMI` | Xiaomi, Redmi and POCO (HyperOS, MIUI) | `xiaomi`, `redmi`, `poco` | `LOCK` |
| `SAMSUNG` | Samsung (One UI) | `samsung` | `KEEP_OPEN` (new, §1.5) |
| `HONOR` | Honor (MagicOS) | `honor` | `LOCK` |
| `HUAWEI` | Huawei and older Honor (EMUI) | `huawei` | `LOCK` |
| `OPPO` | OPPO, OnePlus and realme (ColorOS, OxygenOS, realme UI) | `oppo`, `realme`, `oneplus` | `LOCK` |
| `VIVO` | vivo and iQOO (OriginOS, Funtouch OS) | `vivo`, `iqoo` | `LOCK` |
| `ASUS` | ASUS | `asus`, `asustek` | `NONE` |
| `MEIZU` | Meizu (Flyme) | `meizu` | `LOCK` |
| `TRANSSION` | Tecno, Infinix and itel | `tecno`, `infinix`, `itel` | `LOCK` |
| `OTHER` | this phone | (none) | `NONE` |

Changed labels: Huawei names the older Honor phones it now covers (§1.8); OPPO names OxygenOS and realme UI, which OnePlus and realme users know (§1.9). `asustek` is added because a token match no longer finds `asus` inside it.

#### Steps

Texts are exact. A one-sentence how-to has no final period; one of several sentences has them all (the project's rule since `351c713`).

**XIAOMI**

| # | Title | How-to | Screens | Fallbacks | Status | Confirmed |
|---|---|---|---|---|---|---|
| 1 | Allow Autostart | Turn on Autostart for Budgie. Without it the system won't restart the service after clearing recent apps. | `com.miui.securitycenter/com.miui.permcenter.autostart.AutoStartManagementActivity` | `APP_INFO` | `XIAOMI_AUTOSTART` | **Yes, the setting:** HyperOS, `b3b2d7e` (service rebound within 5 s). The commit doesn't record which screen opened, or whether the status read worked. |
| 2 | Battery saver: No restrictions | Tap Battery saver and choose "No restrictions" | `com.miui.securitycenter/com.miui.appmanager.ApplicationsDetailsActivity` (HyperOS app details), then `com.miui.powerkeeper/com.miui.powerkeeper.ui.HiddenAppsConfigActivity` (older MIUI battery saver list); both with `package_name`, `package_label` | `APP_INFO` | `NONE` | Best effort |

**SAMSUNG**

| # | Title | How-to | Screens | Fallbacks | Status | Confirmed |
|---|---|---|---|---|---|---|
| 1 | Battery: Unrestricted | Tap Battery and choose "Unrestricted" | — | `APP_INFO` | `BATTERY_ALLOWLIST` | Best effort (One UI's "Unrestricted" is Android's allowlist) |
| 2 | Never auto sleeping apps | Background usage limits → Never auto sleeping apps (Never sleeping apps on older versions) → + → Budgie. Also make sure it isn't under Sleeping or Deep sleeping apps. | `com.samsung.android.lool/com.samsung.android.sm.battery.ui.BatteryActivity`, then `com.samsung.android.sm/com.samsung.android.sm.battery.ui.BatteryActivity` | `POWER_USAGE`, `APP_INFO` | `NONE` | Best effort |

Changed (§1.5): One UI 6.1+ calls the list "Never auto sleeping apps"; the `POWER_USAGE` fallback; the recents note.

**HUAWEI** (package `com.huawei.systemmanager`) and **HONOR** (package `com.hihonor.systemmanager`) have the same steps:

| # | Title | How-to | Screens | Fallbacks | Status | Confirmed |
|---|---|---|---|---|---|---|
| 1 | App launch: manage manually | Turn off "Manage automatically" for Budgie, then keep Auto-launch, Secondary launch and Run in background on | `<pkg>/<pkg>.startupmgr.ui.StartupNormalAppListActivity`, then `<pkg>/<pkg>.appcontrol.activity.StartupAppControlActivity`, written out in full for each package | `APP_INFO` | `NONE` | Best effort. Honor's names are Huawei's with the package renamed, never seen on a phone. |
| 2 | Battery optimization: Don't allow | Choose "All apps", find Budgie and choose "Don't allow" | — | `BATTERY_LIST`, `APP_INFO` | `BATTERY_ALLOWLIST` | The list and the status are public Android API. The order is from `24aa749` (reasoning, not a phone). |

Dropped (§1.7): `<pkg>.optimize.process.ProtectActivity`, EMUI's "Protected apps", which ended before Android 11.

Written out, the four screens are:
- `com.huawei.systemmanager/com.huawei.systemmanager.startupmgr.ui.StartupNormalAppListActivity`
- `com.huawei.systemmanager/com.huawei.systemmanager.appcontrol.activity.StartupAppControlActivity`
- `com.hihonor.systemmanager/com.hihonor.systemmanager.startupmgr.ui.StartupNormalAppListActivity`
- `com.hihonor.systemmanager/com.hihonor.systemmanager.appcontrol.activity.StartupAppControlActivity`

**OPPO**

| # | Title | How-to | Screens | Fallbacks | Status | Confirmed |
|---|---|---|---|---|---|---|
| 1 | Allow auto launch | Turn on auto launch (Auto startup) for Budgie. Where Budgie's app info opens instead, it's under Battery usage. | `com.coloros.safecenter/com.coloros.safecenter.startupapp.StartupAppListActivity`, then `com.coloros.safecenter/com.coloros.safecenter.permission.startup.StartupAppListActivity`, then `com.oneplus.security/com.oneplus.security.chainlaunch.view.ChainLaunchAppListActivity` | `APP_INFO` | `NONE` | Best effort |
| 2 | Battery: allow background activity | Tap Battery usage and turn on "Allow background activity" | — | `APP_INFO` | `NONE` (was the allowlist, §1.6) | Best effort |

Dropped:
- `com.coloros.safecenter/com.coloros.privacypermissionsentry.PermissionTopActivity` (§1.4). It is ColorOS's general permissions hub, with no path from there to app info, where ColorOS 12+ keeps the toggle. Without it, app info opens, and the how-to now says where to look there.
- `com.oppo.safe/com.oppo.safe.permission.startup.StartupAppListActivity` (§1.7): ColorOS from before Android 11.

**VIVO**

| # | Title | How-to | Screens | Fallbacks | Status | Confirmed |
|---|---|---|---|---|---|---|
| 1 | Allow background and auto start | Allow auto start and high background power consumption for Budgie | `com.vivo.permissionmanager/com.vivo.permissionmanager.activity.BgStartUpManagerActivity`, then `com.iqoo.secure/com.iqoo.secure.ui.phoneoptimize.BgStartUpManager`, then `com.iqoo.secure/com.iqoo.secure.ui.phoneoptimize.AddWhiteListActivity`, then `com.vivo.abe/com.vivo.applicationbehaviorengine.ui.ExcessivePowerManagerActivity` | `APP_INFO` | `NONE` | Best effort |
| 2 | Battery: Unrestricted | Tap Battery and choose "Unrestricted" or allow high background usage | — | `APP_INFO` | `NONE` (was the allowlist, §1.6) | Best effort |

The review thinks the last two vivo screens are "probably" older than Android 11. They stay until someone checks (see "Questions about the table").

**ASUS**

| # | Title | How-to | Screens | Fallbacks | Status | Confirmed |
|---|---|---|---|---|---|---|
| 1 | Allow auto-start | Allow auto-start for Budgie | `com.asus.mobilemanager/com.asus.mobilemanager.autostart.AutoStartActivity`, then `com.asus.mobilemanager/com.asus.mobilemanager.entry.FunctionActivity` | `APP_INFO` | `NONE` | Best effort |
| 2 | Battery: Unrestricted | Tap Battery and choose "Unrestricted" | — | `APP_INFO` | `BATTERY_ALLOWLIST` | Best effort |

**MEIZU**

| # | Title | How-to | Screens | Fallbacks | Status | Confirmed |
|---|---|---|---|---|---|---|
| 1 | Allow running in the background | Allow Budgie to run in the background | `com.meizu.safe/com.meizu.safe.permission.SmartBGActivity` | `APP_INFO` | `NONE` | Best effort |
| 2 | Battery: Unrestricted | Tap Battery and choose "Unrestricted" | — | `APP_INFO` | `BATTERY_ALLOWLIST` | Best effort |

**TRANSSION**

| # | Title | How-to | Screens | Fallbacks | Status | Confirmed |
|---|---|---|---|---|---|---|
| 1 | Allow auto start | Turn on auto start for Budgie | `com.transsion.phonemaster/com.cyin.himgr.autostart.AutoStartActivity` | `APP_INFO` | `NONE` | Best effort |
| 2 | Battery: Unrestricted | Tap Battery and choose "Unrestricted" | — | `APP_INFO` | `BATTERY_ALLOWLIST` | Best effort |

**OTHER**

| # | Title | How-to | Screens | Fallbacks | Status | Confirmed |
|---|---|---|---|---|---|---|
| 1 | Battery: Unrestricted | Tap App battery usage (Battery on older versions), turn on "Allow background usage" if it's there, and choose "Unrestricted" | — | `APP_INFO` | `BATTERY_ALLOWLIST` | The status is public API. The how-to follows Pixels on Android 14 and 15 (§1.9), not checked on a phone. |

Every screen string kept above is byte-identical to today's `ComponentName` package and class. Only these are dropped: `ProtectActivity` (Huawei and Honor), `com.oppo.safe…` and `PermissionTopActivity`.

#### Recents notes

- `LOCK` (unchanged): "Also lock Budgie in the recent apps: open this screen, open the recent apps, then long-press (or swipe down on) Budgie and tap the lock. \"Clear all\" then leaves it running."
- `KEEP_OPEN` (new, Samsung, §1.5, best effort): "Also keep Budgie open in the recent apps: open this screen, open the recent apps, tap Budgie's icon above its preview and choose \"Keep open\". \"Close all\" then leaves it running."
- `NONE`: no note.

#### Closing note (§1.9)

"Settings for <label>. If a step's screen doesn't exist on this phone, the next screen Budgie knows opens instead, ending at Budgie's app info. Makers move these settings between versions: if the screen that opens doesn't have it, search the phone's settings for its name."

Today's note claimed that app info opens whenever a screen doesn't. That isn't true when a *wrong* screen opens (§1.4, §1.5), so the new note also says what to do then. *(review round 1)* "the next screen Budgie knows opens instead, ending at Budgie's app info" replaces "Budgie's app info opens instead": on Samsung's step 2, Android's battery screen comes before app info, and on Huawei and Honor's step 2 the battery optimization list does.

#### Questions about the table (kept, not changed)

These may no longer exist on Android 11+. Each stays until it is checked on that maker's phone, because removing a working one costs more than one that fails and falls through:
- vivo: `com.iqoo.secure/…AddWhiteListActivity` and `com.vivo.abe/…ExcessivePowerManagerActivity`. The review says "probably" older than Android 11.
- OPPO: `com.coloros.safecenter/com.coloros.safecenter.permission.startup.StartupAppListActivity` (an older ColorOS naming?). Also `com.oneplus.security/…ChainLaunchAppListActivity`: OxygenOS 11 at most, since OxygenOS 12 is built on ColorOS.
- Samsung: `com.samsung.android.sm/…BatteryActivity` (Smart Manager, before Device care). And does `com.samsung.android.lool/…BatteryActivity` still open on One UI 6.1+, where Battery moved out of Device care?
- Xiaomi: `com.miui.powerkeeper/…HiddenAppsConfigActivity` on MIUI 12.5 and later.
- ASUS: both `com.asus.mobilemanager` screens, on the near-stock systems since the Zenfone 7.
- Honor: the `com.hihonor.systemmanager` names (derived from Huawei's).

## What changes (by review §)

| § | Finding | Change |
|---|---|---|
| 1.1 | The battery list after app info can never run | Fallbacks are explicit per step and end with app info. The list appears only where the how-to describes it, and comes first. |
| 1.2 | A step marked Done hides its instructions | "Done · <how-to>" (D1). The KDoc no longer promises a ✓. |
| 1.3 | Duplicated start-or-toast logic, fully qualified `Toast` | One helper, `startFirst`, used by Keep running and `AccessibilityDisclosure`. |
| 1.4 | OPPO's permissions hub as a fallback | Dropped. App info opens instead, and the how-to says it's under Battery usage there. |
| 1.5 | Samsung: no recents note, old list name, weak fallback | `KEEP_OPEN` note; "Never auto sleeping apps"; `POWER_USAGE` before app info. |
| 1.6 | The allowlist doesn't reflect vivo's or ColorOS's toggle | Those steps' status source is `NONE`. |
| 1.7 | Fallbacks older than minSdk 30 | `ProtectActivity` and `com.oppo.safe…` dropped. The two vivo "probably" entries are listed as questions. |
| 1.8 | Honor phones made by Huawei get Honor's package | The manufacturer decides before the brand. |
| 1.9 | Wording | OPPO label, the OTHER how-to for Android 14–15, the closing note. |
| Test gaps | `open()` order, mixed Huawei/Honor, ASUS, Meizu, substring false positives, the Xiaomi extra, recents lock for all makers | All covered by the tests below. |

## Decision for the owner

**D1. What a step's row says once its status reads "Done"** (§1.2).

- **(a) "Done · <how-to>" (recommended).** The instruction stays visible, which helps on steps with more than one toggle (Huawei's three launch switches, vivo's two settings). It also helps when the user wants to check the setting again after a system update reset it, which some makers do. The status still leads the line.
- **(b) "Done" alone, as today, with the KDoc fixed.** This keeps the convention from `351c713` that a status row shows only its status word. Once done, the how-to is gone until the setting is undone.

`TODO` and `UNKNOWN` show the how-to alone either way.

## Lessons kept (decisions made since the fork, with their reasons)

- **Why the screen exists.** After "clear all", a maker's cleaner that doesn't allow a restart leaves the service in Android's "crashed" list. On HyperOS, Autostart fixes this: the service was rebound within 5 s (`b3b2d7e`). "On, but not running" on the main screen points here.
- **Fallback order.** Maker screens first, the newest system version first, then public Android screens, app info last. App info always opens, so it must be last.
- **`batteryListFirst`** (now `BATTERY_LIST` as the first fallback). Only where the how-to describes the battery optimization list, which is Huawei and Honor's "All apps" step (`24aa749`). The other battery steps describe app info's Battery entry and keep app info.
- **Both exceptions are caught.** `ActivityNotFoundException` for screens missing on this version; `SecurityException` for screens that exist but aren't exported. *(review round 1)* Any other `RuntimeException` is caught too, logged at warn level.
- **A toast when nothing opens** (`3e2fff4`): "Can't open this setting on this phone". Before that, a failed tap did nothing.
- **No `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`.** It is policy-sensitive on Google Play. The user changes the setting on the system screen.
- **No `<queries>`** for explicit components.
- **Xiaomi's extras** `package_name` and `package_label` on its battery screens.
- **Xiaomi Autostart is read through its app op** (`10008`), and a failed read is "unknown", never "done".
- **Status is read on every refresh** (resume included), so returning from the system screen updates the row.
- **Status words without a tick** (`351c713`).
- **Log tag "Budgie"** (`f363e4c`), so one logcat filter covers the app.
- **`FLAG_ACTIVITY_NEW_TASK`** on the maker's screens, as today.

## Performance

None beyond good code. Detection runs once per process; each refresh does one cheap read per step (a binder call or a reflective call); nothing runs off the screens.

## Interface for the tests

The table and every decision are pure Kotlin in `KeepRunning.kt`, with no Android types, so JVM tests cover them. Names are a proposal; the implementation agent may refine them, but the tests must keep passing.

**Types** (top-level in `io.github.oorgalorg.budgie`):
- `enum class Maker { XIAOMI, SAMSUNG, HONOR, HUAWEI, OPPO, VIVO, ASUS, MEIZU, TRANSSION, OTHER }`.
- `enum class Fallback { BATTERY_LIST, POWER_USAGE, APP_INFO }`.
- `enum class StatusSource { NONE, BATTERY_ALLOWLIST, XIAOMI_AUTOSTART }`.
- `enum class StepStatus { DONE, TODO, UNKNOWN }`.
- `enum class RecentsLock { NONE, LOCK, KEEP_OPEN }`.
- `enum class ExtraValue { PACKAGE_NAME, APP_LABEL }`. `APP_LABEL` resolves to "Budgie".
- `data class KeepRunningStep(val title: String, val howTo: String, val status: StatusSource, val screens: List<String> = emptyList(), val extras: Map<String, ExtraValue> = emptyMap(), val fallbacks: List<Fallback> = listOf(Fallback.APP_INFO))`. *(deep review)* The last three have defaults, and the table leaves out an argument that equals its default.
  - `screens` are `package/class`, the class written in full (no leading `.`), newest first.
  - `extras` keep their order (`mapOf`).
- `data class MakerEntry(val maker: Maker, val label: String, val names: Set<String>, val recentsLock: RecentsLock, val steps: List<KeepRunningStep>)`.
- `sealed interface OpenTarget`, with nested (tests prep: named `OpenTarget`, not `Candidate`, because `InsertDecision.kt` already declares a top-level `Candidate` in the same package):
  - `data class Screen(val packageName: String, val className: String, val extras: Map<String, String>) : OpenTarget`;
  - `data class Action(val action: String, val data: String?) : OpenTarget`.

**`object KeepRunning`:**
- `val TABLE: List<MakerEntry>`. Matching order as in "Makers, in matching order", `OTHER` last, one entry per `Maker`.
- `fun entry(maker: Maker): MakerEntry`.
- `fun detect(manufacturer: String, brand: String): Maker`. The rule in "Maker detection".
- `fun candidates(step: KeepRunningStep, packageName: String): List<OpenTarget>` (tests prep: the element type renamed):
  - one `Screen` per screen string, split at its first `/`, with every extra resolved (`PACKAGE_NAME` → `packageName`, `APP_LABEL` → "Budgie");
  - then one `Action` per fallback: `APP_INFO` → `Action("android.settings.APPLICATION_DETAILS_SETTINGS", "package:<packageName>")`, `BATTERY_LIST` → `Action("android.settings.IGNORE_BATTERY_OPTIMIZATION_SETTINGS", null)`, `POWER_USAGE` → `Action("android.intent.action.POWER_USAGE_SUMMARY", null)`.
- `fun status(source: StatusSource, allowlisted: () -> Boolean?, autostartMode: () -> Int?): StepStatus`:
  - `NONE` → `UNKNOWN`, calling neither function;
  - `BATTERY_ALLOWLIST` calls only `allowlisted`: true `DONE`, false `TODO`, null `UNKNOWN`;
  - `XIAOMI_AUTOSTART` calls only `autostartMode`: 0 `DONE`, another value `TODO`, null `UNKNOWN`.
- `fun subtitle(status: StepStatus, howTo: String): String`. Per D1: under (a), `DONE` gives "Done · " + `howTo`; under (b), "Done". `TODO` and `UNKNOWN` give `howTo`.
- `fun recentsNote(lock: RecentsLock): String?`. The texts in "Recents notes"; null for `NONE`.
- `fun closingNote(label: String): String`.
- `const val INTRO` and `const val OPEN_FAILED = "Can't open this setting on this phone"`.

**Android side (phone-checked, not JVM-tested):**
- `object KeepRunningScreens`:
  - `fun current(): MakerEntry`, detected once per process;
  - `fun status(context: Context, step: KeepRunningStep): StepStatus`, which wires `PowerManager` and the app-op read into `KeepRunning.status`;
  - `fun open(activity: Activity, step: KeepRunningStep)`.
- `fun Activity.startFirst(intents: List<Intent>, failure: String): Boolean` (`SystemScreens.kt`).
- `SettingsScreen.addKeepRunningSteps()` (protected, on `LinearLayout`) and `KeepRunningActivity` (via PR 6's `buildScreen` hook).

The tests that pin these names are `KeepRunningTest` and `KeepRunningTableTest`.

## Tests (JVM)

- **`KeepRunningTableTest`: the golden table.** It writes the whole of `TABLE` out as text, in order, and compares it with an expected text in the test. For each maker: `maker`, `label`, `names`, `recentsLock`. For each step: `title`, `howTo`, every screen string, the extras, the fallbacks and the status source. The expected text is the tables above, exactly. Any edit to the table must edit this test.
- **Table rules** (`KeepRunningTest`):
  - one entry per `Maker`, `OTHER` last with no names, and no name in two entries;
  - every maker has at least one step;
  - every step's last fallback is `APP_INFO`, and `APP_INFO` appears once;
  - `BATTERY_LIST` appears exactly in the steps whose how-to contains "All apps", and there it is the first fallback (Huawei and Honor step 2);
  - `POWER_USAGE` appears only in Samsung step 2;
  - every screen string has exactly one `/`, a non-empty package, a class that doesn't start with `.`, and no screen appears twice within a step;
  - *(deep review)* The status sources, the recents lock of every maker, the absence of the dropped screens (any class ending `optimize.process.ProtectActivity`, any `com.oppo.safe/` screen, `com.coloros.privacypermissionsentry.PermissionTopActivity`) and Huawei's and Honor's own `systemmanager` packages are pinned value for value by the golden table, so `KeepRunningTest` doesn't check them again.
- **`detect`:**
  - the old cases: ("Xiaomi", "POCO") Xiaomi; ("", "Redmi") Xiaomi; ("samsung", "samsung") Samsung; ("HONOR", "HONOR") Honor; ("HUAWEI", "HUAWEI") Huawei; ("OnePlus", "OnePlus") and ("realme", "realme") OPPO; ("vivo", "iQOO") vivo; ("TECNO MOBILE LIMITED", "TECNO") Transsion; ("Google", "google") `OTHER`;
  - new: ("HUAWEI", "HONOR") Huawei (§1.8); ("asus", "asus") and ("ASUSTeK Computer Inc.", "") ASUS; ("Meizu", "meizu") Meizu; ("INFINIX MOBILITY LIMITED", "Infinix") and ("itel", "itel") Transsion; ("OPPO", "OPPO") OPPO;
  - whole words: ("Kitel", "Kitel"), ("Vivolink", "Vivolink") and ("Samsungite", "x") give `OTHER`;
  - the manufacturer decides first: ("Xiaomi", "HONOR") Xiaomi; the brand decides when the manufacturer matches nothing: ("Unknown Ltd", "realme") OPPO;
  - *(review round 1)* within one name, table order decides: ("Huawei Honor", "") Honor; ("Poco Samsung", "") Xiaomi;
  - empty names give `OTHER`;
  - with the default locale set to Turkish (restored afterwards), ("ITEL", "ITEL") is still Transsion.
- **`candidates`:**
  - Xiaomi step 2 with "com.example": the two screens in order, each with extras exactly {`package_name`: "com.example", `package_label`: "Budgie"}, then `APP_INFO` with data "package:com.example" and no extras;
  - Huawei step 2: exactly [battery list, app info];
  - Samsung step 2: [lool screen, sm screen, power usage, app info];
  - `OTHER` step 1: exactly [app info];
  - for every step of every maker: the screens come first in table order, each with the step's extra keys in order, then one `Action` per fallback, and the last candidate is app info. *(deep review)* The test doesn't rebuild the expected candidates itself; the exact lists above pin the values.
- **`status`:** each source with each reading, including null. `NONE` calls neither function, and each source calls only its own: the test functions fail if called when they shouldn't be.
- **`subtitle`:** `DONE`, `TODO` and `UNKNOWN` under the chosen D1 option.
- **`recentsNote` and `closingNote`:** the exact texts; `NONE` gives null; the closing note contains the label.

## Phone checklist

For the pull request's test APK. In logcat (tag "Budgie"), `startFirst` logs which screen opened and which were refused; please report those lines for the owner's phone, so the table's "Confirmed" column can be updated.

1. **The owner's phone.**
   - Main screen: the "Keep running" subtitle names the maker as in the table.
   - Open it: the intro, the numbered steps, the recents note if the maker has one, and the closing note naming the maker.
   - Tap each step: a screen with the setting opens (or app info), and back returns to Keep running.
   - Change a setting that has a status source (battery Unrestricted, or Autostart on Xiaomi), come back: the row says "Done · …" (D1 (a)) or "Done" (D1 (b)); undo it: the how-to alone.
2. **Setup assistant**, "Keep running" page: the same rows and notes, and the taps work the same.
3. **Accessibility settings and app info** from the main screen and the assistant still open (they now go through `startFirst`).
4. **A phone or emulator from another maker (`OTHER`)**, if available: one step, which opens app info; the how-to matches Android's wording there.
5. **If a Xiaomi with HyperOS is available:** the Autostart row reads Done after allowing it; "clear all" in the recent apps; the accessibility service is running again within a few seconds.
   - *(review round 1)* The hidden `AppOpsManager.checkOpNoThrow(int, int, String)` may be blocked for apps that target new SDKs. If logcat shows "Can't read Xiaomi Autostart: NoSuchMethodException" (or a similar class name), that block is the reason. The step then always shows its how-to, never a false "Done". The old code used the same call.
6. **If a Samsung is available:** step 2 opens a screen with Background usage limits; the "Keep open" note matches the recent apps menu.
7. **If a Huawei or Honor is available:** step 2 opens the battery optimization list.
8. **TalkBack:** each step row reads its number, title and subtitle in one stop. *(deep review)* TalkBack may read the "·" of a "Done · …" row as "middle dot"; note it if it does.
9. *(deep review)* **Android 15+ refusals.** A maker screen is opened by class name without an action. When that activity declares intent filters, Android 15+ may refuse such an intent: logcat shows "Refused <component>: ActivityNotFoundException" or "does not match component's intent filter". `startFirst` then moves on to the next screen and finally to the fallbacks, so app info opens. Report which screens are refused this way.

## Implementation notes

- `scripts/inherited_lines.py` uses `git blame -w -M -C`, so a line left with exactly the old text keeps its old attribution. These lines would:
  - `object BackgroundSettings {`, `enum class Status { DONE, TODO, UNKNOWN }`, `class BackgroundSettingsActivity : SettingsScreen() {`, the `onCreate` override pair (use PR 6's `buildScreen`);
  - a title or how-to alone on its line (`"Allow Autostart",`). Write `title = "Allow Autostart",` and `howTo = "...",` instead;
  - the intro or a note split into `" +` pieces as today. Write each text as one string on one line;
  - `catch (_: ActivityNotFoundException) {`, `activity.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))` and the reflective `getMethod(...)` lines.
- **Screens as `"package/class"` strings, one per line**, for example `"com.miui.securitycenter/com.miui.permcenter.autostart.AutoStartManagementActivity",`. That keeps every package and class byte-identical while the line has a new shape, so **no allowlist entry is needed**. Today each component is a `ComponentName("pkg", "cls")` call; the table must not use that shape.
- **Fallback allowlist entry**, only if some screen line still counts after this: in `scripts/inherited_allowlist.txt`, `app/src/main/kotlin/io/github/oorgalorg/budgie/KeepRunning.kt<TAB>^\s*"[a-z][\w.]*/[\w.]+",\s*$`. It matches only a line that is one screen string, nothing else. The reason: the strings are the makers' activity names, data the app needs exactly, like the prefs file name. Add a comment saying so.
- Kotlin inlines Android's `String` constants, but the pure file uses the literal action strings, so the JVM tests never touch `android.jar`.
- `KeepRunningScreens.open` builds each intent from an `OpenTarget` (tests prep: was `Candidate`): `Intent().setClassName(pkg, cls)` plus `putExtra` per extra, or `Intent(action)` with the data as a URI when data is present (*(review round 1)*: `toUri()`, which Lint's `UseKtx` prefers to `Uri.parse`). Then `addFlags(FLAG_ACTIVITY_NEW_TASK)`.
- Check each file of this PR with the script before review: `KeepRunning.kt`, `KeepRunningScreens.kt`, `SystemScreens.kt`, `KeepRunningActivity.kt`, `SettingsScreen.kt` (the new function), and the two tests.

## Implementation notes (tests prep)

**Table data: written now.** `KeepRunning.kt` already holds the enums, the data classes, `OpenTarget`, `INTRO`, `OPEN_FAILED` and the whole `TABLE`, in the new shape: named arguments (`title = "…",`, `howTo = "…",`) and one `"package/class",` screen string per line. A script check confirmed the 20 screen strings are byte-identical to the old `ComponentName` values, and only the four listed drops (`ProtectActivity` ×2, `com.oppo.safe…`, `PermissionTopActivity`) are missing. `scripts/inherited_lines.py` on a throwaway commit counts 0 inherited lines in every new file, in both tests and in `SettingsScreen.kt`, so no allowlist entry is needed. Keep the table as it is. If you reformat it, keep each text on one line with its argument name, and each screen string alone on its line. *(deep review)* An argument equal to its default (`screens`, `extras`, `fallbacks`) is left out.

**What the stubs leave (`TODO("PR 8")`):**
- `KeepRunning`: `entry`, `detect`, `candidates`, `status`, `subtitle`, `recentsNote`, `closingNote`;
- `KeepRunningScreens`: `current`, `status`, `open`;
- `SystemScreens.kt`: `Activity.startFirst`;
- `KeepRunningActivity.buildScreen` (PR 6's hook: the `onCreate` override is the base's);
- `SettingsScreen.addKeepRunningSteps` (`protected fun LinearLayout.addKeepRunningSteps()`).

Already done as callers: the manifest entry (`.KeepRunningActivity`, `exported="false"`); `MainActivity`'s row (`KeepRunningScreens.current().label`, `KeepRunningActivity::class.java`); `SetupWizardActivity`'s page (`text(KeepRunning.INTRO)`, `addKeepRunningSteps()`); `SettingsScreen`'s class KDoc. **Not done: `AccessibilityDisclosure`.** It is a PR 6 stub with `TODO("PR 6")` bodies and no start-or-toast helper yet, so nothing needed changing to compile. Whichever of PR 6 and PR 8 is implemented second makes `openSettings` and `openAppInfo` call `startFirst(listOf(intent), "<its failure text>")`, as "`startFirst` (§1.3)" says. If PR 6 lands first with a private helper, PR 8 removes it.

**What the tests pin:**
- the whole table, as text (`KeepRunningTableTest`). Names are compared sorted, because a set's order means nothing. Extras keep their order;
- the table rules listed under "Tests (JVM)". The tests also check that every name is a lowercase `[a-z0-9]+` token (otherwise `detect` could never match it), that every maker but `OTHER` has names, and the how-to period rule (several sentences end with a period, one sentence doesn't);
- `detect`: the description's cases, plus every name matched from the manufacturer and from the brand, upper-cased and joined to other tokens (`"Some Corp."`, `"<NAME>-Phone"`), separators other than spaces (`_`, `/`, `-`, a no-break space), and blank names (`" "`, `"-"`);
- `candidates`: the exact lists for Xiaomi step 1 and step 2, Huawei and Honor step 2, Samsung step 2 and `OTHER`, and the general rule for every step (order, extra keys, one action per fallback, app info last). With package `io.github.oorgalorg.budgie.test`, `package_label` stays "Budgie" and app info gets `package:io.github.oorgalorg.budgie.test`;
- `status`: each reading, the reader of another source fails the test if called, and the step's own reader is called exactly once;
- `subtitle` under D1 (a), with a middle dot (U+00B7) and one space on each side: `"Done · " + howTo`;
- the texts of `recentsNote`, `closingNote`, `INTRO` and `OPEN_FAILED`, exactly.

Not JVM-tested (phone checklist): `KeepRunningScreens`, `startFirst`, `addKeepRunningSteps`, `KeepRunningActivity`.

**The identical-line pitfall.** `git blame -w -M -C` credits any line whose text, ignoring whitespace, equals a line of the old code to the old commit, even in a new file. Lines to avoid writing as the old code had them:
- `object BackgroundSettings {`, `enum class Status { DONE, TODO, UNKNOWN }`, and the `onCreate` override pair (`override fun onCreate(savedInstanceState: Bundle?) {` with `super.onCreate(savedInstanceState)`). Use `buildScreen`;
- a bare title or how-to string as a positional argument (`"Allow Autostart",`);
- `" +` pieces of the intro or the notes. Each text goes on one line;
- `catch (_: ActivityNotFoundException) {`, `catch (_: SecurityException) {`, `activity.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))`, the reflective `"checkOpNoThrow", Int::class.javaPrimitiveType, …` line, `Process.myUid()` used as the old code did, and the `val row = settingsRow("${i + 1}. ${step.title}", "") { … }`, `val sub = row.subtitle()`, `onRefresh {` and `sub.visibility = View.VISIBLE` lines of the old `addBackgroundSteps`.

Run the script on a throwaway commit before review, as in "Implementation notes".

## Docs

- **CLAUDE.md:** the `BackgroundSettings` passage becomes `KeepRunning`. It should cover: the table (maker, names, steps, screens, fallbacks, status source, recents lock); manufacturer-first whole-word detection; `candidates`; app info always last and the battery list first only for Huawei and Honor; status `UNKNOWN` for vivo and ColorOS; `startFirst`; `KeepRunningActivity`; `addKeepRunningSteps`. The OneKeyClean background stays.
- **README** ("Keep the service running"):
  - the Samsung row gains "keep open in recent apps" and says "Never auto sleeping apps";
  - the OPPO row names OnePlus and realme as now;
  - the last paragraph also says what to do when a screen without the setting opens.
- **CHANGELOG:**
  - Samsung: the step names One UI 6.1's "Never auto sleeping apps", opens Battery when Device care's screen is missing, and a note explains "Keep open" in the recent apps;
  - OPPO, OnePlus and realme: no longer opens the permissions hub; app info opens, and the step says where auto launch is; the label names OxygenOS and realme UI;
  - vivo and ColorOS battery steps no longer show Done from Android's battery setting, which doesn't reflect the maker's own toggle;
  - a step that's done still shows what to do (if D1 (a));
  - Honor phones made by Huawei open Huawei's screens;
  - maker detection matches whole words;
  - screens from systems older than Android 11 are no longer tried;
  - the Android 14–15 wording for other phones;
  - "Can't open" also covers system screens that refuse to open.
- **PRIVACY:** unchanged (no network, no data).

## Out of scope / follow-ups

- Checking the "Questions about the table" entries on those makers' phones, and moving entries from best effort to confirmed as reports come in.
- Detecting whether the service is currently in Android's "crashed" state, to point the user here at the right moment. "On, but not running" on the main screen already does this (PR 7).
- Moving the texts to `strings.xml` (CONTRIBUTING asks for help with it).
