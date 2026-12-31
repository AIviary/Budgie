package io.github.oorgalorg.budgie

import android.content.Context
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.edit
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject

/**
 * Daily GitHub Releases check for the Updates row. Pure rules live here so JVM tests can
 * cover version compare, the cache, stable versus pre-release, and a failed check.
 */
internal object UpdateCheck {
    const val DAY_MS = 24L * 60 * 60 * 1000
    const val RELEASES_API = "https://api.github.com/repos/AIviary/Budgie/releases?per_page=100"
    const val RELEASES_PAGE = "https://github.com/AIviary/Budgie/releases"
    val QUIET_SUBTITLE: UiText = UiText(R.string.opens_the_github_release_page)

    private val VERSION_CODE = Regex("""(?i)versionCode\s*[:=]?\s*(\d+)""")
    private val CI_SUFFIX = Regex("""-[0-9a-fA-F]{7}$""")

    data class Installed(val versionCode: Int, val versionName: String)

    data class Release(
        val versionName: String,
        val versionCode: Int?,
        val prerelease: Boolean,
        val url: String,
    )

    /** A request is under way. Main thread only; process-wide, so a rotation doesn't send a second one. */
    var running = false

    /**
     * True when no check is stored, or the last one is at least a day old or lies in the future
     * (the clock was set back).
     */
    fun needsCheck(lastCheckMs: Long?, nowMs: Long): Boolean =
        lastCheckMs == null || nowMs < lastCheckMs || nowMs - lastCheckMs >= DAY_MS

    fun lastCheckMs(prefs: SharedPreferences): Long? =
        prefs[Prefs.UPDATE_CHECK_AT]?.toLongOrNull()

    fun cachedReleases(prefs: SharedPreferences): List<Release>? =
        prefs[Prefs.UPDATE_CHECK_CACHE]?.let(::parseCache)

    /**
     * The newest allowed release that is newer than [installed], or null.
     * [includeBeta] off keeps GitHub pre-releases out.
     */
    fun offer(releases: List<Release>, installed: Installed, includeBeta: Boolean): Release? =
        releases.filter { (includeBeta || !it.prerelease) && isNewer(it, installed) }
            .maxWithOrNull(::compareReleases)

    /** [offer] from the releases the last check stored. */
    fun currentOffer(prefs: SharedPreferences, installed: Installed): Release? =
        cachedReleases(prefs)?.let { offer(it, installed, prefs[Prefs.INCLUDE_BETA_RELEASES]) }

