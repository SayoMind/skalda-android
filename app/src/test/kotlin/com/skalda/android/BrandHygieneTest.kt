package com.skalda.android

import org.junit.Assert.assertFalse
import org.junit.Test
import java.io.File

class BrandHygieneTest {
    @Test
    fun repository_containsZeroForbiddenTokensOrLocalPaths() {
        val root = File(".").canonicalFile.let { if (it.name == "app") it.parentFile else it }
        val forbidden = listOf("ke" + "rno", "cla" + "ude")
        val docFiles = listOf("FEATURES.md", "GEMINI.md", "DESIGN_SYSTEM_ANDROID.md", "gradle.properties", "README.md")

        for (name in docFiles) {
            val f = File(root, name)
            if (!f.exists()) continue
            val content = f.readText()
            for (tok in forbidden) {
                assertFalse("Forbidden token in $name", content.contains(tok, ignoreCase = true))
            }
            assertFalse("Absolute Windows drive path in $name", Regex("[A-Za-z]:\\\\").containsMatchIn(content))
        }
    }
}
