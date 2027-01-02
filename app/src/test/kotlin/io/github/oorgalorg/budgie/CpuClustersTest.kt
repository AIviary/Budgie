package io.github.oorgalorg.budgie

import org.junit.Assert.*
import org.junit.Test

class CpuClustersTest {

    @Test fun `groups three capacity bands into little mid and big`() {
        val cores = listOf(
            CoreReading(0, capacity = 200, maxFreqKHz = 1_800_000),
            CoreReading(1, capacity = 200, maxFreqKHz = 1_800_000),
            CoreReading(2, capacity = 200, maxFreqKHz = 1_800_000),
            CoreReading(3, capacity = 200, maxFreqKHz = 1_800_000),
            CoreReading(4, capacity = 600, maxFreqKHz = 2_400_000),
            CoreReading(5, capacity = 600, maxFreqKHz = 2_400_000),
            CoreReading(6, capacity = 600, maxFreqKHz = 2_400_000),
            CoreReading(7, capacity = 1024, maxFreqKHz = 3_100_000),
        )
        val clusters = CpuClusters.group(cores)
        assertEquals(3, clusters.size)
        assertEquals(listOf(0, 1, 2, 3), clusters[0].coreIds)
        assertEquals(listOf(4, 5, 6), clusters[1].coreIds)
        assertEquals(listOf(7), clusters[2].coreIds)
        assertClusterLabel(clusters[0].label, UiText(R.string.little_cores), cores = 4, hasSpeed = true)
        assertClusterLabel(clusters[1].label, UiText(R.string.mid_cores), cores = 3, hasSpeed = true)
        assertClusterLabel(clusters[2].label, UiText(R.string.big_cores), cores = 1, hasSpeed = true)
    }

    @Test fun `groups two frequency bands when capacity is equal`() {
        val cores = listOf(
            CoreReading(0, capacity = 512, maxFreqKHz = 1_800_000),
            CoreReading(1, capacity = 512, maxFreqKHz = 1_800_000),
            CoreReading(2, capacity = 512, maxFreqKHz = 2_800_000),
            CoreReading(3, capacity = 512, maxFreqKHz = 2_800_000),
        )
        val clusters = CpuClusters.group(cores)
        assertEquals(2, clusters.size)
        assertClusterLabel(clusters[0].label, UiText(R.string.little_cores), cores = 2, hasSpeed = true)
        assertClusterLabel(clusters[1].label, UiText(R.string.big_cores), cores = 2, hasSpeed = true)
    }

    @Test fun `four groups use cluster index and frequency`() {
        val cores = (0..3).map { CoreReading(it, capacity = (it + 1) * 100L, maxFreqKHz = (it + 1) * 1_000_000L) }
        val clusters = CpuClusters.group(cores)
        assertEquals(4, clusters.size)
        assertClusterLabel(clusters[0].label, UiText(R.string.cluster, 0), cores = 1, hasSpeed = true)
        assertClusterLabel(clusters[3].label, UiText(R.string.cluster, 3), cores = 1, hasSpeed = true)
    }

    @Test fun `equal cores or missing files do not form clusters`() {
        assertTrue(CpuClusters.group(emptyList()).isEmpty())
        assertTrue(
            CpuClusters.group(
                listOf(
                    CoreReading(0, capacity = 400, maxFreqKHz = 2_000_000),
                    CoreReading(1, capacity = 400, maxFreqKHz = 2_000_000),
                )
            ).isEmpty()
        )
        assertTrue(
            CpuClusters.group(
                listOf(
                    CoreReading(0),
                    CoreReading(1),
                )
            ).isEmpty()
        )
    }

    @Test fun `capacity wins over frequency when both can group`() {
        val cores = listOf(
            CoreReading(0, capacity = 200, maxFreqKHz = 3_000_000),
            CoreReading(1, capacity = 800, maxFreqKHz = 1_500_000),
        )
        val clusters = CpuClusters.group(cores)
        assertEquals(listOf(0), clusters[0].coreIds)
        assertEquals(listOf(1), clusters[1].coreIds)
        assertEquals(200L, clusters[0].capacity)
    }

