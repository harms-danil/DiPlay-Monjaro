package com.shilapi.xcertplay

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

// Lint does not check this library module's translations, so Settings copy is guarded here.
class SettingsTranslationsTest {
    private val res = File("src/main/res")
    private val placeholder = Regex("%\\d+\\$[sd]")

    @Test fun everySettingsStringIsTranslatedWithTheSamePlaceholders() {
        val base = strings(File(res, "values")).filterKeys { it.startsWith("settings_") }
        val locales = res.listFiles { file -> file.name.matches(Regex("values-[a-z]{2}(-r[A-Z]{2})?")) }!!
        for (locale in locales) {
            val translated = strings(locale)
            assertEquals(locale.name, emptySet<String>(), base.keys - translated.keys)
            for ((name, text) in base) {
                assertEquals("${locale.name}/$name", placeholders(text), placeholders(translated.getValue(name)))
            }
        }
    }

    @Test fun everyShortDescriptionIsShortInEveryLanguage() {
        val folders = listOf(File(res, "values")) + res.listFiles { file -> file.name.matches(Regex("values-[a-z]{2}")) }!!
        for (folder in folders) {
            val long = strings(folder).filter { (name, text) -> name.startsWith("settings_") && name.endsWith("_short") && text.length > 100 }
            assertEquals(folder.name, emptyMap<String, String>(), long)
        }
    }

    @Test fun aPercentSignThatIsNotAFormatIsMarkedAsText() {
        // "2 % steps" holds "% s", a format with a space flag: formatting the string would fail or eat an argument.
        val format = Regex("%(%|n|(\\d+\\$)?0?\\d*(\\.\\d+)?[sdfx])")
        val folders = listOf(File(res, "values")) + res.listFiles { file -> file.name.matches(Regex("values-[a-z]{2}")) }!!
        for (folder in folders) {
            val unmarked = folder.listFiles { file -> file.extension == "xml" }!!.flatMap { file ->
                val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("string")
                (0 until nodes.length).map { nodes.item(it) }
                    .filter { it.attributes.getNamedItem("formatted")?.nodeValue != "false" }
                    .filter { '%' in format.replace(it.textContent, "") }
                    .map { it.attributes.getNamedItem("name").nodeValue }
            }
            assertEquals(folder.name, emptyList<String>(), unmarked)
        }
    }

    private fun placeholders(text: String) = placeholder.findAll(text).map { it.value }.toSet()

    private fun strings(folder: File): Map<String, String> = folder.listFiles { file -> file.extension == "xml" }!!
        .flatMap { file ->
            val nodes = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file).getElementsByTagName("string")
            (0 until nodes.length).map { nodes.item(it) }.map { it.attributes.getNamedItem("name").nodeValue to it.textContent }
        }.toMap()
}
