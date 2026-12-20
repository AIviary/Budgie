package io.github.oorgalorg.budgie

import java.io.File
import java.util.Locale

/** One online CPU core as the kernel reports it. A null field means the file was missing. */
data class CoreReading(
    val id: Int,
    val capacity: Long? = null,
    val maxFreqKHz: Long? = null,
)

/** Cores that share one capacity band, or one maximum frequency. */
data class CpuCluster(
    val index: Int,
    val coreIds: List<Int>,
    val capacity: Long?,
    val maxFreqKHz: Long?,
    val label: String,
) {
    val size get() = coreIds.size
}

/**
 * Groups CPU cores into clusters. The phone is not assumed to have a fixed cluster count.
 * Unit tests pass [CoreReading] values and CPU lists. [CpuLayout] reads the live files.
 */
object CpuClusters {
    const val AUTO = "auto"

    /**
     * Group [cores] by `cpu_capacity` when every core has a capacity and at least two values differ.
     * Otherwise group by maximum frequency. Return an empty list when the cores do not form
     * two or more groups. Sort clusters from the slowest group to the fastest.
     */
    fun group(cores: List<CoreReading>): List<CpuCluster> {
        if (cores.size < 2) return emptyList()
        val grouped = groupByCapacity(cores) ?: groupByFrequency(cores) ?: return emptyList()
        if (grouped.size < 2) return emptyList()
        val named = grouped.size in 2..3
        return grouped.mapIndexed { index, members ->
            val freq = members.mapNotNull { it.maxFreqKHz }.maxOrNull()
            CpuCluster(
                index = index,
                coreIds = members.map { it.id }.sorted(),
                capacity = members.mapNotNull { it.capacity }.maxOrNull(),
                maxFreqKHz = freq,
                label = clusterLabel(index, grouped.size, members.size, freq, named),
            )
        }
    }

    /** Keep cores that are in both lists. */
    fun intersect(cluster: Collection<Int>, allowed: Collection<Int>): Set<Int> =
        cluster.toSet().intersect(allowed.toSet())

    /**
     * Parse a Linux CPU list such as `0-3,5,7-8`. Ignore empty parts and values that are not numbers.
     */
    fun parseCpuList(text: String): Set<Int> {
        val out = linkedSetOf<Int>()
        for (raw in text.split(',')) {
            val part = raw.trim()
            if (part.isEmpty()) continue
            val dash = part.indexOf('-')
            if (dash >= 0) {
                val start = part.substring(0, dash).toIntOrNull() ?: continue
                val end = part.substring(dash + 1).toIntOrNull() ?: continue
                if (start <= end) for (id in start..end) out += id
            } else {
                part.toIntOrNull()?.let { out += it }
            }
        }
        return out
    }

    /** Cap [requested] to [clusterSize] while a cluster pin is on. */
    fun cappedThreads(requested: Int, clusterSize: Int?): Int {
        val threads = requested.coerceAtLeast(1)
        return if (clusterSize == null || clusterSize <= 0) threads else minOf(threads, clusterSize)
    }

    /**
     * Highest thread choice on Advanced. Automatic uses [processorCount].
     * A selected cluster stops at that cluster size.
     */
    fun threadChoiceMax(processorCount: Int, clusterSize: Int?): Int {
        val cores = processorCount.coerceAtLeast(1)
        return if (clusterSize == null || clusterSize <= 0) cores else minOf(cores, clusterSize)
    }

    /** Thread count that Advanced shows. A cluster pin can show less than the saved count. */
    fun shownThreads(saved: Int, processorCount: Int, clusterSize: Int?): Int =
        cappedThreads(saved.coerceIn(1, processorCount.coerceAtLeast(1)), clusterSize)
            .coerceAtMost(threadChoiceMax(processorCount, clusterSize))

    /** The cluster for a stored choice, or null for Automatic or an unknown value. */
    fun selectedCluster(choice: String, clusters: List<CpuCluster>): CpuCluster? {
        if (choice.isEmpty() || choice == AUTO) return null
        val index = choice.toIntOrNull() ?: return null
        return clusters.firstOrNull { it.index == index }
    }

