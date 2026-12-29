package io.github.mackweb.browser.ui

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.w3c.dom.Element

/** The string resources of the ui module, read from their XML, for tests that check which words a screen uses. */
object StringResources {
    private val res = File("src/main/res")

    /** A value as Android shows it: the XML escapes undone. */
    private fun shown(text: String): String {
        val t = if (text.length > 1 && text.startsWith("\"") && text.endsWith("\"")) text.substring(1, text.length - 1) else text
        return Regex("\\\\(.)").replace(t) { when (it.groupValues[1]) { "n" -> "\n"; "t" -> "\t"; else -> it.groupValues[1] } }
    }

    /** Every `<string>` and `<plurals>` of a values folder: name to its texts by quantity ("" for a string). */
    fun of(folder: String): Map<String, Map<String, String>> {
        val out = LinkedHashMap<String, Map<String, String>>()
        val files = File(res, folder).listFiles { f -> f.extension == "xml" }.orEmpty().sortedBy { it.name }
        for (file in files) {
            val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement.childNodes
            for (i in 0 until nodes.length) {
                val e = nodes.item(i) as? Element ?: continue
                if (e.getAttribute("translatable") == "false") continue
                val texts = when (e.tagName) {
                    "string" -> mapOf("" to shown(e.textContent))
                    "plurals" -> e.getElementsByTagName("item").let { items -> (0 until items.length).map { items.item(it) as Element }.associate { it.getAttribute("quantity") to shown(it.textContent) } }
                    else -> continue
                }
                require(out.put(e.getAttribute("name"), texts) == null) { "$folder: ${e.getAttribute("name")} is defined twice" }
            }
        }
        return out
    }

    private val english by lazy { of("values") }

    /** The English words of [name]. */
    fun en(name: String): String = english.getValue(name).getValue("")
}