    @Test fun `mask intersection keeps shared cores`() {
        assertEquals(setOf(1, 2), CpuClusters.intersect(listOf(0, 1, 2, 3), listOf(1, 2, 8)))
    }

    @Test fun `empty intersection means automatic fallback`() {
        assertTrue(CpuClusters.intersect(listOf(0, 1, 2), listOf(4, 5)).isEmpty())
        assertTrue(CpuClusters.intersect(emptyList(), listOf(0, 1)).isEmpty())
    }

    @Test fun `parses a Linux CPU list`() {
        assertEquals(setOf(0, 1, 2, 3, 5, 7, 8), CpuClusters.parseCpuList("0-3,5,7-8"))
        assertEquals(setOf(0, 2, 4), CpuClusters.parseCpuList(" 0, 2 ,4 "))
        assertTrue(CpuClusters.parseCpuList("").isEmpty())
    }

    @Test fun `caps thread count to the cluster size`() {
        assertEquals(2, CpuClusters.cappedThreads(4, cores = 8, clusterSize = 2))
        assertEquals(1, CpuClusters.cappedThreads(1, cores = 8, clusterSize = 4))
        assertEquals(4, CpuClusters.cappedThreads(4, cores = 8, clusterSize = null))
    }

    @Test fun `Advanced shows a capped thread count while a cluster is selected`() {
        assertEquals(3, CpuClusters.shownThreads(saved = 4, processorCount = 8, clusterSize = 3))
        assertEquals(3, CpuClusters.threadChoiceMax(processorCount = 8, clusterSize = 3))
        assertEquals(2, CpuClusters.shownThreads(saved = 2, processorCount = 8, clusterSize = 3))
    }

    @Test fun `Automatic shows the saved thread count and does not cap choices to a cluster`() {
        assertEquals(4, CpuClusters.shownThreads(saved = 4, processorCount = 8, clusterSize = null))
        assertEquals(8, CpuClusters.threadChoiceMax(processorCount = 8, clusterSize = null))
    }

    @Test fun `automatic and unknown choices select no cluster`() {
        val clusters = CpuClusters.group(
            listOf(
                CoreReading(0, capacity = 200),
                CoreReading(1, capacity = 800),
            )
        )
        assertNull(CpuClusters.selectedCluster(CpuClusters.AUTO, clusters))
        assertNull(CpuClusters.selectedCluster("9", clusters))
        assertEquals(1, CpuClusters.selectedCluster("1", clusters)?.index)
    }

    @Test fun `offline cores keep their cluster and its index`() {
        val cores = listOf(
            CoreReading(0, capacity = 200, maxFreqKHz = 1_800_000),
            CoreReading(1, capacity = 200, maxFreqKHz = 1_800_000),
            // The mid cores are offline: capacity is still there, the frequency is not readable.
            CoreReading(2, capacity = 600),
            CoreReading(3, capacity = 600),
            CoreReading(4, capacity = 1024, maxFreqKHz = 3_100_000),
        )
        val online = setOf(0, 1, 4)
        val clusters = CpuClusters.groupPresent(cores, online)!!
        assertEquals(3, clusters.size)
        assertEquals(listOf(2, 3), CpuClusters.selectedCluster("1", clusters)?.coreIds)
        assertEquals(listOf(4), CpuClusters.selectedCluster("2", clusters)?.coreIds)
        assertClusterLabel(clusters[1].label, UiText(R.string.mid_cores), cores = 2, hasSpeed = false)
        // The same index names the same cores once they are back.
        val back = cores.map { if (it.capacity == 600L) it.copy(maxFreqKHz = 2_400_000) else it }
        assertEquals(clusters.map { it.coreIds }, CpuClusters.groupPresent(back, setOf(0, 1, 2, 3, 4))!!.map { it.coreIds })
        // Pinning uses only the cluster's cores that are online and allowed.
        assertTrue(CpuClusters.intersect(clusters[1].coreIds, CpuClusters.intersect(setOf(0, 1, 2, 3, 4), online)).isEmpty())
    }

