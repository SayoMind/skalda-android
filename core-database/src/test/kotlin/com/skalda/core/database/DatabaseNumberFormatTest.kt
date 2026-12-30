package com.skalda.core.database

import com.skalda.core.model.DbPropertyType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class DatabaseNumberFormatTest {
    private val ruLocale = Locale.forLanguageTag("ru-RU")
    private val enLocale = Locale.forLanguageTag("en-US")

    @Test
    fun tryParseFlexibleNumber_parsesRuCommaPercentAndThousands() {
        assertEquals(12.5, DatabaseNumberFormat.tryParseFlexibleNumber("12,5", ruLocale)!!, 1e-9)
        assertEquals(12.5, DatabaseNumberFormat.tryParseFlexibleNumber("12.5", ruLocale)!!, 1e-9)
        assertEquals(12.5, DatabaseNumberFormat.tryParseFlexibleNumber("12,5", enLocale)!!, 1e-9)
        assertEquals(0.5, DatabaseNumberFormat.tryParseFlexibleNumber("50%", ruLocale)!!, 1e-9)
        assertEquals(0.125, DatabaseNumberFormat.tryParseFlexibleNumber("12,5%", ruLocale)!!, 1e-9)
        assertEquals(1234.56, DatabaseNumberFormat.tryParseFlexibleNumber("1 234,56", ruLocale)!!, 1e-9)
        assertEquals(1234.56, DatabaseNumberFormat.tryParseFlexibleNumber("1\u00A0234,56 ₽", ruLocale)!!, 1e-9)
        assertEquals(1234.56, DatabaseNumberFormat.tryParseFlexibleNumber("$1,234.56", enLocale)!!, 1e-9)
        assertNull(DatabaseNumberFormat.tryParseFlexibleNumber("not-a-number", ruLocale))
        assertNull(DatabaseNumberFormat.tryParseFlexibleNumber("NaN", enLocale))
    }

    @Test
    fun formulaEngine_toNumber_usesFlexibleRuParsing() {
        val r1 = FormulaEngine.evaluate("""toNumber("12,5") * 2""", emptyMap())
        assertEquals(FormulaValue.Number(25.0), r1)

        val r2 = FormulaEngine.evaluate("""toNumber("50%") * 80""", emptyMap())
        assertEquals(FormulaValue.Number(40.0), r2)
    }

    @Test
    fun formatCalculation_keepsCountPlainEvenOnPercentOrCurrencyColumn() {
        assertEquals("5", DatabaseNumberFormat.formatCalculation(5.0, "count_all", "percent", ruLocale))
        assertEquals("3", DatabaseNumberFormat.formatCalculation(3.0, "count_values", "ruble", ruLocale))
        assertEquals("2", DatabaseNumberFormat.formatCalculation(2.0, "count_empty", "dollar", enLocale))
        assertEquals("50%", DatabaseNumberFormat.formatCalculation(0.5, "percent_not_empty", "number", enLocale))
        assertEquals("50%", DatabaseNumberFormat.formatCalculation(0.5, "sum", "percent", enLocale))
    }

    @Test
    fun windowsCellsKeepDatesNumbersAndEscapedTextTyped() {
        val date = DatabaseCells.encode(DbPropertyType.DATE, "2024-02-29", ruLocale)
        assertEquals("""{"start":"2024-02-29","end":null}""", date)
        assertEquals(29, DatabaseCells.date(date)?.dayOfMonth)
        assertNull(DatabaseCells.encode(DbPropertyType.DATE, "2025-02-29", ruLocale))
        assertEquals("12.5", DatabaseCells.encode(DbPropertyType.NUMBER, "12,5", ruLocale))
        assertEquals("0.5", DatabaseCells.encode(DbPropertyType.NUMBER, "50%", ruLocale))
        val text = "A \"quote\""
        assertEquals(text, DatabaseCells.display(DatabaseCells.encode(DbPropertyType.TEXT, text, enLocale)))
        assertEquals("legacy", DatabaseCells.display("\"legacy\""))
    }
}
