package io.github.oorgalorg.budgie

import android.content.Context
import android.content.SharedPreferences
import android.os.Build
import androidx.core.content.edit

/**
 * Copies allowed settings into a backup file and restores that file after a reinstall
 * or a device change. API keys stay out. Restore copies the thread count only when
 * the device model and the core count both match the phone that made the backup.
 */
object SettingsBackup {
    /** SharedPreferences name of the file that Android backup may copy. */
    const val FILE = "budgie_settings"

    /** Device model of the phone that wrote the backup. Restore does not copy this key. */
    const val BACKUP_DEVICE_MODEL = "backup_device_model"
    /** Core count of the phone that wrote the backup. Restore does not copy this key. */
    const val BACKUP_CORE_COUNT = "backup_core_count"

    /** Pref keys that backup must not copy. */
    val EXCLUDED_KEYS: Set<String> = CloudProvider.entries.map { it.keyPref }.toSet()

    /** Keys that stay in the backup file and never return to live settings. */
    val BACKUP_ONLY_KEYS: Set<String> = setOf(BACKUP_DEVICE_MODEL, BACKUP_CORE_COUNT)

    fun isExcluded(key: String): Boolean = key in EXCLUDED_KEYS

    fun isBackupOnly(key: String): Boolean = key in BACKUP_ONLY_KEYS

    /** Allowed settings from [all]. Skip API keys, backup-only keys, and null values. */
    fun allowedEntries(all: Map<String, *>): Map<String, Any> {
        val out = linkedMapOf<String, Any>()
        for ((key, value) in all) {
            if (value != null && !isExcluded(key) && !isBackupOnly(key)) out[key] = value
        }
        return out
    }

    /**
     * Build the backup map. Include the thread count and the source phone model and cores.
     * Skip API keys.
     */
    fun backupEntries(
        live: Map<String, *>,
        model: String,
        cores: Int,
    ): Map<String, Any> {
        val out = allowedEntries(live).toMutableMap()
        out[BACKUP_DEVICE_MODEL] = model
        out[BACKUP_CORE_COUNT] = cores
        return out
    }

    /** True when the backup phone model and core count both match this phone. */
    fun samePhone(backup: Map<String, *>, model: String, cores: Int): Boolean {
        val backupModel = backup[BACKUP_DEVICE_MODEL] as? String ?: return false
        val backupCores = backup[BACKUP_CORE_COUNT] as? Int ?: return false
        return backupModel == model && backupCores == cores
    }

    /**
     * Merge [backup] into [live]. Keep live API keys.
     * Restore the thread count only when [samePhone] is true. Cap that count to [cores].
     * If either check fails, keep this phone's own thread count.
     */
    fun restoredSettings(
        backup: Map<String, *>,
        live: Map<String, *>,
        cores: Int = Runtime.getRuntime().availableProcessors(),
        model: String = Build.MODEL.orEmpty(),
    ): Map<String, Any> {
        val out = linkedMapOf<String, Any>()
        for ((key, value) in live) {
            if (value != null && isExcluded(key)) out[key] = value
        }
        for ((key, value) in allowedEntries(backup)) {
            if (key != Prefs.NUM_THREADS && key != Prefs.INSTALL_THREAD_DEFAULT) out[key] = value
        }
        val liveThreads = live[Prefs.NUM_THREADS] as? Int
        if (liveThreads != null) {
            out[Prefs.NUM_THREADS] = liveThreads
            (live[Prefs.INSTALL_THREAD_DEFAULT] as? Boolean)?.let { out[Prefs.INSTALL_THREAD_DEFAULT] = it }
        } else if (samePhone(backup, model, cores)) {
            val backedUp = backup[Prefs.NUM_THREADS] as? Int
            if (backedUp != null) {
                out[Prefs.NUM_THREADS] = backedUp.coerceIn(1, cores.coerceAtLeast(1))
                (backup[Prefs.INSTALL_THREAD_DEFAULT] as? Boolean)?.let {
                    out[Prefs.INSTALL_THREAD_DEFAULT] = it
                }
            } else {
                putPhoneThreadDefault(out, cores)
            }
        } else {
            putPhoneThreadDefault(out, cores)
        }
        return out
    }

    /** Write the current allowed settings to [FILE]. Call this before a full backup. */
    fun prepare(
        ctx: Context,
        model: String = Build.MODEL.orEmpty(),
        cores: Int = Runtime.getRuntime().availableProcessors(),
    ) {
        writeAll(backupPrefs(ctx), backupEntries(Prefs.of(ctx).all, model, cores))
    }

    /**
     * Apply a restored backup file when it holds settings.
     * Keep API keys that this install already stored.
     */
    fun applyRestore(
        ctx: Context,
        cores: Int = Runtime.getRuntime().availableProcessors(),
        model: String = Build.MODEL.orEmpty(),
    ) {
        val backup = backupPrefs(ctx)
        if (allowedEntries(backup.all).isEmpty()) return
        writeAll(Prefs.of(ctx), restoredSettings(backup.all, Prefs.of(ctx).all, cores, model))
    }

    /**
     * Apply a restored backup when live prefs are still empty.
     * Use this at process start if restore finished before the app launched.
     */
    fun applyRestoredIfLiveEmpty(
        ctx: Context,
        cores: Int = Runtime.getRuntime().availableProcessors(),
        model: String = Build.MODEL.orEmpty(),
    ) {
        if (Prefs.of(ctx).all.isNotEmpty()) return
        applyRestore(ctx, cores, model)
    }

    private fun putPhoneThreadDefault(out: MutableMap<String, Any>, cores: Int) {
        out[Prefs.NUM_THREADS] = LocalTranscriber.defaultThreadsForInstall(cores)
        out[Prefs.INSTALL_THREAD_DEFAULT] = true
    }

    private fun backupPrefs(ctx: Context): SharedPreferences =
        ctx.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun writeAll(prefs: SharedPreferences, values: Map<String, Any>) {
        prefs.edit(commit = true) {
            clear()
            for ((key, value) in values) putValue(this, key, value)
        }
    }

    private fun putValue(editor: SharedPreferences.Editor, key: String, value: Any) {
        when (value) {
            is Boolean -> editor.putBoolean(key, value)
            is Int -> editor.putInt(key, value)
            is Long -> editor.putLong(key, value)
            is Float -> editor.putFloat(key, value)
            is String -> editor.putString(key, value)
            is Set<*> -> editor.putStringSet(key, value.filterIsInstance<String>().toSet())
        }
    }
}
