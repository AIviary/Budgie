package io.github.oorgalorg.budgie

import android.util.Log
import java.io.File

/**
 * Sets the CPU mask of one thread. Native code calls `sched_setaffinity`.
 * A failed library load leaves [available] false, and the pin then stays off.
 */
internal object CpuAffinity {
    private const val TAG = "CpuAffinity"

    val available: Boolean = try {
        System.loadLibrary("budgie-cpu")
        true
    } catch (e: UnsatisfiedLinkError) {
        Log.w(TAG, "CPU affinity library did not load", e)
        false
    }

    fun set(tid: Int, cpus: IntArray): Boolean =
        available && cpus.isNotEmpty() && nativeSetAffinity(tid, cpus)

    /** Thread ids and names under `/proc/self/task`. */
    fun threads(): List<Pair<Int, String>> {
        val dir = File("/proc/self/task")
        return dir.list()?.mapNotNull { name ->
            val tid = name.toIntOrNull() ?: return@mapNotNull null
            val comm = runCatching { File(dir, "$name/comm").readText().trim() }.getOrDefault("")
            tid to comm
        }.orEmpty()
    }

    @JvmStatic external fun nativeSetAffinity(tid: Int, cpus: IntArray): Boolean
}
