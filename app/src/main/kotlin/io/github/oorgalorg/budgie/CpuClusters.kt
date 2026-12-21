package io.github.oorgalorg.budgie

import java.io.File
import java.util.Locale

/** One CPU core as the kernel reports it. A null field means the file was missing or unreadable. */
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

/** A cluster's place among the phone's clusters, for a performance preset. */
enum class CpuRole { LITTLE, MID, BIG }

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

    /**
     * [group] for every present core, online or not, so a cluster keeps its index (the stored
     * `cpu_cluster` value) when some cores are offline at the first read. `cpu_capacity` is
     * there for offline cores too. The maximum frequency of a core group that is offline as a
     * whole is not readable: if the grouping needs it, the layout isn't known yet and the
     * result is null.
     */
    fun groupPresent(cores: List<CoreReading>, online: Set<Int>): List<CpuCluster>? {
        val needsFrequency = groupByCapacity(cores) == null
        if (needsFrequency && cores.any { it.id !in online && it.maxFreqKHz == null }) return null
        return group(cores)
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

    /**
     * [requested] clamped to 1..[cores], then to [clusterSize] while a cluster pin is on and has
     * usable cores (0 means it has none, and the pin isn't used). More threads than cores only
     * add contention.
     */
    fun cappedThreads(requested: Int, cores: Int, clusterSize: Int?): Int {
        val withinCores = requested.coerceIn(1, cores.coerceAtLeast(1))
        return if (clusterSize != null && clusterSize > 0) minOf(withinCores, clusterSize) else withinCores
    }

    /**
     * The thread count a pick on Advanced writes, or null for no write. A small cluster shows
     * fewer threads than are saved; picking that shown count again keeps the higher saved one, so
     * it comes back when Automatic is picked again.
     */
    fun threadsToStore(picked: Int, stored: Int, cores: Int, clusterSize: Int?): Int? {
        val saved = stored.coerceIn(1, cores.coerceAtLeast(1))
        val shown = shownThreads(stored, cores, clusterSize)
        val keepsSaved = clusterSize != null && picked == shown && saved > shown
        return if (keepsSaved || picked == saved) null else picked
    }

    /** Advanced's thread choices: "n of max", and without a cluster the default marked "(default)". */
    fun threadChoices(cores: Int, clusterSize: Int?, default: Int): List<Pair<Int, String>> {
        val max = threadChoiceMax(cores, clusterSize)
        return (1..max).map { n ->
            val marked = clusterSize == null && n == default
            Pair(n, if (marked) "$n of $max (default)" else "$n of $max")
        }
    }

    /** The role of cluster [index] among [count] clusters, slowest first; none below two clusters. */
    fun role(index: Int, count: Int): CpuRole? = when {
        count < 2 -> null
        index == 0 -> CpuRole.LITTLE
        index == count - 1 -> CpuRole.BIG
        else -> CpuRole.MID
    }

    /**
     * The `cpu_cluster` value for [role] on this phone. A phone with two clusters has no middle
     * one, so MID is Automatic there; with more, it is the cluster halfway up.
     */
    fun choiceFor(role: CpuRole?, clusters: List<CpuCluster>): String {
        if (role == null || clusters.size < 2) return AUTO
        val picked = when (role) {
            CpuRole.LITTLE -> clusters.first()
            CpuRole.BIG -> clusters.last()
            CpuRole.MID -> clusters.takeIf { it.size >= 3 }?.get(clusters.size / 2) ?: return AUTO
        }
        return picked.index.toString()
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
        cappedThreads(saved, processorCount, clusterSize)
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

    private fun groupByCapacity(cores: List<CoreReading>) = groupByValue(cores) { it.capacity }

    private fun groupByFrequency(cores: List<CoreReading>) = groupByValue(cores) { it.maxFreqKHz }

    /**
     * The cores grouped by [value], lowest first. Null unless every core has a positive value
     * and there are at least two different ones.
     */
    private inline fun groupByValue(cores: List<CoreReading>, value: (CoreReading) -> Long?): List<List<CoreReading>>? {
        if (cores.any { core -> value(core).let { it == null || it <= 0L } }) return null
        if (cores.map { value(it) }.toSet().size < 2) return null
        return cores.groupBy { value(it)!! }.toSortedMap().values.map { group ->
            group.sortedBy { it.id }
        }
    }
}

/** Reads the live core layout and the CPUs that Android currently allows. */
object CpuLayout {
    private val cpuDir = File("/sys/devices/system/cpu")
    @Volatile private var cachedClusters: List<CpuCluster>? = null

    /** The clusters of all present cores, or null while offline cores hide the layout. */
    fun detect(): List<CpuCluster>? = CpuClusters.groupPresent(readPresentCores(), onlineCpus())

    /**
     * [detect] once per process: the core layout doesn't change while the app runs, and reading
     * it takes a few files per core. It covers cores that are offline now, so a cluster's index
     * doesn't depend on when it was read; a layout that can't be told yet (see
     * [CpuClusters.groupPresent]) gives no clusters and is read again next time.
     */
    fun clusters(): List<CpuCluster> = cachedClusters ?: detect()?.also { cachedClusters = it }.orEmpty()

    /** Every CPU the kernel could ever bring online (`possible`), or empty if unreadable. */
    fun possibleCpus(): Set<Int> =
        runCatching { File(cpuDir, "possible").readText() }.getOrNull()
            ?.let { CpuClusters.parseCpuList(it) }.orEmpty()

    /**
     * Cores the pin can use in [cluster] right now: the cluster's cores that are online and that
     * Android allows this process. Zero when pinning is unavailable.
     */
    fun usableCores(cluster: CpuCluster): Int =
        if (!CpuAffinity.available) 0
        else CpuClusters.intersect(cluster.coreIds, usableCpus()).size

    /** The allowed CPUs that are online now: what a pin can use. */
    fun usableCpus(): Set<Int> {
        val allowed = allowedCpus()
        val online = onlineCpus()
        return if (online.isEmpty()) allowed else CpuClusters.intersect(allowed, online)
    }

    fun readOnlineCores(): List<CoreReading> = readPresentCores().filter { isOnline(it.id) }

    /** Every present core, online or not. */
    fun readPresentCores(): List<CoreReading> =
        cpuIds().map { id ->
            CoreReading(
                id = id,
                capacity = readLong(File(cpuDir, "cpu$id/cpu_capacity")),
                maxFreqKHz = readLong(File(cpuDir, "cpu$id/cpufreq/cpuinfo_max_freq")),
            )
        }

    fun onlineCpus(): Set<Int> = cpuIds().filter { isOnline(it) }.toSet()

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
