package com.skalda.android

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class BrandHygieneTest {
    @Test
    fun repository_containsZeroForbiddenTokensOrLocalPaths() {
        var root = File(".").canonicalFile
        while (root.parentFile != null && !File(root, "settings.gradle.kts").exists()) {
            root = root.parentFile!!
        }
        val forbidden = listOf("ke" + "rno", "cla" + "ude")
        val checkedExtensions = setOf("kt", "kts", "xml", "md", "pro")

        val files = root.walkTopDown()
            .onEnter { dir -> dir.name !in setOf(".git", ".gradle", "build", "dist") }
            .filter { f ->
                f.isFile &&
                    f.extension in checkedExtensions &&
                    f.name !in setOf("local.properties", "keystore.properties", "BrandHygieneTest.kt")
            }
            .toList()

        assertTrue("Expected repository files to scan", files.size >= 40)

        val drivePathRegex = Regex("""[A-Za-z]:\\Users\\|[A-Za-z]:\\Projects\\""", RegexOption.IGNORE_CASE)

        for (f in files) {
            val rel = f.relativeTo(root).path
            val content = f.readText()
            for (tok in forbidden) {
                assertFalse("Forbidden token '$tok' in $rel", content.contains(tok, ignoreCase = true))
            }
            assertFalse("Local machine path leaked in $rel", drivePathRegex.containsMatchIn(content))
        }
    }
}
