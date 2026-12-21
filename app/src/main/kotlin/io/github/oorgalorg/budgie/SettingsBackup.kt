package io.github.oorgalorg.budgie

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit

/**
 * Copies allowed settings into a backup file and restores that file after a reinstall
 * or a device change. API keys, the thread count, and the install thread flag stay out.
 */
object SettingsBackup {
    /** SharedPreferences name of the file that Android backup may copy. */
    const val FILE = "budgie_settings"

    /** Pref keys that backup must not copy. */
    val EXCLUDED_KEYS: Set<String> = CloudProvider.entries.map { it.keyPref }.toSet() + setOf(
        Prefs.NUM_THREADS,
        Prefs.INSTALL_THREAD_DEFAULT,
    )

    fun isExcluded(key: String): Boolean = key in EXCLUDED_KEYS

    /** Allowed settings from [all]. Skip keys in [EXCLUDED_KEYS] and skip null values. */
    fun allowedEntries(all: Map<String, *>): Map<String, Any> {
        val out = linkedMapOf<String, Any>()
        for ((key, value) in all) {
            if (value != null && !isExcluded(key)) out[key] = value
        }
        return out
    }

    /**
     * Merge [backup] into [live]. Keep live API keys and the live thread count.
     * Ignore excluded keys that a backup still holds. If the thread count is missing,
     * store this phone's first-install thread count.
     */
    fun restoredSettings(
        backup: Map<String, *>,
        live: Map<String, *>,
        cores: Int = Runtime.getRuntime().availableProcessors(),
    ): Map<String, Any> {
        val out = linkedMapOf<String, Any>()
        for ((key, value) in live) {
            if (value != null && isExcluded(key)) out[key] = value
        }
        out.putAll(allowedEntries(backup))
        if (Prefs.NUM_THREADS !in out) {
            out[Prefs.NUM_THREADS] = LocalTranscriber.defaultThreadsForInstall(cores)
            out[Prefs.INSTALL_THREAD_DEFAULT] = true
        }
        return out
    }

    /** Write the current allowed settings to [FILE]. Call this before a full backup. */
    fun prepare(ctx: Context) {
        writeAll(backupPrefs(ctx), allowedEntries(Prefs.of(ctx).all))
    }

    /**
     * Apply a restored backup file when it holds settings.
     * Keep API keys and a thread count that this install already stored.
     */
    fun applyRestore(ctx: Context, cores: Int = Runtime.getRuntime().availableProcessors()) {
        val backup = backupPrefs(ctx)
        if (allowedEntries(backup.all).isEmpty()) return
        writeAll(Prefs.of(ctx), restoredSettings(backup.all, Prefs.of(ctx).all, cores))
    }

    /**
     * Apply a restored backup when live prefs are still empty.
     * Use this at process start if restore finished before the app launched.
     */
    fun applyRestoredIfLiveEmpty(ctx: Context, cores: Int = Runtime.getRuntime().availableProcessors()) {
        if (Prefs.of(ctx).all.isNotEmpty()) return
        applyRestore(ctx, cores)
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
