package io.github.oorgalorg.budgie

import android.content.SharedPreferences
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** The test double behaves like Android's SharedPreferences wherever a test could tell. */
class FakePrefsTest {

    private class Recorder : SharedPreferences.OnSharedPreferenceChangeListener {
        val keys = mutableListOf<String?>()
        var from: SharedPreferences? = null
        override fun onSharedPreferenceChanged(prefs: SharedPreferences?, key: String?) {
            from = prefs
            keys += key
        }
    }

    @Test fun `keys are strings or declarations`() {
        val prefs = FakePrefs("vocabulary" to "Budgie", Prefs.HAPTICS to false)
        assertEquals("Budgie", prefs.getString("vocabulary", null))
        assertFalse(prefs.getBoolean("haptics", true))
        assertEquals(setOf("vocabulary", "haptics"), prefs.all.keys)
    }

    @Test fun `a value of another type throws instead of giving the default`() {
        val prefs = FakePrefs("num_threads" to "4", "haptics" to 1, "button_y_portrait" to 0.5f, "language" to true)
        assertThrows(ClassCastException::class.java) { prefs.getInt("num_threads", 2) }
        assertThrows(ClassCastException::class.java) { prefs.getBoolean("haptics", true) }
        assertThrows(ClassCastException::class.java) { prefs.getLong("haptics", 0L) }
        assertThrows(ClassCastException::class.java) { prefs.getString("button_y_portrait", null) }
        assertThrows(ClassCastException::class.java) { prefs.getFloat("language", 0f) }
        assertThrows(ClassCastException::class.java) { prefs.getStringSet("language", null) }
    }

    @Test fun `absent keys give the default and stored values read back with their getter`() {
        val prefs = FakePrefs(
            "b" to true, "i" to 7, "l" to 8L, "f" to 0.25f, "s" to "text", "ss" to setOf("x", "y"),
        )
        assertTrue(prefs.getBoolean("b", false))
        assertEquals(7, prefs.getInt("i", 0))
        assertEquals(8L, prefs.getLong("l", 0L))
        assertEquals(0.25f, prefs.getFloat("f", 0f))
        assertEquals("text", prefs.getString("s", null))
        assertEquals(setOf("x", "y"), prefs.getStringSet("ss", null))

        assertEquals("fallback", prefs.getString("missing", "fallback"))
        assertNull(prefs.getString("missing", null))
        assertEquals(3, prefs.getInt("missing", 3))
        assertFalse(prefs.contains("missing"))
        assertTrue(prefs.contains("ss"))
    }

    @Test fun `getStringSet returns the stored set, not the default`() {
        val prefs = FakePrefs()
        prefs.edit().putStringSet("tags", mutableSetOf("a", "b")).apply()
        assertEquals(setOf("a", "b"), prefs.getStringSet("tags", mutableSetOf("default")))
        assertEquals(mutableSetOf("default"), prefs.getStringSet("other", mutableSetOf("default")))
    }

    @Test fun `putting a null string or set removes the key`() {
        val prefs = FakePrefs("s" to "text", "ss" to setOf("x"))
        prefs.edit().putString("s", null).putStringSet("ss", null).commit()
        assertFalse(prefs.contains("s"))
        assertFalse(prefs.contains("ss"))
        assertTrue(prefs.all.isEmpty())
    }

    @Test fun `nothing is written before apply or commit`() {
        val prefs = FakePrefs()
        val editor = prefs.edit().putInt("num_threads", 2)
        assertFalse(prefs.contains("num_threads"))
        assertTrue(editor.commit())
        assertEquals(2, prefs.getInt("num_threads", 0))
    }

    @Test fun `the last write of a key in one edit wins`() {
        val prefs = FakePrefs("a" to "old")
        prefs.edit().remove("a").putString("a", "new").putInt("b", 1).remove("b").apply()
        assertEquals("new", prefs.getString("a", null))
        assertFalse(prefs.contains("b"))
    }

    @Test fun `clear applies before the puts of the same edit`() {
        val prefs = FakePrefs("a" to 1, "b" to 2)
        prefs.edit().putInt("c", 3).clear().apply()
        assertEquals(mapOf("c" to 3), prefs.all)
    }

    @Test fun `listeners hear each changed key once, after the write`() {
        val prefs = FakePrefs("same" to 5, "gone" to "x")
        val recorder = Recorder()
        var seenDuringCall: Int? = null
        prefs.registerOnSharedPreferenceChangeListener(recorder)
        prefs.registerOnSharedPreferenceChangeListener { p, key ->
            if (key == "num_threads") seenDuringCall = p.getInt("num_threads", 0)
        }
        prefs.edit()
            .putInt("num_threads", 6)
            .putInt("same", 5) // the stored value: no call
            .remove("absent") // nothing to remove: no call
            .remove("gone")
            .putString("cpu_cluster", "1")
            .apply()
        assertEquals(setOf("num_threads", "gone", "cpu_cluster"), recorder.keys.toSet())
        assertEquals(3, recorder.keys.size)
        assertSame(prefs, recorder.from)
        assertEquals(6, seenDuringCall)
    }

    @Test fun `an edit that changes nothing calls no listener`() {
        val prefs = FakePrefs("haptics" to true)
        val recorder = Recorder()
        prefs.registerOnSharedPreferenceChangeListener(recorder)
        prefs.edit().putBoolean("haptics", true).commit()
        prefs.edit().remove("absent").apply()
        assertTrue(recorder.keys.isEmpty())
    }

    @Test fun `clear calls listeners with null`() {
        val prefs = FakePrefs("a" to 1)
        val recorder = Recorder()
        prefs.registerOnSharedPreferenceChangeListener(recorder)
        prefs.edit().clear().apply()
        assertEquals(listOf<String?>(null), recorder.keys)
        assertTrue(prefs.all.isEmpty())
    }

    @Test fun `an unregistered listener is not called`() {
        val prefs = FakePrefs()
        val recorder = Recorder()
        prefs.registerOnSharedPreferenceChangeListener(recorder)
        prefs.unregisterOnSharedPreferenceChangeListener(recorder)
        prefs.edit().putBoolean("haptics", false).apply()
        assertTrue(recorder.keys.isEmpty())
    }

    @Test fun `getAll is a copy`() {
        val prefs = FakePrefs("a" to 1)
        val snapshot = prefs.all
        prefs.edit().putInt("b", 2).apply()
        assertEquals(setOf("a"), snapshot.keys)
        @Suppress("UNCHECKED_CAST")
        (snapshot as MutableMap<String, Any?>).clear()
        assertEquals(setOf("a", "b"), prefs.all.keys)
    }

    @Test fun `only values SharedPreferences can hold are accepted`() {
        assertThrows(IllegalArgumentException::class.java) { FakePrefs("d" to 1.5) }
        assertThrows(IllegalArgumentException::class.java) { FakePrefs(42 to "key is not a string") }
    }
}
