package io.github.oorgalorg.budgie

import java.io.File
import java.lang.reflect.Modifier
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.w3c.dom.Element

/** The English text of a [UiText] or a string resource, read from `strings.xml` as Android would show it. */
internal object TestStrings {
    private val file by lazy {
        DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(File("src/main/res/values/strings.xml"))
    }

    private fun elements(tag: String) =
        file.getElementsByTagName(tag).let { nodes -> List(nodes.length) { nodes.item(it) as Element } }

    private fun byId(ids: Class<*>, tag: String): Map<Int, Element> {
        val byName = elements(tag).associateBy { it.getAttribute("name") }
        return ids.fields.mapNotNull { field -> byName[field.name]?.let { field.getInt(null) to it } }.toMap()
    }

    private val strings by lazy { byId(R.string::class.java, "string") }
    private val plurals by lazy { byId(R.plurals::class.java, "plurals") }

    private fun Element.shown() = textContent.replace("\\'", "'").replace("\\\"", "\"").replace("\\n", "\n")

    fun of(id: Int): String = strings.getValue(id).shown()

    fun of(text: UiText): String = when (text) {
        is UiText.Raw -> text.text
        is UiText.Res ->
            if (text.args.isEmpty()) of(text.id)
            else of(text.id).format(*text.args.map { if (it is UiText) of(it) else it }.toTypedArray())
        is UiText.Plural -> {
            val items = plurals.getValue(text.id).getElementsByTagName("item")
            val wanted = if (text.count == 1) "one" else "other"
            List(items.length) { items.item(it) as Element }.first { it.getAttribute("quantity") == wanted }.shown().format(text.count)
        }
        is UiText.Joined -> text.parts.joinToString(text.separator, transform = ::of)
        is UiText.Language -> Translation.languageName(text.code)
    }
}

/** What an English phone shows. */
internal val UiText.shown: String get() = TestStrings.of(this)

/** The English text of a string resource. */
internal val Int.shown: String get() = TestStrings.of(this)

/** A text for a test, as it will show. */
internal fun ui(text: String): UiText = UiText.Raw(text)

/** Compares what the user reads: a [UiText], also inside a list or a data class, counts as its English text. */
internal fun assertShown(expected: Any?, actual: Any?) = assertEquals(readable(expected), readable(actual))

internal fun assertShown(message: String, expected: Any?, actual: Any?) = assertEquals(message, readable(expected), readable(actual))

private fun readable(value: Any?): Any? = when (value) {
    is UiText -> value.shown
    is List<*> -> value.map(::readable)
    is Pair<*, *> -> listOf(readable(value.first), readable(value.second))
    null, is Enum<*> -> value
    else ->
        if (value.javaClass.name.startsWith("io.github.oorgalorg.budgie."))
            value.javaClass.declaredFields.filter { !Modifier.isStatic(it.modifiers) }
                .map { it.isAccessible = true; "${it.name}=${readable(it.get(value))}" }.toString().let(value.javaClass.simpleName::plus)
        else value
}
