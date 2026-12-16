package com.skalda.android

import org.junit.Assert.*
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

    private fun findRepoRoot(): File {
        var dir = File(".").canonicalFile
        while (dir.parentFile != null && !File(dir, "settings.gradle.kts").exists()) {
            dir = dir.parentFile!!
        }
        return dir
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
    fun all12Languages_haveCompleteKeysFormatArgsAndGenuineRussianTranslations() {
        val root = findRepoRoot()
        val resDir = File(root, "core-designsystem/src/main/res")
        assertTrue("Expected core-designsystem/src/main/res", resDir.exists())

        val master = parseStrings(File(resDir, "values/strings.xml"))
        assertTrue("Expected >= 140 localized string keys, got ${master.size}", master.size >= 140)

        val formatRegex = Regex("""%\d+\$[sd]""")
        val allowedIdenticalInRu = setOf(
            "app_name",
            "p2p_quick_share_button",
            "settings_subtitle_fmt",
            "editor_revision_by_fmt",
            "editor_remote_banner_fmt"
        )

        for (q in requiredQualifiers) {
            val file = File(resDir, "$q/strings.xml")
            assertTrue("Missing $q/strings.xml", file.exists())
            val localized = parseStrings(file)
            assertEquals("Key mismatch in $q", master.keys, localized.keys)
            for ((k, v) in localized) {
                assertTrue("Empty string $k in $q", v.isNotBlank())
                val masterArgs = formatRegex.findAll(master.getValue(k)).map { it.value }.sorted().toList()
                val locArgs = formatRegex.findAll(v).map { it.value }.sorted().toList()
                assertEquals("Format placeholder mismatch for $k in $q", masterArgs, locArgs)

                if (q == "values-ru" && k !in allowedIdenticalInRu) {
                    assertNotEquals(
                        "Untranslated English fallback in values-ru for key '$k': $v",
                        master.getValue(k),
                        v
                    )
                }

                // RemotePageBanner "Save copy" button must stay concise in every locale to avoid ellipsis on phones
                if (k == "p2p_save_local_copy") {
                    assertTrue(
                        "p2p_save_local_copy in $q is too long (${v.length} chars) and risks truncation: '$v'",
                        v.length <= 18
                    )
                }
            }
        }

        val ruStrings = parseStrings(File(resDir, "values-ru/strings.xml"))
        assertEquals("Без названия", ruStrings["untitled"])
        assertEquals("Сохранить копию", ruStrings["p2p_save_local_copy"])
    }

    @Test
    fun allComposeUiScreens_containZeroHardcodedEnglishTextCalls() {
        val root = findRepoRoot()
        val uiFiles = root.walkTopDown()
            .filter { f ->
                f.isFile &&
                    f.extension == "kt" &&
                    f.path.replace('\\', '/').contains("/src/main/") &&
                    (f.path.contains("feature-") || f.path.replace('\\', '/').contains("/app/src/main/"))
            }
            .toList()

        assertTrue("Expected UI Kotlin files to scan", uiFiles.size >= 8)

        // Matches Text("...") or Text(text = "...") where the literal contains >= 2 consecutive ASCII letters
        // without string interpolation `$`
        val hardcodedTextCall = Regex("""\bText\s*\(\s*(?:text\s*=\s*)?"([^"$]*[A-Za-z]{2,}[^"$]*)"""")

        for (file in uiFiles) {
            val content = file.readText()
            val match = hardcodedTextCall.find(content)
            assertNull(
                "Hardcoded English UI string found in ${file.relativeTo(root).path}: ${match?.value}",
                match
            )
            assertFalse(
                "Hardcoded createPage(\"Untitled\") found in ${file.relativeTo(root).path}",
                content.contains("""createPage("Untitled"""")
            )
        }
    }

    @Test
    fun compactDrawerAndBottomCapsule_haveZeroDuplicatedSearchOrP2PButtonsInSource() {
        val root = findRepoRoot()
        val workspaceUi = File(
            root,
            "feature-workspace/src/main/kotlin/com/skalda/feature/workspace/WorkspaceTreeAndSearchUi.kt"
        ).readText()

        // Extract Compact Drawer `WorkspaceSidebarContent` body (up to `ExpandedWorkspaceSidebar`)
        val compactDrawerSection = workspaceUi.substringBefore("fun ExpandedWorkspaceSidebar")
        assertFalse(
            "Compact Drawer must NOT contain onOpenSearch (belongs to Compact Bottom Capsule)",
            compactDrawerSection.contains("onOpenSearch")
        )
        assertFalse(
            "Compact Drawer must NOT contain onOpenP2P (belongs to Compact Bottom Capsule)",
            compactDrawerSection.contains("onOpenP2P")
        )
        assertTrue(
            "Compact Drawer must expose Trash, Appearance, and Settings in footer",
            compactDrawerSection.contains("onOpenTrash") &&
                compactDrawerSection.contains("onOpenAppearance") &&
                compactDrawerSection.contains("onOpenSettings")
        )
    }
}
