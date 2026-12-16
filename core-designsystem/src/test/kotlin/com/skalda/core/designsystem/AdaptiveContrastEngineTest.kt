package com.skalda.core.designsystem

import org.junit.Assert.*
import org.junit.Test
import java.io.File
import kotlin.math.abs

class AdaptiveContrastEngineTest {

    @Test
    fun selectBestInk_meetsWcagAa45() {
        val darkBg = Rgb(11, 13, 17)
        val lightBg = Rgb(245, 246, 250)
        val midBg = Rgb(120, 128, 145)

        assertTrue(ColorSpace.contrastRatio(AdaptiveContrastEngine.selectBestInk(darkBg), darkBg) >= 4.5)
        assertTrue(ColorSpace.contrastRatio(AdaptiveContrastEngine.selectBestInk(lightBg), lightBg) >= 4.5)
        assertTrue(ColorSpace.contrastRatio(AdaptiveContrastEngine.selectBestInk(midBg), midBg) >= 4.5)
    }

    @Test
    fun adaptAccentForContrast_preservesHueAndMeets45InBothDirections() {
        // Dark background -> lightened accent
        val darkBg = Rgb(15, 17, 22)
        val blue = Rgb(65, 95, 210)
        val origHue = ColorSpace.toOklch(blue).h
        val adaptedDark = AdaptiveContrastEngine.adaptAccentForContrast(blue, darkBg, 4.5)
        assertTrue(ColorSpace.contrastRatio(adaptedDark, darkBg) >= 4.5)
        val diffDark = abs(origHue - ColorSpace.toOklch(adaptedDark).h).let { if (it > 180) 360 - it else it }
        assertEquals("Hue should be preserved on dark surface", 0.0, diffDark, 6.0)

        // Light background -> darkened accent
        val lightBg = Rgb(248, 249, 252)
        val brightCyan = Rgb(76, 201, 240)
        val cyanHue = ColorSpace.toOklch(brightCyan).h
        val adaptedLight = AdaptiveContrastEngine.adaptAccentForContrast(brightCyan, lightBg, 4.5)
        assertTrue(ColorSpace.contrastRatio(adaptedLight, lightBg) >= 4.5)
        val diffLight = abs(cyanHue - ColorSpace.toOklch(adaptedLight).h).let { if (it > 180) 360 - it else it }
        assertEquals("Hue should be preserved on light surface", 0.0, diffLight, 8.0)
    }