    @Test fun `a layout that needs an offline core's frequency is not known yet`() {
        // Equal capacities: only the frequency could group these, and core 2 and 3 hide theirs.
        val cores = listOf(
            CoreReading(0, capacity = 1024, maxFreqKHz = 1_800_000),
            CoreReading(1, capacity = 1024, maxFreqKHz = 1_800_000),
            CoreReading(2, capacity = 1024),
            CoreReading(3, capacity = 1024),
        )
        assertNull(CpuClusters.groupPresent(cores, online = setOf(0, 1)))
        // With every core online a missing file means no clusters, as before.
        assertEquals(emptyList<CpuCluster>(), CpuClusters.groupPresent(cores, online = setOf(0, 1, 2, 3)))
    }

    // --- PR 6: threads never above the cores, and the pure parts of Advanced and the preset ---

    @Test fun `threads are capped to the core count`() {
        assertEquals(6, CpuClusters.cappedThreads(8, cores = 6, clusterSize = null))
        assertEquals(1, CpuClusters.cappedThreads(0, cores = 6, clusterSize = null))
        assertEquals(1, CpuClusters.cappedThreads(-3, cores = 6, clusterSize = null))
        assertEquals(1, CpuClusters.cappedThreads(4, cores = 0, clusterSize = null))
        assertEquals(6, CpuClusters.cappedThreads(6, cores = 6, clusterSize = null))
    }

    @Test fun `a cluster smaller than the cores wins, one without usable cores is ignored`() {
        assertEquals(2, CpuClusters.cappedThreads(8, cores = 6, clusterSize = 2))
        assertEquals(6, CpuClusters.cappedThreads(8, cores = 6, clusterSize = 8))
        assertEquals(6, CpuClusters.cappedThreads(8, cores = 6, clusterSize = 0))
    }

    @Test fun `picking the capped count of a small cluster keeps the higher saved count`() {
        // Saved 6, cluster of 2 shows 2: picking 2 again writes nothing, so Automatic brings 6 back.
        assertNull(CpuClusters.threadsToStore(picked = 2, stored = 6, cores = 8, clusterSize = 2))
        // A stored count above the cores counts as the cores.
        assertNull(CpuClusters.threadsToStore(picked = 2, stored = 12, cores = 8, clusterSize = 2))
    }

    @Test fun `picking the saved count writes nothing`() {
        assertNull(CpuClusters.threadsToStore(picked = 4, stored = 4, cores = 8, clusterSize = null))
        assertNull(CpuClusters.threadsToStore(picked = 2, stored = 2, cores = 8, clusterSize = 3))
        // 12 stored on 8 cores is saved as 8.
        assertNull(CpuClusters.threadsToStore(picked = 8, stored = 12, cores = 8, clusterSize = null))
    }

    @Test fun `any other pick is written`() {
        assertEquals(3, CpuClusters.threadsToStore(picked = 3, stored = 4, cores = 8, clusterSize = null))
        assertEquals(1, CpuClusters.threadsToStore(picked = 1, stored = 6, cores = 8, clusterSize = 2))
        assertEquals(6, CpuClusters.threadsToStore(picked = 6, stored = 2, cores = 8, clusterSize = null))
        // Automatic shows the saved count; picking it again writes nothing, another count is written.
        assertNull(CpuClusters.threadsToStore(picked = 6, stored = 6, cores = 8, clusterSize = null))
        assertEquals(5, CpuClusters.threadsToStore(picked = 5, stored = 6, cores = 8, clusterSize = null))
        // With a cluster, a pick below the shown count is written even though the saved count is higher.
        assertEquals(1, CpuClusters.threadsToStore(picked = 1, stored = 6, cores = 8, clusterSize = 3))
    }

    @Test fun `thread choices without a cluster label the default`() {
        val choices = CpuClusters.threadChoices(cores = 4, clusterSize = null, default = 2)
        assertEquals((1..4).toList(), choices.map { it.first })
        assertEquals(UiText(R.string.of_default, 2, 4), choices.single { it.first == 2 }.second)
        for (n in listOf(1, 3, 4)) assertEquals(UiText(R.string.of_max, n, 4), choices.single { it.first == n }.second)
    }

