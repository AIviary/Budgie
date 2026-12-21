package io.github.oorgalorg.budgie

import android.content.SharedPreferences
import android.content.SharedPreferences.OnSharedPreferenceChangeListener

/**
 * SharedPreferences in memory for JVM tests, strict where Android is: `FakePrefs("key" to value)`
 * or `FakePrefs(Prefs.HAPTICS to false)`. A key is a String or a [Pref] declaration.
 *
 * - A getter on a stored value of another type throws [ClassCastException], as Android's does, so a
 *   type mistake shows in a test instead of silently giving the default.
 * - `putString`/`putStringSet` with null remove the key.
 * - Listeners run after `apply`/`commit`, once per key whose value changed; `clear()` sends null.
 * - [getAll] is a copy.
 */
class FakePrefs(vararg values: Pair<Any, Any>) : SharedPreferences {
    private val stored = LinkedHashMap<String, Any>()
    private val listeners = LinkedHashSet<OnSharedPreferenceChangeListener>()

    init {
        for ((key, value) in values) stored[keyName(key)] = storable(value)
    }

    override fun getAll(): MutableMap<String, *> = HashMap(stored)
    override fun getString(key: String, defValue: String?): String? = lookUp(key, defValue)
    override fun getStringSet(key: String, defValues: MutableSet<String>?): MutableSet<String>? = lookUp(key, defValues)
    override fun getInt(key: String, defValue: Int): Int = lookUp(key, defValue)
    override fun getLong(key: String, defValue: Long): Long = lookUp(key, defValue)
    override fun getFloat(key: String, defValue: Float): Float = lookUp(key, defValue)
    override fun getBoolean(key: String, defValue: Boolean): Boolean = lookUp(key, defValue)
    override fun contains(key: String): Boolean = stored.containsKey(key)
    override fun edit(): SharedPreferences.Editor = PendingEdit()

    override fun registerOnSharedPreferenceChangeListener(listener: OnSharedPreferenceChangeListener) {
        listeners.add(listener)
    }

    override fun unregisterOnSharedPreferenceChangeListener(listener: OnSharedPreferenceChangeListener) {
        listeners.remove(listener)
    }

    /** The stored value cast to the getter's type: a value of another type throws, as on Android. */
    private inline fun <reified T> lookUp(key: String, fallback: T): T {
        val found = stored[key] ?: return fallback
        return found as T
    }

    private inner class PendingEdit : SharedPreferences.Editor {
        /** Last write per key wins; null means "remove". */
        private val writes = LinkedHashMap<String, Any?>()
        private var clearFirst = false

        override fun putString(key: String, value: String?) = record(key, value)
        override fun putStringSet(key: String, values: MutableSet<String>?) = record(key, values?.toMutableSet())
        override fun putInt(key: String, value: Int) = record(key, value)
        override fun putLong(key: String, value: Long) = record(key, value)
        override fun putFloat(key: String, value: Float) = record(key, value)
        override fun putBoolean(key: String, value: Boolean) = record(key, value)
        override fun remove(key: String) = record(key, null)
        override fun clear(): SharedPreferences.Editor = also { clearFirst = true }
        override fun commit(): Boolean = true.also { store() }
        override fun apply() = store()

        private fun record(key: String, value: Any?): SharedPreferences.Editor = also { writes[key] = value }

        private fun store() {
            val changed = mutableListOf<String?>()
            if (clearFirst) {
                stored.clear()
                changed.add(null)
            }
            for ((key, value) in writes) {
                if (value == null) {
                    if (stored.remove(key) != null) changed.add(key)
                } else if (stored[key] != value) {
                    stored[key] = value
                    changed.add(key)
                }
            }
            writes.clear()
            clearFirst = false
            val toCall = listeners.toList()
            for (key in changed) toCall.forEach { it.onSharedPreferenceChanged(this@FakePrefs, key) }
        }
    }

    private companion object Keys {
        fun keyName(key: Any): String = when (key) {
            is String -> key
            is Pref<*> -> key.key
            else -> throw IllegalArgumentException("A FakePrefs key is a String or a Pref, not ${key.javaClass.simpleName}")
        }

        /** Only what SharedPreferences can hold. */
        fun storable(value: Any): Any = when (value) {
            is Boolean, is Int, is Long, is Float, is String -> value
            is Set<*> -> value.map { it as String }.toMutableSet()
            else -> throw IllegalArgumentException("SharedPreferences can't hold a ${value.javaClass.simpleName}")
        }
    }
}
