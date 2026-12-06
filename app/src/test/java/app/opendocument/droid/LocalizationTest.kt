package app.opendocument.droid

import java.io.File
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.w3c.dom.Element

/**
 * Every language has every string and plural English has. A missing one falls back to English
 * without a warning; translate-app.py fills strings but leaves plurals to hand.
 */
class LocalizationTest {

    private val res = File("src/main/res")

    private fun resources(file: File): List<Element> {
        val root =
            DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).documentElement
        val nodes = root.childNodes
        return (0 until nodes.length)
            .map { nodes.item(it) }
            .filterIsInstance<Element>()
            .filter { it.tagName == "string" || it.tagName == "plurals" }
    }

    private fun keys(file: File) =
        resources(file).map { "${it.tagName}/${it.getAttribute("name")}" }

    private val english =
        resources(File(res, "values/strings.xml"))
            .filter { it.getAttribute("translatable") != "false" }
            .map { "${it.tagName}/${it.getAttribute("name")}" }

    private val languages =
        res.listFiles { dir -> dir.name.startsWith("values-") && File(dir, "strings.xml").isFile }!!
            .sortedBy { it.name }

    @Test
    fun everyLanguageHasEveryEnglishKey() {
        assertTrue("no translations under ${res.absolutePath}", languages.size > 10)
        val missing = languages.mapNotNull { dir ->
            val have = keys(File(dir, "strings.xml")).toSet()
            (english - have).takeIf { it.isNotEmpty() }?.let { "${dir.name}: $it" }
        }
        assertEquals("missing translations", emptyList<String>(), missing)
    }

    @Test
    fun noLanguageKeepsAKeyEnglishDropped() {
        val stale = languages.mapNotNull { dir ->
            (keys(File(dir, "strings.xml")) - english.toSet())
                .takeIf { it.isNotEmpty() }
                ?.let { "${dir.name}: $it" }
        }
        assertEquals("keys English no longer has", emptyList<String>(), stale)
    }

    @Test
    fun everyPluralHasItsOtherForm() {
        val incomplete = languages.flatMap { dir ->
            resources(File(dir, "strings.xml"))
                .filter { it.tagName == "plurals" }
                .filter { plural ->
                    val items = plural.getElementsByTagName("item")
                    (0 until items.length).none {
                        (items.item(it) as Element).getAttribute("quantity") == "other"
                    }
                }
                .map { "${dir.name}: ${it.getAttribute("name")}" }
        }
        assertEquals("plurals without quantity=\"other\"", emptyList<String>(), incomplete)
    }
}