    @Test fun `thread choices with a cluster stop at its size and name no default`() {
        val choices = CpuClusters.threadChoices(cores = 8, clusterSize = 3, default = 2)
        assertEquals((1..3).toList(), choices.map { it.first })
        for ((n, label) in choices) assertEquals(UiText(R.string.of_max, n, 3), label)
    }

    @Test fun `a default above the choices labels nothing`() {
        val choices = CpuClusters.threadChoices(cores = 2, clusterSize = null, default = 4)
        assertEquals((1..2).toList(), choices.map { it.first })
        for ((n, label) in choices) assertEquals(UiText(R.string.of_max, n, 2), label)
    }

    private fun labelParts(label: UiText): List<UiText> = (label as UiText.Joined).parts

    private fun assertClusterLabel(label: UiText, kind: UiText, cores: Int, hasSpeed: Boolean) {
        val parts = labelParts(label)
        assertEquals(kind, parts[0])
        assertEquals(UiText.Plural(R.plurals.cores, cores), parts[1])
        assertEquals(hasSpeed, parts.size == 3)
        if (hasSpeed) assertTrue(parts[2] is UiText.Raw && (parts[2] as UiText.Raw).text.isNotEmpty())
    }

    private fun clusters(count: Int): List<CpuCluster> =
        CpuClusters.group((0 until count).map { CoreReading(it, capacity = (it + 1) * 100L) })

    @Test fun `cluster roles`() {
        assertNull(CpuClusters.role(0, count = 0))
        assertNull(CpuClusters.role(0, count = 1))
        assertEquals(CpuRole.LITTLE, CpuClusters.role(0, count = 2))
        assertEquals(CpuRole.BIG, CpuClusters.role(1, count = 2))
        assertEquals(CpuRole.LITTLE, CpuClusters.role(0, count = 3))
        assertEquals(CpuRole.MID, CpuClusters.role(1, count = 3))
        assertEquals(CpuRole.BIG, CpuClusters.role(2, count = 3))
        assertEquals(CpuRole.LITTLE, CpuClusters.role(0, count = 4))
        assertEquals(CpuRole.MID, CpuClusters.role(1, count = 4))
        assertEquals(CpuRole.MID, CpuClusters.role(2, count = 4))
        assertEquals(CpuRole.BIG, CpuClusters.role(3, count = 4))
    }

    @Test fun `the stored choice for a role`() {
        assertEquals(4, clusters(4).size)
        for (role in CpuRole.entries) {
            assertEquals("auto", CpuClusters.choiceFor(role, emptyList()))
            assertEquals("auto", CpuClusters.choiceFor(role, clusters(1)))
        }
        assertEquals("0", CpuClusters.choiceFor(CpuRole.LITTLE, clusters(2)))
        assertEquals("auto", CpuClusters.choiceFor(CpuRole.MID, clusters(2)))
        assertEquals("1", CpuClusters.choiceFor(CpuRole.BIG, clusters(2)))
        assertEquals("0", CpuClusters.choiceFor(CpuRole.LITTLE, clusters(3)))
        assertEquals("1", CpuClusters.choiceFor(CpuRole.MID, clusters(3)))
        assertEquals("2", CpuClusters.choiceFor(CpuRole.BIG, clusters(3)))
        assertEquals("0", CpuClusters.choiceFor(CpuRole.LITTLE, clusters(4)))
        assertEquals("2", CpuClusters.choiceFor(CpuRole.MID, clusters(4)))
        assertEquals("3", CpuClusters.choiceFor(CpuRole.BIG, clusters(4)))
    }

    @Test fun `no role means Automatic`() {
        assertEquals("auto", CpuClusters.choiceFor(null, clusters(3)))
        assertEquals(CpuClusters.AUTO, CpuClusters.choiceFor(null, clusters(2)))
    }

    @Test fun `a role's choice selects that cluster`() {
        val three = clusters(3)
        for (role in CpuRole.entries) {
            val picked = CpuClusters.selectedCluster(CpuClusters.choiceFor(role, three), three)!!
            assertEquals(role, CpuClusters.role(picked.index, three.size))
        }
    }
}
