package io.github.oorgalorg.budgie

import android.os.Process
import android.util.Log

/**
 * Pins local transcription threads to one CPU cluster.
 * The recorder, the live VAD thread and the rest of the process stay unpinned.
 */
internal object CpuPin {
    private const val TAG = "CpuPin"
    const val MODEL_THREAD = "Budgie:model"

    private val lock = Any()
    private val pinned = mutableSetOf<Int>()
    private var threadsBeforeLoad: Set<Int>? = null

    /** Pin the model thread before the recognizer starts, so native workers can inherit the mask. */
    fun prepareLoad(choice: String) {
        synchronized(lock) {
            threadsBeforeLoad = CpuAffinity.threads().map { it.first }.toSet()
            applyLocked(choice)
        }
    }

    /** Pin native worker threads that appeared while the model loaded. */
    fun afterLoad(choice: String) {
        synchronized(lock) { applyLocked(choice) }
    }

    /**
     * Re-read the allowed CPU list before a decode. If the cluster and that list share no core,
     * clear the pin and use Automatic for this decode.
     */
    fun beforeDecode(choice: String) {
        synchronized(lock) { applyLocked(choice) }
    }

    /** Restore the process CPU list on every thread that this object pinned. */
    fun clear() {
        synchronized(lock) { clearLocked() }
    }

    /**
     * True for the model thread and for new threads that are not named Budgie workers.
     * [threadsBeforeLoad] holds ids that already ran before the model load.
     */
    fun shouldPin(tid: Int, name: String, currentTid: Int, beforeLoad: Set<Int>?, alreadyPinned: Set<Int>): Boolean {
        if (tid == currentTid || name == MODEL_THREAD) return true
        if (tid in alreadyPinned) return true
        if (name.startsWith("Budgie:")) return false
        if (isRuntimeThread(name)) return false
        return beforeLoad != null && tid !in beforeLoad
    }

    internal fun isRuntimeThread(name: String): Boolean {
        val n = name.lowercase()
        return n.startsWith("binder:") ||
            n.startsWith("hwbinder:") ||
            n.contains("finalizer") ||
            n.contains("heap") ||
            n.contains("referencequeue") ||
            n.contains("jit") ||
            n.contains("signal catcher") ||
            n.contains("perfetto") ||
            n.contains("okhttp") ||
            n == "main"
    }

    private fun applyLocked(choice: String) {
        val cluster = CpuClusters.selectedCluster(choice, CpuLayout.detect())
        if (cluster == null) {
            clearLocked()
            return
        }
        val mask = CpuClusters.intersect(cluster.coreIds, CpuLayout.allowedCpus())
        if (mask.isEmpty()) {
            Log.i(TAG, "No allowed core remains in the chosen cluster; this decode uses Automatic")
            clearLocked()
            return
        }
        if (!CpuAffinity.available) {
            Log.w(TAG, "CPU affinity is not available; this decode uses Automatic")
            clearLocked()
            return
        }
        pinLocked(mask.sorted().toIntArray())
    }

    private fun pinLocked(mask: IntArray) {
        val current = Process.myTid()
        val before = threadsBeforeLoad
        for ((tid, name) in CpuAffinity.threads()) {
            if (!shouldPin(tid, name, current, before, pinned)) continue
            if (CpuAffinity.set(tid, mask)) pinned += tid
        }
        if (CpuAffinity.set(current, mask)) pinned += current
    }

    private fun clearLocked() {
        if (pinned.isEmpty()) {
            threadsBeforeLoad = null
            return
        }
        val allowed = CpuLayout.allowedCpus()
        if (allowed.isNotEmpty() && CpuAffinity.available) {
            val mask = allowed.sorted().toIntArray()
            for (tid in pinned) CpuAffinity.set(tid, mask)
            CpuAffinity.set(Process.myTid(), mask)
        }
        pinned.clear()
        threadsBeforeLoad = null
    }
}