    fun installed(context: Context): Installed {
        val info = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            context.packageManager.getPackageInfo(context.packageName, PackageManager.PackageInfoFlags.of(0))
        } else {
            @Suppress("DEPRECATION")
            context.packageManager.getPackageInfo(context.packageName, 0)
        }
        return Installed(info.longVersionCode.toInt(), info.versionName.orEmpty())
    }

    fun isNewer(release: Release, installed: Installed): Boolean {
        val code = release.versionCode
        return if (code != null) code > installed.versionCode
        else compareNames(release.versionName, installed.versionName) > 0
    }

    fun rowSubtitle(offer: Release?): UiText =
        if (offer == null) QUIET_SUBTITLE else UiText(R.string.update_available, offer.versionName)

    fun openUrl(offer: Release?): String = offer?.url ?: RELEASES_PAGE

    /** GitHub's releases JSON, or null when the body is not a release list. */
    fun parseReleases(json: String): List<Release>? {
        val array = try {
            JSONArray(json)
        } catch (_: Exception) {
            return null
        }
        val out = ArrayList<Release>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            if (obj.optBoolean("draft")) continue
            parseRelease(obj)?.let(out::add)
        }
        return out
    }

    fun encodeCache(releases: List<Release>): String {
        val array = JSONArray()
        for (release in releases) {
            array.put(JSONObject().apply {
                put("name", release.versionName)
                put("pre", release.prerelease)
                put("url", release.url)
                release.versionCode?.let { put("code", it) }
            })
        }
        return array.toString()
    }

    fun parseCache(json: String): List<Release>? {
        val array = try {
            JSONArray(json)
        } catch (_: Exception) {
            return null
        }
        val out = ArrayList<Release>(array.length())
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            val name = obj.stringOrNull("name") ?: continue
            val url = obj.stringOrNull("url")?.takeIf(::isReleaseUrl) ?: continue
            val code = obj.opt("code") as? Int
            out += Release(name, code, obj.optBoolean("pre"), url)
        }
        return out
    }

    /**
     * Writes the check time and, of [releases], only what [offer] can pick for [installed]: the
     * newest stable and the newest of all. The screens parse the stored list at every refresh.
     */
    fun storeSuccess(prefs: SharedPreferences, releases: List<Release>, installed: Installed, nowMs: Long) {
        val kept = listOfNotNull(offer(releases, installed, false), offer(releases, installed, true)).distinct()
        prefs.edit {
            put(Prefs.UPDATE_CHECK_CACHE, encodeCache(kept))
            put(Prefs.UPDATE_CHECK_AT, nowMs.toString())
        }
    }

    /**
     * A failed check stamps the time so the next open does not fetch again the same day, and
     * leaves the stored list as it is. The row stays quiet when there is no stored list.
     */
    fun storeFailure(prefs: SharedPreferences, nowMs: Long) {
        prefs.edit { put(Prefs.UPDATE_CHECK_AT, nowMs.toString()) }
    }

    fun fetch(client: OkHttpClient = Http.client, callback: (List<Release>?) -> Unit) {
        val request = buildRequestOrNull {
            url(RELEASES_API)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "Budgie")
                .get()
        }
        if (request == null) {
            callback(null)
            return
        }
        client.enqueueRead(
            request, handle = null, unreadable = null,
            failed = { null },
            read = { code, body -> if (code == 200) parseReleases(body) else null },
            deliver = callback,
        )
    }

    internal fun compareNames(left: String, right: String): Int {
        val a = parseName(left) ?: return 0
        val b = parseName(right) ?: return 0
        val n = maxOf(a.nums.size, b.nums.size)
        for (i in 0 until n) {
            val d = (a.nums.getOrElse(i) { 0 }).compareTo(b.nums.getOrElse(i) { 0 })
            if (d != 0) return d
        }
        return comparePre(a.pre, b.pre)
    }

    private fun compareReleases(left: Release, right: Release): Int {
        val lc = left.versionCode
        val rc = right.versionCode
        if (lc != null && rc != null && lc != rc) return lc.compareTo(rc)
        return compareNames(left.versionName, right.versionName)
    }

    private fun parseRelease(obj: JSONObject): Release? {
        val tag = obj.stringOrNull("tag_name")?.trim().orEmpty()
        val url = obj.stringOrNull("html_url")?.takeIf(::isReleaseUrl) ?: return null
        val name = versionNameOf(tag) ?: return null
        val body = obj.stringOrNull("body").orEmpty()
        val code = VERSION_CODE.find(body)?.groupValues?.get(1)?.toIntOrNull()
        return Release(name, code, obj.optBoolean("prerelease"), url)
    }

    private fun versionNameOf(tag: String): String? {
        val name = tag.removePrefix("v").removePrefix("V").trim()
        return name.takeIf { parseName(it) != null }
    }

    private data class ParsedName(val nums: List<Int>, val pre: List<String>)

    private fun parseName(raw: String): ParsedName? {
        val stripped = CI_SUFFIX.replace(raw.trim().removePrefix("v").removePrefix("V"), "")
        if (stripped.isEmpty()) return null
        val dash = stripped.indexOf('-')
        val core = if (dash < 0) stripped else stripped.substring(0, dash)
        val pre = if (dash < 0) emptyList() else stripped.substring(dash + 1).split('.')
        val nums = core.split('.').map { it.toIntOrNull() ?: return null }
        if (nums.isEmpty() || pre.any { it.isEmpty() }) return null
        return ParsedName(nums, pre)
    }

    /** A release with no pre-release label is newer than the same numbers with one. */
    private fun comparePre(left: List<String>, right: List<String>): Int {
        if (left.isEmpty() && right.isEmpty()) return 0
        if (left.isEmpty()) return 1
        if (right.isEmpty()) return -1
        val n = maxOf(left.size, right.size)
        for (i in 0 until n) {
            val a = left.getOrNull(i) ?: return -1
            val b = right.getOrNull(i) ?: return 1
            val an = a.toIntOrNull()
            val bn = b.toIntOrNull()
            val d = when {
                an != null && bn != null -> an.compareTo(bn)
                an != null -> -1
                bn != null -> 1
                else -> a.compareTo(b)
            }
            if (d != 0) return d
        }
        return 0
    }

    private fun isReleaseUrl(url: String): Boolean =
        url.startsWith("https://github.com/")
}
