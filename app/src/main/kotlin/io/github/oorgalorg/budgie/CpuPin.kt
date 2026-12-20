package io.github.oorgalorg.budgie

import android.os.Process
import android.util.Log

/**
 * Pins local transcription threads to one CPU cluster: the model thread while it loads or decodes,
 * and the native worker threads the recognizer starts while it loads. The recorder, the live VAD
 * thread and the rest of the process stay unpinned, including threads started after the load.
 * Automatic ([CpuClusters.AUTO]) does no work at all.
 */
internal object CpuPin {
    private const val TAG = "CpuPin"
    const val MODEL_THREAD = "Budgie:model"

    private val lock = Any()
    /** Threads this object pinned, with the name each had then: a reused thread id has another. */
    private val pinned = HashMap<Int, String>()
    /** Thread ids that ran before the current load; set only between [prepareLoad] and [afterLoad]. */
    private var threadsBeforeLoad: Set<Int>? = null

    /** Pin the model thread before the recognizer starts, so native workers can inherit the mask. */
    fun prepareLoad(choice: String) {
        synchronized(lock) {
            if (choice == CpuClusters.AUTO) {
                clearLocked()
                return
            }
            threadsBeforeLoad = CpuAffinity.threads().map { it.first }.toSet()
            applyLocked(choice)
        }
    }

    /** Pin native worker threads that appeared while the model loaded. Later threads stay unpinned. */
    fun afterLoad(choice: String) {
        synchronized(lock) {
            applyLocked(choice)
            threadsBeforeLoad = null
        }
    }

    /**
     * Re-apply the pin before a decode: the allowed CPU list may have changed, and the model thread
     * may be a new one. If the cluster and that list share no core, this decode uses Automatic.
     */
    fun beforeDecode(choice: String) {
        synchronized(lock) {
            if (choice == CpuClusters.AUTO && pinned.isEmpty()) return
            applyLocked(choice)
        }
    }

    /**
     * Unpin the model thread after a decode, so threads it starts next (a cleanup request's
     * network threads) don't inherit the mask. The native workers stay pinned while idle.
     */
    fun afterDecode() {
        synchronized(lock) {
            val tid = Process.myTid()
            if (pinned.remove(tid) != null) restore(intArrayOf(tid))
        }
    }

    /** Restore every thread this object pinned to all CPUs. */
    fun clear() {
        synchronized(lock) { clearLocked() }
    }

    /**
     * Whether to pin thread [tid] named [name]. [current] is the calling (model) thread.
     * [beforeLoad] is non-null only during a load: then threads new since it started are the
     * recognizer's workers. [alreadyPinned] maps pinned ids to their names when pinned.
     * [pid] is the process id, which is also the main thread's id.
     *
     * A native thread starts with its creator's name, so a worker that the runtime doesn't rename
     * is called [MODEL_THREAD] too: a new thread with that name is pinned. Budgie's other threads
     * (`Budgie:recorder`, `Budgie:segmenter`, `Budgie:transcribe`, `Budgie:insert`,
     * `Budgie:abort`, and the VAD workers that inherit those names) are not.
     *
     * `/proc/self/task` doesn't say which thread started another. A thread of another part of the
     * app that starts during a load (it overlaps the start of a recording when the model loads
     * lazily) is therefore told apart by name only: [isRuntimeThread] lists the known ones, and
     * one with any other name is still pinned until the next load or [clear].
     */
    fun shouldPin(
        tid: Int, name: String, current: Int, beforeLoad: Set<Int>?, alreadyPinned: Map<Int, String>,
        pid: Int = Process.myPid(),
    ): Boolean {
        if (tid == current) return true
        // The main thread's name is the (cut) process name, so only its id tells.
        if (tid == pid) return false
        if (alreadyPinned[tid] == name) return true
        if (beforeLoad == null || tid in beforeLoad) return false
        if (name == MODEL_THREAD) return true
        return !name.startsWith("Budgie:") && !isRuntimeThread(name)
    }

    /** Android runtime, UI, network and pool threads, by their (15-character) kernel names. */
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
            n.contains("okio") ||
            n.startsWith("hwuitask") ||
            n == "renderthread" ||
            n.startsWith("thread-") ||
            n.startsWith("pool-") ||
            n.startsWith("queued-work") ||
            n.startsWith("asynctask") ||
            n.startsWith("audiorecord") ||
            n == "profile saver"
    }

    /** Cores the pin would use for [choice] now, or null when it would not pin (Automatic, no usable core). */
    fun maskFor(choice: String): Set<Int>? {
        if (choice == CpuClusters.AUTO || !CpuAffinity.available) return null
        val cluster = CpuClusters.selectedCluster(choice, CpuLayout.clusters()) ?: return null
        return CpuClusters.intersect(cluster.coreIds, CpuLayout.usableCpus()).takeIf { it.isNotEmpty() }
    }

    private fun applyLocked(choice: String) {
        val mask = maskFor(choice)
        if (mask == null) {
            if (choice != CpuClusters.AUTO) Log.i(TAG, "No usable core in the chosen cluster; this decode uses Automatic")
            clearLocked()
            return
        }
        pinLocked(mask.sorted().toIntArray())
    }

    private fun pinLocked(mask: IntArray) {
        val current = Process.myTid()
        val threads = CpuAffinity.threads()
        // Forget threads that ended, or whose id now belongs to another thread.
        val live = threads.toMap()
        pinned.entries.removeAll { (tid, name) -> live[tid] != name }
        for ((tid, name) in threads) {
            if (!shouldPin(tid, name, current, threadsBeforeLoad, pinned)) continue
            if (CpuAffinity.set(tid, mask)) pinned[tid] = name
        }
        if (current !in pinned && CpuAffinity.set(current, mask)) {
            pinned[current] = live[current].orEmpty()
        }
    }

    private fun clearLocked() {
        threadsBeforeLoad = null
        if (pinned.isEmpty()) return
        restore(pinned.keys.toIntArray())
        pinned.clear()
    }

    /**
     * Give [tids] every possible CPU. The kernel limits the mask to the process's cpuset, now and
     * when the cpuset changes; restoring the current allowed list instead would keep a background
     * cpuset's limit after the app returns to the foreground (kernels 6.2+ keep the user mask).
     */
    private fun restore(tids: IntArray) {
        if (!CpuAffinity.available) return
        val all = CpuLayout.possibleCpus().ifEmpty { CpuLayout.allowedCpus() }
        if (all.isEmpty()) return
        val mask = all.sorted().toIntArray()
        for (tid in tids) CpuAffinity.set(tid, mask)
    }
}
