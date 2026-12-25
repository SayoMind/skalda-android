package com.skalda.core.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

enum class BlockType(val wireName: String) {
    PARAGRAPH("paragraph"),
    HEADING_1("heading_1"),
    HEADING_2("heading_2"),
    HEADING_3("heading_3"),
    BULLETED("bulleted"),
    NUMBERED("numbered"),
    TODO("todo"),
    TOGGLE("toggle"),
    TOGGLE_HEADING_1("toggle_heading_1"),
    TOGGLE_HEADING_2("toggle_heading_2"),
    TOGGLE_HEADING_3("toggle_heading_3"),
    QUOTE("quote"),
    CALLOUT("callout"),
    DIVIDER("divider"),
    TOC("toc"),
    CODE("code"),
    TABLE("table"),
    TABLE_ROW("table_row"),
    IMAGE("image"),
    FILE("file"),
    BOOKMARK("bookmark"),
    EQUATION("equation"),
    SYNCED_SOURCE("synced_source"),
    SYNCED_REF("synced_ref"),
    PAGE("page"),
    DATABASE("database"),
    LINKED_VIEW("linked_view"),
    COLUMN_LIST("column_list"),
    COLUMN("column"),
    LINK_TO_PAGE("link_to_page"),
    SKETCH("sketch"),
    INK("ink");

    val isPageLike: Boolean get() = this == PAGE || this == DATABASE

    companion object {
        fun fromWire(value: String): BlockType =
            entries.firstOrNull { it.wireName == value } ?: PARAGRAPH
    }
}

@Serializable
data class RichTextMarks(
    @SerialName("b") val bold: Boolean = false,
    @SerialName("i") val italic: Boolean = false,
    @SerialName("u") val underline: Boolean = false,
    @SerialName("s") val strikethrough: Boolean = false,
    @SerialName("code") val code: Boolean = false,
    @SerialName("color") val color: String? = null,
    @SerialName("bg") val background: String? = null,
    @SerialName("link") val link: String? = null
)

@Serializable
data class RichTextSpan(
    @SerialName("t") val text: String = "",
    @SerialName("marks") val marks: RichTextMarks? = null,
    @SerialName("mention") val mentionPageId: String? = null,
    @SerialName("date") val date: String? = null,
    @SerialName("eq") val equation: String? = null
)

@Serializable
data class BlockRecord(
    val id: String,
    val type: BlockType,
    val parentId: String? = null,
    val pageId: String? = null,
    val sortKey: String,
    val content: List<RichTextSpan> = emptyList(),
    val propsJson: String = "{}",
    val createdAt: Long,
    val updatedAt: Long,
    val deletedAt: Long? = null,
    val deletedRoot: Boolean = false
) {
    val plainText: String
        get() = content.joinToString(separator = "") { span ->
            when {
                span.mentionPageId != null -> span.text.ifEmpty { "Untitled" }
                span.equation != null -> span.equation
                else -> span.text
            }
        }
}

enum class PageFont(val wireName: String) {
    SANS("sans"),
    SERIF("serif"),
    MONO("mono");

    companion object {
        fun fromWire(value: String?): PageFont =
            entries.firstOrNull { it.wireName == value } ?: SANS
    }
}

enum class HeadingSpacing(val wireName: String) {
    COMPACT("compact"),
    STANDARD("standard"),
    SPACIOUS("spacious");

    companion object {
        fun fromWire(value: String?): HeadingSpacing =
            entries.firstOrNull { it.wireName == value } ?: STANDARD
    }
}

@Serializable
data class PageMeta(
    val id: String,
    val title: String = "",
    val icon: String? = null,
    val cover: String? = null,
    val coverOffset: Double = 0.5,
    val font: PageFont = PageFont.SANS,
    val smallText: Boolean = false,
    val fullWidth: Boolean = false,
    val locked: Boolean = false,
    val favoriteKey: String? = null,
    val background: String? = null,
    val headingSpacing: HeadingSpacing? = null
)

@Serializable
data class PageTreeNode(
    val page: PageMeta,
    val parentId: String?,
    val sortKey: String,
    val isDatabase: Boolean,
    val children: List<PageTreeNode> = emptyList()
)
