package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The catalog (docs/specs/04-models-and-downloads.md, "The catalog" and "Tests (JVM)"). */
internal class ModelCatalogTest {

    /** The golden file's format: one line per model, then two spaces and one line per download. */
    private fun render(catalog: List<Model>): String = buildString {
        for (m in catalog) {
            val offer = if (m.legacy) "legacy" else "offered"
            append("${m.archive} | ${m.name} | ${m.sizeMb} MB | ${m.accuracy.word} | ${m.languages} | ${m.family.name} | $offer\n")
            for (d in m.downloads) append("  ${d.url} | ${d.size} | ${d.sha256}\n")
        }
    }

    @Test fun `the catalog matches the golden file line by line`() {
        val golden = javaClass.classLoader!!.getResource("model_catalog.txt")!!.readText(Charsets.UTF_8)
        val expected = golden.split("\n")
        val actual = render(MODEL_CATALOG).split("\n")
        for (i in 0 until maxOf(expected.size, actual.size)) {
            assertEquals("golden line ${i + 1}", expected.getOrNull(i), actual.getOrNull(i))
        }
        assertEquals(33, golden.count { it == '\n' })
    }

    @Test fun `downloads are the loose files under the base URL, or the one archive`() {
        for (m in MODEL_CATALOG) {
            when (val source = m.source) {
                is ModelSource.Files -> assertEquals(
                    m.name,
                    source.files.map { RemoteFile("${source.baseUrl}/${it.name}", it.name, it.size, it.sha256) },
                    m.downloads,
                )
                is ModelSource.Archive -> assertEquals(
                    m.name,
                    listOf(RemoteFile(source.url, "${m.archive}.tar.bz2", source.size, source.sha256)),
                    m.downloads,
                )
            }
        }
    }

    @Test fun `archives are distinct catalog names with a size and languages`() {
        val archives = MODEL_CATALOG.map { it.archive }
        assertEquals(archives.size, archives.toSet().size)
        assertEquals(8, MODEL_CATALOG.size)
        for (m in MODEL_CATALOG) {
            assertTrue(m.archive, m.archive.startsWith("sherpa-onnx-"))
            assertTrue(m.archive, m.sizeMb > 0)
            assertTrue(m.archive, m.languages.isNotBlank())
        }
    }

    @Test fun `loose files are pinned to a commit, hashed and sized`() {
        val pinned = Regex("^https://huggingface\\.co/.+/resolve/[0-9a-f]{40}$")
        val sha = Regex("^[0-9a-f]{64}$")
        for (m in MODEL_CATALOG) {
            val source = m.source
            if (source !is ModelSource.Files) continue
            assertTrue(source.baseUrl, pinned.matches(source.baseUrl))
            assertTrue("${m.name} has a tokens file", source.files.any { it.name == "tokens.txt" || it.name.endsWith("-tokens.txt") })
            for (f in source.files) {
                assertTrue(f.name, sha.matches(f.sha256))
                assertTrue(f.name, f.size > 0)
            }
            val sumMb = source.files.sumOf { it.size } / 1e6
            assertEquals("${m.name}: sizeMb against its files", sumMb, m.sizeMb.toDouble(), 1.0)
        }
        for (d in MODEL_CATALOG.flatMap { it.downloads }) assertTrue(d.url, sha.matches(d.sha256))
    }

    @Test fun `only Parakeet 110M comes as an archive, with its size`() {
        val archived = MODEL_CATALOG.filter { it.source is ModelSource.Archive }
        assertEquals(listOf("Parakeet 110M"), archived.map { it.name })
        assertEquals(104_337_827L, (archived.single().source as ModelSource.Archive).size)
    }

    @Test fun `the replaced models are legacy, last in the list`() {
        val legacy = listOf(
            "sherpa-onnx-nemo-parakeet-tdt-0.6b-v3-int8", "sherpa-onnx-moonshine-tiny-en-int8", "sherpa-onnx-whisper-base.en",
        )
        assertEquals(legacy, MODEL_CATALOG.filter { it.legacy }.map { it.archive })
        assertEquals(legacy, MODEL_CATALOG.takeLast(legacy.size).map { it.archive })
        val offeredWhisper = MODEL_CATALOG.filter { !it.legacy && it.family == ModelFamily.WHISPER }
        assertEquals(listOf("Whisper Base", "Whisper Small"), offeredWhisper.map { it.name })
        assertTrue(offeredWhisper.all { it.languages == "99 languages" })
        val european = MODEL_CATALOG.filter { it.languages == "25 European languages" }.map { it.name }
        assertEquals(listOf("Parakeet Ultra", "Parakeet 0.6B v3"), european)
    }
}
