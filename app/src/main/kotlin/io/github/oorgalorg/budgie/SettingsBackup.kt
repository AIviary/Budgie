package io.github.oorgalorg.budgie

import android.app.backup.BackupManager
import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject

/**
 * Key-value backup of the allowed settings, for a reinstall or a new phone.
 *
 * Key-value backup, not Auto Backup: Android postpones Auto Backup while an app counts as in the
 * foreground, and the system keeps an enabled accessibility service bound, so Auto Backup would
 * almost never run (and if allowed in the foreground, it stops the app to run). Key-value backup
 * runs [SettingsBackupAgent] in the live process.
 *
 * API keys are never backed up. `setup_done` and the accessibility consent are not backed up
 * either, so a new phone goes through the setup assistant and the disclosure again (the assistant
 * starts from the restored choices). The thread count, its default flag and the CPU cluster are
 * backed up but restored only on the same phone (same [Build.MODEL] and core count).
 */
object SettingsBackup {
    /** The one key-value entity the agent writes. */
    const val ENTITY_KEY = "settings"
    private const val FORMAT = 1
    private const val TAG = "Budgie"

    /** Never leaves the phone: the prefs declared [BackupRule.NEVER] (API keys, setup and consent flags, the prompts folder). */
    val NOT_BACKED_UP: Set<String> = keysWith(BackupRule.NEVER)

    /** Backed up, restored only when [samePhone] holds: the prefs declared [BackupRule.SAME_PHONE]. */
    val PHONE_SPECIFIC: Set<String> = keysWith(BackupRule.SAME_PHONE)

    private fun keysWith(rule: BackupRule): Set<String> =
        Prefs.declared.filter { it.backup == rule }.mapTo(LinkedHashSet()) { it.key }

    class Backup(val model: String, val cores: Int, val entries: Map<String, Any>)

    /** True when a change to [key] should schedule a backup (null: the settings were cleared). */
    fun affectsBackup(key: String?): Boolean = key == null || key !in NOT_BACKED_UP

    /** The settings from [live] that a backup holds. */
    fun backupEntries(live: Map<String, *>): Map<String, Any> {
        val out = sortedMapOf<String, Any>()
        for ((key, value) in live) {
            if (value != null && key !in NOT_BACKED_UP) out[key] = value
        }
        return out
    }

    /** The backup payload: the allowed settings with their types, plus this phone's model and cores. */
    fun encode(live: Map<String, *>, model: String, cores: Int): ByteArray {
        val prefs = JSONObject()
        for ((key, value) in backupEntries(live)) {
            val typed = when (value) {
                is Boolean -> JSONArray().put("b").put(value)
                is Int -> JSONArray().put("i").put(value)
                is Long -> JSONArray().put("l").put(value)
                is Float -> JSONArray().put("f").put(value.toDouble())
                is String -> JSONArray().put("s").put(value)
                is Set<*> -> JSONArray().put("ss").put(JSONArray(value.filterIsInstance<String>().sorted()))
                else -> continue
            }
            prefs.put(key, typed)
        }
        return JSONObject()
            .put("format", FORMAT)
            .put("model", model)
            .put("cores", cores)
            .put("prefs", prefs)
            .toString()
            .toByteArray(Charsets.UTF_8)
    }

