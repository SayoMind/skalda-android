package com.skalda.core.designsystem

import com.skalda.core.model.InkColorRole
import org.junit.Assert.*
import org.junit.Test

class InkColorPaletteTest {

    @Test
    fun primaryInk_adaptsAutomaticallyBetweenWarmGraphiteLightAndWarmIvoryDark() {
        val lightInk = InkColorPalette.resolveStrokeRgb(
            colorRole = InkColorRole.INK_PRIMARY.wireName,
            customColorHex = null,
            isDark = false
        )
        val darkInk = InkColorPalette.resolveStrokeRgb(
            colorRole = InkColorRole.INK_PRIMARY.wireName,
            customColorHex = null,
            isDark = true
        )

        assertEquals("#241E1A", lightInk.toHex())
        assertEquals("#EDE6DC", darkInk.toHex())
        assertTrue(ColorSpace.contrastRatio(lightInk, ConceptATokens.Light.sheet) >= 12.0)
        assertTrue(ColorSpace.contrastRatio(darkInk, ConceptATokens.Dark.sheet) >= 11.0)
    }

    @Test
    fun allConceptAInkSwatches_meetWcagAAOnBothLightAndDarkPaper() {
        for (swatch in InkColorPalette.Swatches) {
            val lightRatio = ColorSpace.contrastRatio(swatch.lightRgb, ConceptATokens.Light.sheet)
            val darkRatio = ColorSpace.contrastRatio(swatch.darkRgb, ConceptATokens.Dark.sheet)
            assertTrue("Light swatch ${swatch.role} contrast $lightRatio < 4.5", lightRatio >= 4.5)
            assertTrue("Dark swatch ${swatch.role} contrast $darkRatio < 4.5", darkRatio >= 4.5)
        }
    }

    @Test
    fun customDarkHexInk_adaptsLightnessAutomaticallyOnDarkPaper() {
        val adaptedOnDark = InkColorPalette.resolveStrokeRgb(
            colorRole = InkColorRole.CUSTOM.wireName,
            customColorHex = "#1A2233",
            isDark = true,
            sheetRgb = ConceptATokens.Dark.sheet
        )
        val ratio = ColorSpace.contrastRatio(adaptedOnDark, ConceptATokens.Dark.sheet)
        assertTrue("Custom ink should adapt to >= 4.5:1 on dark sheet, got $ratio", ratio >= 4.5)
    }
}
