package io.github.oorgalorg.budgie

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** The English text of a [UiText], read from `strings.xml` as Android would show it. */
internal object TestStrings {
    private val byId: Map<Int, String> by lazy {
        val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder()
            .parse(File("src/main/res/values/strings.xml")).getElementsByTagName("string")
        val byName = (0 until nodes.length).associate { nodes.item(it).attributes.getNamedItem("name").nodeValue to nodes.item(it).textContent }
        R.string::class.java.fields.mapNotNull { field -> byName[field.name]?.let { field.getInt(null) to it } }.toMap()
    }

    fun of(id: Int): String = byId.getValue(id).replace("\\'", "'").replace("\\\"", "\"").replace("\\n", "\n")

    fun of(text: UiText): String = of(text.id).format(*text.args.toTypedArray())
}
