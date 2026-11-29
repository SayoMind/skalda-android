package com.skalda.core.model

import kotlinx.serialization.Serializable

enum class DbPropertyType(val wireName: String) {
    TITLE("title"),
    TEXT("text"),
    NUMBER("number"),
    SELECT("select"),
    MULTI_SELECT("multi_select"),
    STATUS("status"),
    DATE("date"),
    CHECKBOX("checkbox"),
    URL("url"),
    EMAIL("email"),
    PHONE("phone"),
    FILES("files"),
    RELATION("relation"),
    ROLLUP("rollup"),
    FORMULA("formula"),
    CREATED_TIME("created_time"),
    LAST_EDITED_TIME("last_edited_time");

    companion object {
        fun fromWire(value: String): DbPropertyType =
            entries.firstOrNull { it.wireName == value } ?: TEXT
    }
}

enum class DbViewType(val wireName: String) {
    TABLE("table"),
    BOARD("board"),
    GALLERY("gallery"),
    LIST("list"),
    CALENDAR("calendar"),
    TIMELINE("timeline");

    companion object {
        fun fromWire(value: String): DbViewType =
            entries.firstOrNull { it.wireName == value } ?: TABLE
    }
}

@Serializable
data class DbSelectOption(
    val id: String,
    val name: String,
    val color: String = "default"
)

@Serializable
data class DbProperty(
    val id: String,
    val databaseId: String,
    val name: String,
    val type: DbPropertyType,
    val configJson: String = "{}",
    val sortKey: String
)

@Serializable
data class DbView(
    val id: String,
    val databaseId: String,
    val ownerBlockId: String? = null,
    val name: String,
    val type: DbViewType,
    val configJson: String = "{}",
    val sortKey: String
)

@Serializable
data class DbRow(
    val page: PageMeta,
    val createdAt: Long,
    val updatedAt: Long,
    val cells: Map<String, String>
)

@Serializable
data class DbTemplate(
    val id: String,
    val databaseId: String,
    val name: String,
    val payloadJson: String,
    val isDefault: Boolean = false
)

enum class FilterOperator(val wireName: String) {
    EQUALS("eq"),
    NOT_EQUALS("neq"),
    CONTAINS("contains"),
    NOT_CONTAINS("not_contains"),
    IS_EMPTY("is_empty"),
    IS_NOT_EMPTY("is_not_empty"),
    GREATER_THAN("gt"),
    LESS_THAN("lt")
}

@Serializable
data class DbFilterRule(
    val propertyId: String,
    val operator: String,
    val value: String? = null
)

@Serializable
data class DbSortRule(
    val propertyId: String,
    val descending: Boolean = false
)
