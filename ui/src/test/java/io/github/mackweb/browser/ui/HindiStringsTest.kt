package io.github.mackweb.browser.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

/** Every string a module ships has a Hindi one with the same places for names and numbers, or says it is not to be translated. */
class HindiStringsTest {
    private class Word(val texts: List<String>, val translatable: Boolean) {
        val places: Set<String> get() = texts.flatMap { t -> PLACE.findAll(t).map { it.value }.toList() }.toSet()
    }

    private val modules = File("..").listFiles().orEmpty().filter { File(it, "src/main/res/values").isDirectory }.sortedBy { it.name }

    private fun words(module: File, folder: String): Map<String, Word> {
        val found = LinkedHashMap<String, Word>()
        for (file in File(module, "src/main/res/$folder").listFiles().orEmpty().filter { it.extension == "xml" }.sortedBy { it.name }) {
            val root = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
            for (i in 0 until root.childNodes.length) {
                val e = root.childNodes.item(i) as? Element ?: continue
                if (e.tagName != "string" && e.tagName != "plurals") continue
                val items = e.getElementsByTagName("item")
                val texts = if (e.tagName == "plurals") (0 until items.length).map { items.item(it).textContent } else listOf(e.textContent)
                val name = e.tagName + "/" + e.getAttribute("name")
                assertTrue("$name is in $folder of ${module.name} twice", found.put(name, Word(texts, e.getAttribute("translatable") != "false")) == null)
            }
        }
        return found
    }

    @Test fun theModulesThatShowTextAreAllLookedAt() {
        assertTrue(modules.map { it.name }.containsAll(listOf("app", "engine-webview", "screenshare", "ui")))
    }

    @Test fun everyStringHasAHindiOne() {
        for (module in modules) {
            val english = words(module, "values").filterValues { it.translatable }
            val hindi = words(module, "values-hi")
            assertEquals("${module.name}: not in Hindi", emptySet<String>(), english.keys - hindi.keys)
            assertEquals("${module.name}: in Hindi only, or marked not to be translated", emptySet<String>(), hindi.keys - english.keys)
        }
    }

    @Test fun namesAndNumbersGoInTheSamePlaces() {
        for (module in modules) {
            val english = words(module, "values")
            for ((name, hindi) in words(module, "values-hi")) assertEquals("${module.name}: $name", english[name]?.places, hindi.places)
        }
    }

    @Test fun noPlaceIsLeftUnfilled() {
        for (module in modules) for (folder in listOf("values", "values-hi")) {
            for ((name, word) in words(module, folder)) assertTrue("${module.name} $folder $name", word.texts.none { LEFT_OVER.containsMatchIn(it) })
        }
    }

    @Test fun aPluralSaysBothForms() {
        for (module in modules) for (folder in listOf("values", "values-hi")) {
            for ((name, word) in words(module, folder)) if (name.startsWith("plurals/")) assertEquals("${module.name} $folder $name", 2, word.texts.size)
        }
    }

    private companion object {
        val PLACE = Regex("%(\\d+\\$)?[sd]")
        val LEFT_OVER = Regex("\\{(\\d+|n)\\}")
    }
}
