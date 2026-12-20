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
        assertEquals("Little cores, 4 cores, 1.8 GHz", clusters[0].label)
        assertEquals("Mid cores, 3 cores, 2.4 GHz", clusters[1].label)
        assertEquals("Big cores, 1 core, 3.1 GHz", clusters[2].label)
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
        assertEquals("Little cores, 2 cores, 1.8 GHz", clusters[0].label)
        assertEquals("Big cores, 2 cores, 2.8 GHz", clusters[1].label)
    }

    @Test fun `four groups use cluster index and frequency`() {
        val cores = (0..3).map { CoreReading(it, capacity = (it + 1) * 100L, maxFreqKHz = (it + 1) * 1_000_000L) }
        val clusters = CpuClusters.group(cores)
        assertEquals(4, clusters.size)
        assertEquals("Cluster 0, 1 core, 1.0 GHz", clusters[0].label)
        assertEquals("Cluster 3, 1 core, 4.0 GHz", clusters[3].label)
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
        assertEquals(2, CpuClusters.cappedThreads(4, 2))
        assertEquals(1, CpuClusters.cappedThreads(1, 4))
        assertEquals(4, CpuClusters.cappedThreads(4, null))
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

    @Test fun `pins the model thread and new native workers only`() {
        val before = setOf(1, 2, 3)
        val pinned = mapOf(10 to "anything")
        assertTrue(CpuPin.shouldPin(4, CpuPin.MODEL_THREAD, current = 4, before, pinned))
        assertTrue(CpuPin.shouldPin(11, "oorgalorg.budgi", current = 4, before, pinned))
        assertTrue(CpuPin.shouldPin(10, "anything", current = 4, before, pinned))
        assertFalse(CpuPin.shouldPin(5, "Budgie:recorder", current = 4, before, pinned))
        assertFalse(CpuPin.shouldPin(6, "Budgie:segmenter", current = 4, before, pinned))
        assertFalse(CpuPin.shouldPin(2, "binder:123", current = 4, before, pinned))
        assertFalse(CpuPin.shouldPin(3, "HeapTaskDaemon", current = 4, before, pinned))
    }

    @Test fun `threads born after the load stay unpinned`() {
        // After the load there is no snapshot: only the caller and threads pinned during the load.
        val pinned = mapOf(10 to "oorgalorg.budgi")
        assertFalse(CpuPin.shouldPin(20, "RenderThread", current = 4, beforeLoad = null, pinned))
        assertTrue(CpuPin.shouldPin(10, "oorgalorg.budgi", current = 4, beforeLoad = null, pinned))
        assertTrue(CpuPin.shouldPin(4, CpuPin.MODEL_THREAD, current = 4, beforeLoad = null, pinned))
    }

    @Test fun `a reused thread id is not pinned again`() {
        val pinned = mapOf(10 to "oorgalorg.budgi")
        // The worker ended and id 10 now belongs to another thread.
        assertFalse(CpuPin.shouldPin(10, "Budgie:recorder", current = 4, beforeLoad = null, pinned))
        assertFalse(CpuPin.shouldPin(10, "queued-work-loo", current = 4, beforeLoad = null, pinned))
    }
}