    internal fun clusterLabel(
        index: Int,
        clusterCount: Int,
        coreCount: Int,
        maxFreqKHz: Long?,
        named: Boolean,
    ): String {
        val kind = when {
            named && clusterCount == 2 && index == 0 -> "Little cores"
            named && clusterCount == 2 && index == 1 -> "Big cores"
            named && clusterCount == 3 && index == 0 -> "Little cores"
            named && clusterCount == 3 && index == 1 -> "Mid cores"
            named && clusterCount == 3 && index == 2 -> "Big cores"
            else -> "Cluster $index"
        }
        val cores = if (coreCount == 1) "1 core" else "$coreCount cores"
        val speed = formatFreq(maxFreqKHz)
        return if (speed == null) "$kind, $cores" else "$kind, $cores, $speed"
    }

    internal fun formatFreq(kHz: Long?): String? {
        if (kHz == null || kHz <= 0L) return null
        return if (kHz >= 1_000_000L) {
            String.format(Locale.US, "%.1f GHz", kHz / 1_000_000.0)
        } else {
            "${kHz / 1_000L} MHz"
        }
    }

    private fun groupByCapacity(cores: List<CoreReading>): List<List<CoreReading>>? {
        if (cores.any { it.capacity == null || it.capacity <= 0L }) return null
        if (cores.map { it.capacity }.toSet().size < 2) return null
        return cores.groupBy { it.capacity!! }.toSortedMap().values.map { group ->
            group.sortedBy { it.id }
        }
    }

    private fun groupByFrequency(cores: List<CoreReading>): List<List<CoreReading>>? {
        if (cores.any { it.maxFreqKHz == null || it.maxFreqKHz <= 0L }) return null
        if (cores.map { it.maxFreqKHz }.toSet().size < 2) return null
        return cores.groupBy { it.maxFreqKHz!! }.toSortedMap().values.map { group ->
            group.sortedBy { it.id }
        }
    }
}

/** Reads the live core layout and the CPUs that Android currently allows. */
object CpuLayout {
    private val cpuDir = File("/sys/devices/system/cpu")
    @Volatile private var cachedClusters: List<CpuCluster>? = null

    fun detect(): List<CpuCluster> = CpuClusters.group(readOnlineCores())

    /**
     * [detect] once per process: the core layout doesn't change while the app runs, and reading
     * it takes a few files per core.
     */
    fun clusters(): List<CpuCluster> = cachedClusters ?: detect().also { cachedClusters = it }

    /** Every CPU the kernel could ever bring online (`possible`), or empty if unreadable. */
    fun possibleCpus(): Set<Int> =
        runCatching { File(cpuDir, "possible").readText() }.getOrNull()
            ?.let { CpuClusters.parseCpuList(it) }.orEmpty()

    /**
     * Cores the pin can use in [cluster] right now: the cluster's cores that Android allows this
     * process. Zero when pinning is unavailable.
     */
    fun usableCores(cluster: CpuCluster): Int =
        if (!CpuAffinity.available) 0
        else CpuClusters.intersect(cluster.coreIds, allowedCpus()).size

    fun readOnlineCores(): List<CoreReading> =
        cpuIds().mapNotNull { id ->
            if (!isOnline(id)) null
            else CoreReading(
                id = id,
                capacity = readLong(File(cpuDir, "cpu$id/cpu_capacity")),
                maxFreqKHz = readLong(File(cpuDir, "cpu$id/cpufreq/cpuinfo_max_freq")),
            )
        }

    fun allowedCpus(): Set<Int> {
        val status = runCatching { File("/proc/self/status").readLines() }.getOrNull().orEmpty()
        val line = status.firstOrNull { it.startsWith("Cpus_allowed_list:") }
        val parsed = line?.substringAfter(':')?.let { CpuClusters.parseCpuList(it) }.orEmpty()
        if (parsed.isNotEmpty()) return parsed
        return readOnlineCores().map { it.id }.toSet()
    }

    private fun cpuIds(): List<Int> {
        val present = runCatching { File(cpuDir, "present").readText() }.getOrNull()
        val fromPresent = present?.let { CpuClusters.parseCpuList(it) }.orEmpty()
        if (fromPresent.isNotEmpty()) return fromPresent.sorted()
        return cpuDir.listFiles()
            ?.mapNotNull { file ->
                val name = file.name
                if (name.startsWith("cpu") && name.length > 3) name.substring(3).toIntOrNull() else null
            }
            ?.sorted()
            .orEmpty()
    }

    private fun isOnline(id: Int): Boolean {
        val online = File(cpuDir, "cpu$id/online")
        if (!online.exists()) return true
        return runCatching { online.readText().trim() != "0" }.getOrDefault(true)
    }

    private fun readLong(file: File): Long? =
        runCatching { file.readText().trim().toLong() }.getOrNull()?.takeIf { it > 0L }
}
