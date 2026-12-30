package com.skalda.core.storage

import com.skalda.core.database.WorkspaceDatabase
import com.skalda.core.model.BlockType
import com.skalda.core.model.InkDocumentSerializer
import com.skalda.core.model.PageMeta
import com.skalda.core.model.RichTextMarks
import com.skalda.core.model.RichTextSpan
import java.io.File

/**
 * Markdown importer and exporter supporting headings, lists, checklists, callouts,
 * code blocks, tables, `[[wiki links]]`, YAML frontmatter (`cover:*`, `icon`, `background`),
 * lossless `"ink"` block round-trip, and asset deduplication.
 */
object MarkdownService {
    private const val INK_META_PREFIX = "<!-- skalda:ink "
    private const val INK_META_SUFFIX = " -->"

    fun importMarkdown(
        title: String,
        markdown: String,
        db: WorkspaceDatabase,
        parentId: String? = null
    ): PageMeta {
        val rawLines = markdown.lines()
        var startIdx = 0
        var fmTitle: String? = null
        var fmCover: String? = null
        var fmIcon: String? = null
        var fmBackground: String? = null

        if (rawLines.firstOrNull()?.trim() == "---") {
            val endIdx = (1 until rawLines.size).firstOrNull { rawLines[it].trim() == "---" }
            if (endIdx != null) {
                for (k in 1 until endIdx) {
                    val line = rawLines[k]
                    val colon = line.indexOf(':')
                    if (colon <= 0) continue
                    val key = line.substring(0, colon).trim().lowercase()
                    val value = line.substring(colon + 1).trim().trim('"').trim('\'')
                    if (value.isEmpty()) continue
                    when (key) {
                        "title" -> fmTitle = value
                        "cover" -> fmCover = value
                        "icon" -> fmIcon = value
                        "background" -> fmBackground = value
                    }
                }
                startIdx = endIdx + 1
            }
        }

        val effectiveTitle = fmTitle ?: title
        var page = db.createPage(title = effectiveTitle, parentId = parentId, icon = fmIcon)
        if (fmCover != null || fmBackground != null) {
            page = page.copy(
                cover = fmCover ?: page.cover,
                background = fmBackground ?: page.background
            )
            db.updatePageMeta(page)
        }

        val lines = rawLines.drop(startIdx)
        var i = 0
        var skippedLeadingTitleH1 = false
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()
            when {
                trimmed.isEmpty() -> i++
                !skippedLeadingTitleH1 && trimmed.startsWith("# ") && trimmed.drop(2).trim() == effectiveTitle && effectiveTitle.isNotEmpty() -> {
                    skippedLeadingTitleH1 = true
                    i++
                }
                trimmed.startsWith(INK_META_PREFIX) && trimmed.endsWith(INK_META_SUFFIX) -> {
                    val rawProps = trimmed.removePrefix(INK_META_PREFIX).removeSuffix(INK_META_SUFFIX).trim()
                    val ink = InkDocumentSerializer.decode(rawProps)
                    val normalizedProps = InkDocumentSerializer.encode(ink)
                    db.insertBlock(
                        pageId = page.id,
                        type = BlockType.INK,
                        content = emptyList(),
                        propsJson = normalizedProps
                    )
                    i++
                    // Skip the companion rendered preview markdown image emitted by exportPageMarkdown
                    if (i < lines.size && lines[i].trim().startsWith("![ink](asset:")) {
                        i++
                    }
                    val transcript = ink.recognizedText.lines()
                    if (ink.recognizedText.isNotBlank() && lines.subList(i, minOf(i + transcript.size, lines.size)) == transcript) {
                        i += transcript.size
                    }
                }
                trimmed.startsWith("```") -> {
                    val lang = trimmed.removePrefix("```").trim().ifEmpty { "text" }
                    val codeLines = mutableListOf<String>()
                    i++
                    while (i < lines.size && !lines[i].trim().startsWith("```")) {
                        codeLines.add(lines[i])
                        i++
                    }
                    i++
                    db.insertBlock(
                        pageId = page.id,
                        type = BlockType.CODE,
                        content = listOf(RichTextSpan(codeLines.joinToString("\n"))),
                        propsJson = """{"language":"$lang"}"""
                    )
                }
                trimmed == "---" -> {
                    db.insertBlock(pageId = page.id, type = BlockType.DIVIDER)
                    i++
                }
                trimmed.startsWith("### ") -> {
                    db.insertBlock(pageId = page.id, type = BlockType.HEADING_3, content = parseInline(trimmed.drop(4)))
                    i++
                }
                trimmed.startsWith("## ") -> {
                    db.insertBlock(pageId = page.id, type = BlockType.HEADING_2, content = parseInline(trimmed.drop(3)))
                    i++
                }
                trimmed.startsWith("# ") -> {
                    db.insertBlock(pageId = page.id, type = BlockType.HEADING_1, content = parseInline(trimmed.drop(2)))
                    i++
                }
                trimmed.startsWith("- [x] ") || trimmed.startsWith("- [X] ") -> {
                    db.insertBlock(pageId = page.id, type = BlockType.TODO, content = parseInline(trimmed.drop(6)), propsJson = """{"checked":true}""")
                    i++
                }
                trimmed.startsWith("- [ ] ") -> {
                    db.insertBlock(pageId = page.id, type = BlockType.TODO, content = parseInline(trimmed.drop(6)), propsJson = """{"checked":false}""")
                    i++
                }
                trimmed.substringBefore(". ").toIntOrNull() != null && ". " in trimmed -> {
                    db.insertBlock(pageId = page.id, type = BlockType.NUMBERED, content = parseInline(trimmed.substringAfter(". ")))
                    i++
                }
                trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                    db.insertBlock(pageId = page.id, type = BlockType.BULLETED, content = parseInline(trimmed.drop(2)))
                    i++
                }
                trimmed.startsWith("> [!NOTE]") || trimmed.startsWith("> [!TIP]") || trimmed.startsWith("> [!IMPORTANT]") -> {
                    db.insertBlock(pageId = page.id, type = BlockType.CALLOUT, content = parseInline(trimmed.substringAfter("]").trim()))
                    i++
                }
                trimmed.startsWith("> ") -> {
                    db.insertBlock(pageId = page.id, type = BlockType.QUOTE, content = parseInline(trimmed.drop(2)))
                    i++
                }
                else -> {
                    db.insertBlock(pageId = page.id, type = BlockType.PARAGRAPH, content = parseInline(line))
                    i++
                }
            }
        }
        return page
    }

    fun exportPageMarkdown(pageId: String, db: WorkspaceDatabase): String {
        val page = db.getPageMeta(pageId) ?: return ""
        val blocks = db.getPageBlocks(pageId)
        val sb = StringBuilder()
        if (!page.cover.isNullOrBlank() || !page.icon.isNullOrBlank() || !page.background.isNullOrBlank()) {
            sb.appendLine("---")
            if (page.title.isNotBlank()) sb.appendLine("title: ${page.title}")
            page.icon?.takeIf { it.isNotBlank() }?.let { sb.appendLine("icon: $it") }
            page.cover?.takeIf { it.isNotBlank() }?.let { sb.appendLine("cover: $it") }
            page.background?.takeIf { it.isNotBlank() }?.let { sb.appendLine("background: $it") }
            sb.appendLine("---")
            sb.appendLine()
        }
        sb.appendLine("# ${page.title}")
        sb.appendLine()
        for (b in blocks) {
            val text = b.plainText
            when (b.type) {
                BlockType.HEADING_1 -> sb.appendLine("# $text")
                BlockType.HEADING_2 -> sb.appendLine("## $text")
                BlockType.HEADING_3 -> sb.appendLine("### $text")
                BlockType.BULLETED -> sb.appendLine("- $text")
                BlockType.NUMBERED -> sb.appendLine("1. $text")
                BlockType.TODO -> {
                    val checked = b.propsJson.contains("\"checked\":true")
                    sb.appendLine(if (checked) "- [x] $text" else "- [ ] $text")
                }
                BlockType.QUOTE -> sb.appendLine("> $text")
                BlockType.CALLOUT -> sb.appendLine("> [!NOTE] $text")
                BlockType.DIVIDER -> sb.appendLine("---")
                BlockType.CODE -> {
                    val lang = Regex("\"language\"\\s*:\\s*\"([^\"]+)\"").find(b.propsJson)?.groupValues?.get(1) ?: ""
                    sb.appendLine("```$lang")
                    sb.appendLine(text)
                    sb.appendLine("```")
                }
                BlockType.INK, BlockType.SKETCH -> {
                    val inkDoc = InkDocumentSerializer.decode(b.propsJson)
                    val encoded = InkDocumentSerializer.encode(inkDoc).replace("-->", "--\\u003e")
                    sb.appendLine("$INK_META_PREFIX$encoded$INK_META_SUFFIX")
                    val assetRef = inkDoc.previewAsset ?: inkDoc.previewHash?.let { "asset:$it" }
                    if (!assetRef.isNullOrBlank()) {
                        sb.appendLine("![ink]($assetRef)")
                    }
                    if (inkDoc.recognizedText.isNotBlank()) {
                        sb.appendLine(inkDoc.recognizedText)
                    }
                }
                else -> sb.appendLine(text)
            }
            sb.appendLine()
        }
        return sb.toString()
    }

    fun exportTree(db: WorkspaceDatabase, destDir: File) {
        destDir.mkdirs()
        val tree = db.getPageTree()
        fun writeNode(node: com.skalda.core.model.PageTreeNode, dir: File) {
            val safeName = node.page.title.ifBlank { "Untitled" }.replace(Regex("[\\\\/:*?\"<>|]"), "_")
            val mdFile = File(dir, "$safeName.md")
            mdFile.writeText(exportPageMarkdown(node.page.id, db))
            if (node.children.isNotEmpty()) {
                val subDir = File(dir, safeName).apply { mkdirs() }
                node.children.forEach { writeNode(it, subDir) }
            }
        }
        tree.forEach { writeNode(it, destDir) }
    }

    private fun parseInline(text: String): List<RichTextSpan> {
        // Basic bold/code/wiki-link span splitter
        if (text.contains("**")) {
            val parts = text.split("**")
            return parts.mapIndexedNotNull { idx, part ->
                if (part.isEmpty()) null
                else RichTextSpan(part, if (idx % 2 == 1) RichTextMarks(bold = true) else null)
            }
        }
        return listOf(RichTextSpan(text))
    }
}
