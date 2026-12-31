package io.github.oorgalorg.budgie

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

class TranslatedStringsTest {
    private val res = File("src/main/res")
    private val placeholder = Regex("""%(\d\$)?[sd]|%%""")

    private fun texts(file: File): Map<String, String> {
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("*")
        return List(nodes.length) { nodes.item(it) as Element }.mapNotNull { node ->
            when (node.tagName) {
                "string" -> node.getAttribute("name")
                "item" -> (node.parentNode as Element).getAttribute("name") + "#" + node.getAttribute("quantity")
                else -> null
            }?.let { it to node.textContent }
        }.toMap()
    }

    @Test
    fun `every translation keeps the placeholders of the English text`() {
        val english = texts(File(res, "values/strings.xml"))
        val files = res.listFiles()!!.map { File(it, "strings.xml") }.filter { it.exists() && it.parentFile!!.name != "values" }
        assertTrue(files.isNotEmpty())
        for (file in files) for ((key, text) in texts(file)) {
            val source = english[key] ?: english.getValue(key.substringBefore('#') + "#other")
            val found = placeholder.findAll(text).map { it.value }.sorted().toList()
            // "One minute" and "two minutes" can be words of their own.
            if (found.isEmpty() && (key.endsWith("#one") || key.endsWith("#two"))) continue
            assertEquals("${file.parentFile!!.name} $key", placeholder.findAll(source).map { it.value }.sorted().toList(), found)
        }
    }

    @Test
    fun `every language to dictate in has a translation`() {
        val folders = mapOf("he" to "iw", "id" to "in", "yi" to "ji", "no" to "nb", "yue" to "b+yue")
        val missing = Prefs.LANGUAGES.map { it.first }.filter { it.isNotEmpty() && it != "en" }
            .filterNot { File(res, "values-${folders[it] ?: it}/strings.xml").exists() }
        assertEquals(emptyList<String>(), missing)
    }

    @Test
    fun `no const copies a resource ID`() {
        // The IDs are still 0 when Kotlin compiles, and a const keeps that 0: showing it ends the app.
        val copied = Regex("""const val \w+(: Int)?\s*=\s*(\w+\.)*M?R\.\w+\.\w+""")
        val found = File("src/main/kotlin").walk().filter { it.extension == "kt" }
            .flatMap { file -> copied.findAll(file.readText()).map { "${file.name}: ${it.value}" } }.toList()
        assertEquals(emptyList<String>(), found)
    }
}
