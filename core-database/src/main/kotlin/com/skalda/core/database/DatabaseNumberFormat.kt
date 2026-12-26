package com.skalda.core.database

import java.text.DecimalFormat
import java.text.DecimalFormatSymbols
import java.util.Locale
import kotlin.math.abs

/**
 * Cross-locale number parser and display formatter matching Skalda Windows
 * (`DatabaseService.TryParseFlexibleNumber`, `DisplayFormat.Number`, and `DatabaseViewModel.CalcText`):
 * - Parses both `12,5` and `12.5` across `ru-RU` and `en-US`
 * - Handles thousands separators (`1,234.56`, `1 234,56`, `1.234,56`, NBSP / narrow NBSP)
 * - Normalizes trailing `%` (`50%` -> `0.5`, `12,5%` -> `0.125`)
 * - Strips currency symbols (`$`, `€`, `£`, `₽`, `₹`, `₩`, `¥`, `CN¥`)
 * - Formats `Count` aggregates strictly as plain numbers (never percent/currency)
 */
object DatabaseNumberFormat {
    private val countAggregates = setOf(
        "count_all", "count_values", "count_unique", "count_empty",
        "count_not_empty", "checked", "unchecked", "date_range"
    )
    private val percentAggregates = setOf(
        "percent_empty", "percent_not_empty", "percent_checked", "percent_unchecked"
    )

    fun tryParseFlexibleNumber(raw: String?, locale: Locale = Locale.getDefault()): Double? {
        if (raw.isNullOrBlank()) return null

        var s = raw.trim()
        val isPercent = s.endsWith('%')
        if (isPercent) s = s.dropLast(1).trim()

        s = s.replace("CN¥", "")
            .replace("$", "")
            .replace("€", "")
            .replace("£", "")
            .replace("₽", "")
            .replace("₹", "")
            .replace("₩", "")
            .replace("¥", "")
            .replace("\u00A0", "")
            .replace("\u202F", "")
            .replace(" ", "")
            .trim()
        if (s.isEmpty()) return null

        var commaCount = 0
        var dotCount = 0
        var lastComma = -1
        var lastDot = -1
        for (i in s.indices) {
            when (s[i]) {
                ',' -> {
                    commaCount++
                    lastComma = i
                }
                '.' -> {
                    dotCount++
                    lastDot = i
                }
            }
        }

        val normalized = when {
            commaCount > 0 && dotCount > 0 -> {
                if (lastComma > lastDot) {
                    s.replace(".", "").replace(",", ".")
                } else {
                    s.replace(",", "")
                }
            }
            commaCount > 0 -> {
                if (commaCount > 1) {
                    s.replace(",", "")
                } else {
                    val afterComma = s.substring(lastComma + 1)
                    val digitsAfter = afterComma.takeWhile { it.isDigit() }.length
                    val cultureUsesComma = DecimalFormatSymbols.getInstance(locale).decimalSeparator == ','
                    val treatAsDecimal = cultureUsesComma || digitsAfter != 3 || afterComma.length != 3
                    if (treatAsDecimal) s.replace(",", ".") else s.replace(",", "")
                }
            }
            dotCount > 1 -> s.replace(".", "")
            else -> s
        }

        val parsed = normalized.toDoubleOrNull() ?: return null
        if (!parsed.isFinite()) return null
        val result = if (isPercent) parsed / 100.0 else parsed
        return if (result.isFinite()) result else null
    }

    fun formatNumber(value: Double, format: String = "number", locale: Locale = Locale.getDefault()): String {
        if (!value.isFinite()) return ""
        val symbols = DecimalFormatSymbols.getInstance(locale)
        fun fmt(pattern: String, v: Double): String = DecimalFormat(pattern, symbols).format(v)
        fun money(symbol: String, pattern: String = "#,##0.00"): String =
            (if (value < 0) "-" else "") + symbol + fmt(pattern, abs(value))

        return when (format.lowercase(Locale.ROOT)) {
            "number_with_commas" -> fmt("#,##0.##########", value)
            "percent" -> fmt("0.##", value * 100.0) + "%"
            "dollar" -> money("$")
            "euro" -> money("€")
            "pound" -> money("£")
            "yen" -> money("¥", "#,##0")
            "ruble" -> money("₽")
            "rupee" -> money("₹")
            "won" -> money("₩", "#,##0")
            "yuan" -> money("CN¥")
            else -> fmt("0.##########", value)
        }
    }

    fun formatCalculation(
        value: Double,
        calcFunction: String?,
        propertyNumberFormat: String = "number",
        locale: Locale = Locale.getDefault()
    ): String {
        val fn = calcFunction?.lowercase(Locale.ROOT).orEmpty()
        val effectiveFormat = when {
            fn in countAggregates -> "number"
            fn in percentAggregates -> "percent"
            else -> propertyNumberFormat.ifBlank { "number" }
        }
        return formatNumber(value, effectiveFormat, locale)
    }

    fun formatJsonNumber(value: Double): String {
        if (!value.isFinite()) return "0"
        return if (value % 1.0 == 0.0 && abs(value) < 1e15) {
            value.toLong().toString()
        } else {
            value.toString()
        }
    }

    fun extractPropertyNumberFormat(configJson: String?): String {
        if (configJson.isNullOrBlank()) return "number"
        val m = Regex(""""(?:numberFormat|format)"\s*:\s*"([^"]+)"""").find(configJson)
        return m?.groupValues?.get(1)?.ifBlank { "number" } ?: "number"
    }
}
