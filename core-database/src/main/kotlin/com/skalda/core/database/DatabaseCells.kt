package com.skalda.core.database

import com.skalda.core.model.DbProperty
import com.skalda.core.model.DbPropertyType
import com.skalda.core.model.DbSelectOption
import com.skalda.core.model.RichTextSpan
import kotlinx.serialization.json.*
import java.time.LocalDate
import java.time.LocalDateTime
import java.util.Locale

/** Typed Windows cell values with a reader for legacy Android scalar strings. */
object DatabaseCells {
    private val json = Json { ignoreUnknownKeys = true }

    fun options(property: DbProperty): List<DbSelectOption> = runCatching {
        val array = json.parseToJsonElement(property.configJson).jsonObject["options"] ?: return emptyList()
        json.decodeFromJsonElement<List<DbSelectOption>>(array)
    }.getOrDefault(emptyList())

    fun display(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return runCatching {
            when (val value = json.parseToJsonElement(raw)) {
                JsonNull -> ""
                is JsonPrimitive -> value.content
                is JsonObject -> value["start"]?.jsonPrimitive?.contentOrNull.orEmpty()
                is JsonArray -> value.joinToString(if (value.firstOrNull() is JsonObject && "t" in value.first().jsonObject) "" else ", ") {
                    when (it) {
                        is JsonObject -> (it["t"] ?: it["name"])?.jsonPrimitive?.contentOrNull.orEmpty()
                        else -> it.jsonPrimitive.content
                    }
                }
            }
        }.getOrDefault(raw)
    }

    fun date(raw: String?): LocalDate? =
        runCatching { LocalDate.parse(display(raw).substringBefore('T')) }.getOrNull()

    fun encode(type: DbPropertyType, input: String, locale: Locale, original: String? = null): String? {
        val text = input.trim()
        if (text.isEmpty()) return "null"
        return when (type) {
            DbPropertyType.TEXT -> json.encodeToString(listOf(RichTextSpan(text)))
            DbPropertyType.NUMBER -> DatabaseNumberFormat.tryParseFlexibleNumber(text, locale)
                ?.takeIf { it.isFinite() }?.let(DatabaseNumberFormat::formatJsonNumber)
            DbPropertyType.DATE -> runCatching {
                if ('T' in text) LocalDateTime.parse(text) else LocalDate.parse(text)
                val previous = original?.let { json.parseToJsonElement(it) as? JsonObject }
                buildJsonObject {
                    put("start", text)
                    put("end", previous?.get("end") ?: JsonNull)
                }.toString()
            }.getOrNull()
            DbPropertyType.CHECKBOX -> text.toBooleanStrictOrNull()?.toString()
            DbPropertyType.URL, DbPropertyType.EMAIL, DbPropertyType.PHONE,
            DbPropertyType.STATUS, DbPropertyType.SELECT -> JsonPrimitive(text).toString()
            else -> null
        }
    }
}