    @Test
    fun buildThemeTokens_allPresetsAndExtremes_meetWcag45AcrossEverySurfaceInDarkAndLight() {
        val accentsToTest = AdaptiveContrastEngine.BUILTIN_PRESETS.map { it.hex } + listOf(
            "#60A5FA", "#FFFF00", "#00FF88", "#000000", "#FFFFFF", "#1E1B4B", "#DC2626"
        )

        for (hex in accentsToTest) {
            for (isDark in listOf(false, true)) {
                for (noBlur in listOf(false, true)) {
                    val t = AdaptiveContrastEngine.buildThemeTokens(hex, isDark = isDark, disableTransparency = noBlur)
                    val ctxLabel = "accent=$hex dark=$isDark noBlur=$noBlur"

                    val glassyOverCanvas = ColorSpace.compositeOver(
                        t.glassyPlateSurface,
                        t.glassyPlateAlpha.toDouble(),
                        t.canvasBg
                    )
                    val surfaces = listOf(
                        "shellBackdrop" to t.shellBackdrop,
                        "inactiveTabSpine" to t.inactiveTabSpine,
                        "cardSurface" to t.cardSurface,
                        "sheetSurface" to t.sheetSurface,
                        "elevatedMenuSurface" to t.elevatedMenuSurface,
                        "inputSurface" to t.inputSurface,
                        "tonalSurface" to t.tonalSurface,
                        "glassyPlate" to glassyOverCanvas
                    )

                    for ((surfName, surfRgb) in surfaces) {
                        val rPrimary = ColorSpace.contrastRatio(t.inkPrimary, surfRgb)
                        val rSecondary = ColorSpace.contrastRatio(t.inkSecondary, surfRgb)
                        val rAccent = ColorSpace.contrastRatio(t.accentText, surfRgb)
                        val rDanger = ColorSpace.contrastRatio(t.dangerText, surfRgb)

                        assertTrue("$ctxLabel inkPrimary on $surfName = $rPrimary < 4.5", rPrimary >= 4.5)
                        assertTrue("$ctxLabel inkSecondary on $surfName = $rSecondary < 4.5", rSecondary >= 4.5)
                        assertTrue("$ctxLabel accentText on $surfName = $rAccent < 4.5", rAccent >= 4.5)
                        assertTrue("$ctxLabel dangerText on $surfName = $rDanger < 4.5", rDanger >= 4.5)
                    }

                    // Primary CTA button contrast
                    val rCta = ColorSpace.contrastRatio(t.onAccentFill, t.accentFill)
                    assertTrue("$ctxLabel onAccentFill on accentFill = $rCta < 4.5", rCta >= 4.5)

                    // Active selectable pill / chip contrast
                    val rChip = ColorSpace.contrastRatio(t.onAccentContainer, t.accentContainer)
                    assertTrue("$ctxLabel onAccentContainer on accentContainer = $rChip < 4.5", rChip >= 4.5)

                    // Danger / Success / Warning badge contrast
                    assertTrue(ColorSpace.contrastRatio(t.onDangerFill, t.dangerFill) >= 4.5)
                    assertTrue(ColorSpace.contrastRatio(t.onSuccessFill, t.successFill) >= 4.5)
                    assertTrue(ColorSpace.contrastRatio(t.onWarningFill, t.warningFill) >= 4.5)

                    // Floating Sheet vs ShellBackdrop & Inactive Tab Spine OKLCH depth hierarchy
                    val lBackdrop = ColorSpace.toOklch(t.shellBackdrop).l
                    val lSpine = ColorSpace.toOklch(t.inactiveTabSpine).l
                    val lSheet = ColorSpace.toOklch(t.sheetSurface).l

                    val (computedSpineBg, computedSpineInk) = AdaptiveContrastEngine.computeInactiveTabSpine(
                        t,
                        Rgb.fromHex(hex)
                    )
                    assertTrue(
                        "$ctxLabel inactiveTabSpine ink contrast < 4.5",
                        ColorSpace.contrastRatio(computedSpineInk, computedSpineBg) >= 4.5
                    )

                    if (isDark) {
                        assertTrue(
                            "$ctxLabel dark floating ContentSheet (L=$lSheet) must be distinctly lighter than ShellBackdrop (L=$lBackdrop)",
                            lSheet - lBackdrop >= 0.065
                        )
                        assertTrue(
                            "$ctxLabel dark inactiveTabSpine (L=$lSpine) must sit strictly between ShellBackdrop and ContentSheet",
                            lSpine > lBackdrop + 0.020 && lSpine < lSheet - 0.020
                        )
                        val lumCanvas = ColorSpace.relativeLuminance(t.shellBackdrop)
                        val lumSheet = ColorSpace.relativeLuminance(t.sheetSurface)
                        val lumTonal = ColorSpace.relativeLuminance(t.tonalSurface)
                        assertTrue("$ctxLabel dark sheet must be lighter than backdrop", lumSheet > lumCanvas + 0.005)
                        assertTrue("$ctxLabel dark tonal button must be lighter than sheet", lumTonal > lumSheet + 0.008)
                    } else {
                        assertTrue(
                            "$ctxLabel light floating ContentSheet (L=$lSheet) must be distinctly lighter than ShellBackdrop (L=$lBackdrop)",
                            lSheet - lBackdrop >= 0.055
                        )
                        assertTrue(
                            "$ctxLabel light inactiveTabSpine (L=$lSpine) must sit strictly between ShellBackdrop and ContentSheet",
                            lSpine > lBackdrop + 0.015 && lSpine < lSheet - 0.015
                        )
                    }
                }
            }
        }
    }

    @Test
    fun composeScreens_containZeroHardcodedWhiteBlackOrGrayColors() {
        var root = File(".").canonicalFile
        while (root.parentFile != null && !File(root, "settings.gradle.kts").exists()) {
            root = root.parentFile!!
        }
        val uiFiles = root.walkTopDown()
            .filter { f ->
                f.isFile &&
                    f.extension == "kt" &&
                    f.path.replace('\\', '/').contains("/src/main/") &&
                    (f.path.contains("feature-") || f.path.contains("core-designsystem") || f.name == "MainActivity.kt")
            }
            .toList()

        assertTrue(uiFiles.isNotEmpty())
        val forbidden = listOf("Color.White", "Color.Black", "Color.Gray", "Color.DarkGray", "Color.LightGray")
        for (f in uiFiles) {
            val content = f.readText()
            for (tok in forbidden) {
                assertFalse(
                    "Hardcoded $tok found in ${f.relativeTo(root).path}",
                    content.contains(tok)
                )
            }
        }
    }
}
