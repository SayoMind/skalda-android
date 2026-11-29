package com.skalda.android

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import javax.xml.parsers.DocumentBuilderFactory

class LocalizationCompletenessTest {
    private val requiredQualifiers = listOf(
        "values",
        "values-ru",
        "values-ar",
        "values-de",
        "values-es",
        "values-fr",
        "values-it",
        "values-ja",
        "values-ko",
        "values-pt-rBR",
        "values-tr",
        "values-zh-rCN"
    )

    private fun findResDir(): File {
        val candidates = listOf(
            File("src/main/res"),
            File("app/src/main/res")
        )
        return candidates.first { it.exists() }
    }

    private fun parseStrings(file: File): Map<String, String> {
        val doc = DocumentBuilderFactory.newInstance().newDocumentBuilder().parse(file)
        val nodes = doc.getElementsByTagName("string")
        val map = linkedMapOf<String, String>()
        for (i in 0 until nodes.length) {
            val el = nodes.item(i)
            val name = el.attributes.getNamedItem("name")?.nodeValue ?: continue
            map[name] = el.textContent.trim()
        }
        return map
    }

    @Test
    fun all12Languages_haveCompleteKeys() {
        val resDir = findResDir()
        val master = parseStrings(File(resDir, "values/strings.xml"))
        assertTrue("Master strings.xml must not be empty", master.isNotEmpty())

        for (q in requiredQualifiers) {
            val file = File(resDir, "$q/strings.xml")
            assertTrue("Missing $q/strings.xml", file.exists())
            val localized = parseStrings(file)
            assertEquals("Key mismatch in $q", master.keys, localized.keys)
            for ((k, v) in localized) {
                assertTrue("Empty string $k in $q", v.isNotBlank())
            }
        }
    }
}