    /** Reads a payload from [encode]; null if it is not one. Entries of an unknown type are skipped. */
    fun decode(bytes: ByteArray): Backup? = try {
        val root = JSONObject(String(bytes, Charsets.UTF_8))
        if (root.getInt("format") != FORMAT) null else {
            val prefs = root.getJSONObject("prefs")
            val entries = linkedMapOf<String, Any>()
            for (key in prefs.keys()) {
                val typed = prefs.getJSONArray(key)
                val value: Any = when (typed.getString(0)) {
                    "b" -> typed.getBoolean(1)
                    "i" -> typed.getInt(1)
                    "l" -> typed.getLong(1)
                    "f" -> typed.getDouble(1).toFloat()
                    "s" -> typed.getString(1)
                    "ss" -> typed.getJSONArray(1).let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }
                    else -> continue
                }
                entries[key] = value
            }
            Backup(root.getString("model"), root.getInt("cores"), entries)
        }
    } catch (e: Exception) {
        Log.w(TAG, "Settings backup could not be read: ${e.javaClass.simpleName}")
        null
    }

    fun samePhone(backup: Backup, model: String, cores: Int): Boolean =
        backup.model.isNotEmpty() && backup.model == model && backup.cores == cores

    /** What a restore writes: values to put, and keys to remove. */
    class Restore(val put: Map<String, Any>, val remove: Set<String>)

    /**
     * The changes that restore [backup] on this phone. Settings this install has and the backup
     * lacks stay. Keys in [NOT_BACKED_UP] are never written, even if a payload holds them. On the
     * same phone the [PHONE_SPECIFIC] keys become what the backup had (a key it lacked is removed,
     * so its default applies as it did there), with the thread count capped to [cores]; on another
     * phone this install keeps its own. A value whose type differs from its pref's declaration
     * (a damaged or foreign payload) is skipped and this install keeps its own: a typed read of it
     * would throw at every start.
     */
    fun restore(backup: Backup, model: String, cores: Int): Restore {
        val put = linkedMapOf<String, Any>()
        val remove = linkedSetOf<String>()
        for ((key, value) in backup.entries) {
            if (key !in NOT_BACKED_UP && key !in PHONE_SPECIFIC && Prefs.fitsDeclaredType(key, value)) put[key] = value
        }
        if (samePhone(backup, model, cores)) {
            for (key in PHONE_SPECIFIC) {
                val value = backup.entries[key]
                when {
                    value == null -> remove += key
                    !Prefs.fitsDeclaredType(key, value) -> Unit
                    key == Prefs.NUM_THREADS.key && value is Int -> put[key] = value.coerceIn(1, cores.coerceAtLeast(1))
                    else -> put[key] = value
                }
            }
        }
        return Restore(put, remove)
    }

    /** Applies a restored payload to the live settings, then upgrades them. Commits: Android may end the process after a restore. */
    fun applyRestore(prefs: SharedPreferences, bytes: ByteArray, model: String, cores: Int) {
        val backup = decode(bytes) ?: return
        val changes = restore(backup, model, cores)
        prefs.edit(commit = true) {
            changes.remove.forEach { remove(it) }
            for ((key, value) in changes.put) {
                when (value) {
                    is Boolean -> putBoolean(key, value)
                    is Int -> putInt(key, value)
                    is Long -> putLong(key, value)
                    is Float -> putFloat(key, value)
                    is String -> putString(key, value)
                    is Set<*> -> putStringSet(key, value.filterIsInstance<String>().toSet())
                }
            }
        }
        // The upgrades ran at process start, before this: a backup of an older version needs them now.
        Prefs.upgrade(prefs)
    }

    fun deviceModel(): String = Build.MODEL.orEmpty()

    fun coreCount(): Int = Runtime.getRuntime().availableProcessors()

    private const val REQUEST_DELAY_MS = 5_000L
    private val handler by lazy { Handler(Looper.getMainLooper()) }
    private var pending = false

    /**
     * Tells Android that the settings changed, at most once per [REQUEST_DELAY_MS]. Main thread only
     * (SharedPreferences listeners run there). Android runs the backup later; the agent skips the
     * upload when nothing changed since the last one.
     */
    fun requestBackup(ctx: Context) {
        if (pending) return
        pending = true
        val app = ctx.applicationContext
        handler.postDelayed({
            pending = false
            try {
                BackupManager(app).dataChanged()
            } catch (e: Exception) {
                Log.w(TAG, "Backup request failed: ${e.javaClass.simpleName}")
            }
        }, REQUEST_DELAY_MS)
    }
}
