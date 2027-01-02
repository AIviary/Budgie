package io.github.oorgalorg.budgie

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The catalog (docs/specs/04-models-and-downloads.md, "The catalog" and "Tests (JVM)"). */
internal class ModelCatalogTest {

    private val sha = Regex("^[0-9a-f]{64}$")

    /** CI downloads models from this file; it must name the same archives, URLs, sizes and hashes. */
    @Test fun `integration fixtures list the catalog downloads`() {
        val fixture = javaClass.classLoader!!.getResource("model_catalog.txt")!!.readText(Charsets.UTF_8)
        val expected = MODEL_CATALOG.flatMap { model ->
            model.downloads.map { "${model.archive} ${it.url} ${it.size} ${it.sha256}" }
        }
        val actual = mutableListOf<String>()
        var archive = ""
        for (raw in fixture.lineSequence()) {
            if (raw.isBlank()) continue
            if (raw.startsWith("  ")) {
                val (url, size, digest) = raw.trim().split(" | ")
                actual += "$archive $url $size $digest"
            } else {
                archive = raw.substringBefore(" | ").trim()
            }
        }
        assertEquals(expected, actual)
    }

    @Test fun `downloads are the loose files under the base URL, or the one archive`() {
        for (m in MODEL_CATALOG) {
            when (val source = m.source) {
                is ModelSource.Files -> assertEquals(
                    m.archive,
                    source.files.map { RemoteFile("${source.baseUrl}/${it.name}", it.name, it.size, it.sha256) },
                    m.downloads,
                )
                is ModelSource.Archive -> assertEquals(
                    m.archive,
                    listOf(RemoteFile(source.url, "${m.archive}.tar.bz2", source.size, source.sha256)),
                    m.downloads,
                )
            }
        }
    }

    @Test fun `archives are distinct catalog names with a size`() {
        val archives = MODEL_CATALOG.map { it.archive }
        val names = MODEL_CATALOG.map { it.name }
        assertTrue(MODEL_CATALOG.isNotEmpty())
        assertEquals(archives.size, archives.toSet().size)
        assertEquals(names.size, names.toSet().size)
        for (m in MODEL_CATALOG) {
            assertTrue(m.archive, m.archive.startsWith("sherpa-onnx-"))
            assertTrue(m.archive, m.sizeMb > 0)
            assertTrue(m.archive, m.languages.codes.isNotEmpty())
            assertTrue(m.archive, m.downloads.isNotEmpty())
            val urls = m.downloads.map { it.url }
            assertEquals(urls.size, urls.toSet().size)
        }
    }

    @Test fun `loose files are pinned to a commit, hashed and sized`() {
        val pinned = Regex("^https://huggingface\\.co/.+/resolve/[0-9a-f]{40}$")
        for (m in MODEL_CATALOG) {
            val source = m.source
            if (source !is ModelSource.Files) continue
            assertTrue(source.baseUrl, pinned.matches(source.baseUrl))
            assertTrue("${m.archive} has a tokens file", source.files.any { it.name == "tokens.txt" || it.name.endsWith("-tokens.txt") || it.name == "tokenizer/vocab.json" })
            for (f in source.files) {
                assertTrue(f.name, sha.matches(f.sha256))
                assertTrue(f.name, f.size > 0)
            }
            val sumMb = source.files.sumOf { it.size } / 1e6
            assertEquals("${m.archive}: sizeMb against its files", sumMb, m.sizeMb.toDouble(), 1.0)
        }
        for (d in MODEL_CATALOG.flatMap { it.downloads }) assertTrue(d.url, sha.matches(d.sha256))
    }

    @Test fun `one catalog model comes as an archive, hashed and sized`() {
        val archived = MODEL_CATALOG.filter { it.source is ModelSource.Archive }
        assertEquals(1, archived.size)
        val source = archived.single().source as ModelSource.Archive
        assertTrue(source.size > 0)
        assertTrue(sha.matches(source.sha256))
        assertTrue(source.url, source.url.startsWith("https://github.com/k2-fsa/sherpa-onnx/releases/download/"))
        assertTrue(source.url, source.url.endsWith(".tar.bz2"))
    }

    @Test fun `the replaced models are legacy, last in the list`() {
        val legacy = MODEL_CATALOG.filter { it.legacy }
        assertTrue(legacy.isNotEmpty())
        assertEquals(legacy.map { it.archive }, MODEL_CATALOG.takeLast(legacy.size).map { it.archive })
        val offeredWhisper = MODEL_CATALOG.filter { !it.legacy && it.family == ModelFamily.WHISPER }
        assertTrue(offeredWhisper.isNotEmpty())
        assertTrue(offeredWhisper.all { it.languages == ModelLanguages.WHISPER })
        val european = MODEL_CATALOG.filter { it.languages == ModelLanguages.EUROPEAN }
        assertTrue(european.isNotEmpty())
        assertTrue(european.all { it.family == ModelFamily.NEMO_TRANSDUCER })
    }
}
