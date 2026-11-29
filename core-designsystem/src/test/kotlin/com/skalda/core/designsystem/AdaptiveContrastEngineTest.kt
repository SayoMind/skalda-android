package com.skalda.core.designsystem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class AdaptiveContrastEngineTest {
    @Test
    fun selectBestInk_meetsWcagAa45() {
        val darkBg = Rgb(18, 20, 26)
        val lightBg = Rgb(245, 246, 250)
        val midBg = Rgb(120, 128, 145)

        assertTrue(ColorSpace.contrastRatio(AdaptiveContrastEngine.selectBestInk(darkBg), darkBg) >= 4.5)
        assertTrue(ColorSpace.contrastRatio(AdaptiveContrastEngine.selectBestInk(lightBg), lightBg) >= 4.5)
        assertTrue(ColorSpace.contrastRatio(AdaptiveContrastEngine.selectBestInk(midBg), midBg) >= 4.5)
    }

    @Test
    fun adaptAccentForContrast_preservesHueAndMeets45() {
        val bg = Rgb(15, 17, 22)
        val original = Rgb(65, 95, 210)
        val origHue = ColorSpace.toOklch(original).h
        val adapted = AdaptiveContrastEngine.adaptAccentForContrast(original, bg, 4.5)

        assertTrue(ColorSpace.contrastRatio(adapted, bg) >= 4.5)
        val adaptedHue = ColorSpace.toOklch(adapted).h
        val hueDiff = abs(origHue - adaptedHue).let { if (it > 180) 360 - it else it }
        assertEquals("Hue should be preserved within 5 degrees", 0.0, hueDiff, 5.0)
    }
}
