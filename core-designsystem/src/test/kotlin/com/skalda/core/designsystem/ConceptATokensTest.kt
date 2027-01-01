package com.skalda.core.designsystem

import androidx.compose.ui.unit.dp
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ConceptATokensTest {

    @Test
    fun surfaceLadder_matchesDesignTokensJsonInLightAndDark() {
        // Light 6-level B5 canonical ladder
        assertEquals("#DFD8CE", ConceptATokens.Light.windowBackdrop.toHex())
        assertEquals("#FCF9F4", ConceptATokens.Light.railPlateGlass.toHex())
        assertEquals("#EFEAE1", ConceptATokens.Light.railPlateMatte.toHex())
        assertEquals("#ECE5D8", ConceptATokens.Light.inactiveTabSpine.toHex())
        assertEquals("#F5F0E8", ConceptATokens.Light.inactiveTabHover.toHex())
        assertEquals("#FAF8F3", ConceptATokens.Light.sheet.toHex())
        assertEquals("#F3EFE7", ConceptATokens.Light.elevatedCard.toHex())
        assertEquals("#ECE6DC", ConceptATokens.Light.recessedWell.toHex())
        assertEquals("#1D1B19", ConceptATokens.Light.inkPrimary.toHex())
        assertEquals("#615B53", ConceptATokens.Light.inkSecondary.toHex())
        assertEquals("#6E6860", ConceptATokens.Light.inkTertiary.toHex())

        // Dark 6-level B5 canonical ladder
        assertEquals("#0B0B0E", ConceptATokens.Dark.windowBackdrop.toHex())
        assertEquals("#2E2B27", ConceptATokens.Dark.railPlateGlass.toHex())
        assertEquals("#2F2B27", ConceptATokens.Dark.railPlateMatte.toHex())
        assertEquals("#181614", ConceptATokens.Dark.inactiveTabSpine.toHex())
        assertEquals("#201D1A", ConceptATokens.Dark.inactiveTabHover.toHex())
        assertEquals("#23211E", ConceptATokens.Dark.sheet.toHex())
        assertEquals("#312D28", ConceptATokens.Dark.elevatedCard.toHex())
        assertEquals("#171513", ConceptATokens.Dark.recessedWell.toHex())
        assertEquals("#F2EEE7", ConceptATokens.Dark.inkPrimary.toHex())
        assertEquals("#B6B0A7", ConceptATokens.Dark.inkSecondary.toHex())
        assertEquals("#9B958C", ConceptATokens.Dark.inkTertiary.toHex())

        // Synced design-tokens.json file exists and contains canonical Concept A tokens
        var root = File(".").canonicalFile
        while (root.parentFile != null && !File(root, "settings.gradle.kts").exists()) {
            root = root.parentFile!!
        }
        val tokensFile = File(root, "docs/design/design-tokens.json")
        assertTrue("Expected docs/design/design-tokens.json to exist", tokensFile.exists())
        val json = tokensFile.readText()
        listOf("#0B0B0E", "#23211E", "#FAF8F3", "#DFD8CE", "#B3434E", "#DB7177", "#9B958C").forEach { hex ->
            assertTrue("Expected $hex in docs/design/design-tokens.json", json.contains(hex, ignoreCase = true))
        }
    }

    @Test
    fun inkTertiaryAndPrimarySecondary_meetWcagAaOnDefaultSheets() {
        val lightSheet = ConceptATokens.Light.sheet
        assertTrue(ColorSpace.contrastRatio(ConceptATokens.Light.inkPrimary, lightSheet) >= 14.0)
        assertTrue(ColorSpace.contrastRatio(ConceptATokens.Light.inkSecondary, lightSheet) >= 6.0)
        assertTrue(
            "Light InkTertiary must be >= 4.5:1 on Light Sheet",
            ColorSpace.contrastRatio(ConceptATokens.Light.inkTertiary, lightSheet) >= 4.5
        )

        val darkSheet = ConceptATokens.Dark.sheet
        assertTrue(ColorSpace.contrastRatio(ConceptATokens.Dark.inkPrimary, darkSheet) >= 12.5)
        assertTrue(ColorSpace.contrastRatio(ConceptATokens.Dark.inkSecondary, darkSheet) >= 6.5)
        val darkTertiaryRatio = ColorSpace.contrastRatio(ConceptATokens.Dark.inkTertiary, darkSheet)
        assertTrue(
            "Dark InkTertiary ($darkTertiaryRatio) must be >= 4.85:1 on Dark Sheet",
            darkTertiaryRatio >= 4.85
        )
    }

    @Test
    fun curatedAccents_andAdaptCustomAccent_guaranteeWcagAaContrast() {
        assertEquals(8, ConceptATokens.Accents.size)
        assertEquals("cranberry", ConceptATokens.DefaultAccent.id)
        assertEquals("#B3434E", ConceptATokens.DefaultAccent.lightFill.toHex())
        assertEquals("#DB7177", ConceptATokens.DefaultAccent.darkFill.toHex())

        for (preset in ConceptATokens.Accents) {
            val lightOnSheet = ColorSpace.contrastRatio(preset.lightFill, ConceptATokens.Light.sheet)
            val lightOnFill = ColorSpace.contrastRatio(preset.lightOnAccent, preset.lightFill)
            assertTrue("${preset.id} light fill contrast $lightOnSheet < 5.0", lightOnSheet >= 5.0)
            assertTrue("${preset.id} light onAccent contrast $lightOnFill < 4.5", lightOnFill >= 4.5)

            val darkOnSheet = ColorSpace.contrastRatio(preset.darkFill, ConceptATokens.Dark.sheet)
            val darkOnFill = ColorSpace.contrastRatio(preset.darkOnAccent, preset.darkFill)
            assertTrue("${preset.id} dark fill contrast $darkOnSheet < 5.0", darkOnSheet >= 5.0)
            assertTrue("${preset.id} dark onAccent contrast $darkOnFill < 4.5", darkOnFill >= 4.5)
        }

        val extremeSeeds = listOf(
            Rgb(255, 255, 0),
            Rgb(0, 255, 136),
            Rgb(0, 0, 0),
            Rgb(255, 255, 255),
            Rgb(128, 128, 128),
            Rgb(76, 201, 240),
            Rgb(30, 27, 75)
        )
        for (seed in extremeSeeds) {
            for (isDark in listOf(false, true)) {
                val sheet = ConceptATokens.forTheme(isDark).sheet
                val (fill, onAccent) = ConceptATokens.adaptCustomAccent(seed, sheet, isDark)
                val rSheet = ColorSpace.contrastRatio(fill, sheet)
                val rFill = ColorSpace.contrastRatio(onAccent, fill)
                assertTrue("adaptCustomAccent(${seed.toHex()}, dark=$isDark) on sheet = $rSheet < 4.5", rSheet >= 4.5)
                assertTrue("adaptCustomAccent(${seed.toHex()}, dark=$isDark) onAccent = $rFill < 4.5", rFill >= 4.5)
            }
        }
    }

    @Test
    fun twelvePaperTones_andHarmonizePageAccent_meetContrastAndMonolithicSpineParity() {
        assertEquals(11, PageColors.Presets.size)
        val keys = listOf<String?>(null) + PageColors.Presets.map { it.key }

        for (isDark in listOf(false, true)) {
            val tokens = AdaptiveContrastEngine.buildThemeTokens(
                accentHex = ConceptATokens.DefaultAccent.lightFill.toHex(),
                isDark = isDark
            )
            for (key in keys) {
                val pal = if (key == null) PageColors.defaultPalette(isDark) else PageColors.adapt(key, isDark)!!
                val label = "paper=${key ?: "default"} dark=$isDark"

                assertTrue("$label text < 7.0", ColorSpace.contrastRatio(pal.text, pal.background) >= 7.0)
                assertTrue("$label secondary < 4.5", ColorSpace.contrastRatio(pal.secondaryText, pal.background) >= 4.5)

                // Monolithic active spine parity: active coverless tab matches ContentSheet byte-for-byte
                val activeTop = AdaptiveContrastEngine.resolvePageTopSurfaceRgb(
                    tokens = tokens,
                    customBackgroundHex = key,
                    coverSpec = null,
                    isDatabase = false
                )
                assertEquals("$label active spine must equal sheet background", pal.background, activeTop)

                // Inactive tab spine + hover parity
                val (inactiveSpine, inactiveHover, inactiveInk) =
                    AdaptiveContrastEngine.computeInactiveTabSpineWithHover(tokens, pageBackgroundSpec = key)
                assertEquals("$label inactive spine mismatch", pal.inactiveTab, inactiveSpine)
                assertEquals("$label inactive hover mismatch", pal.inactiveTabHover, inactiveHover)
                assertTrue("$label inactive ink < 4.5", ColorSpace.contrastRatio(inactiveInk, inactiveSpine) >= 4.5)

                // Harmonize every Concept A accent onto every tinted sheet
                val pageHue = PageColors.hueOf(key)
                for (accent in ConceptATokens.Accents) {
                    val harmonized = AdaptiveContrastEngine.harmonizePageAccent(
                        rawAccent = accent.fillForTheme(isDark),
                        pageSheet = pal.background,
                        pageHue = pageHue,
                        isDark = isDark
                    )
                    val ratio = ColorSpace.contrastRatio(harmonized, pal.background)
                    assertTrue("$label accent=${accent.id} harmonized contrast $ratio < 4.5", ratio >= 4.5)
                }
            }
        }
    }

    @Test
    fun semanticP2pPresenceAndDatabaseTags_meetWcagAa() {
        for (isDark in listOf(false, true)) {
            val sheet = ConceptATokens.forTheme(isDark).sheet
            val sem = ConceptATokens.semanticForTheme(isDark)
            listOf(
                "live" to sem.live,
                "reconnecting" to sem.reconnecting,
                "offline" to sem.offline,
                "error" to sem.error,
                "synced" to sem.synced
            ).forEach { (name, color) ->
                val ratio = ColorSpace.contrastRatio(color, sheet)
                assertTrue("Semantic $name (dark=$isDark) ratio $ratio < 4.5 on sheet", ratio >= 4.5)
            }

            assertEquals(6, ConceptATokens.PresencePalette.size)
            for (p in ConceptATokens.PresencePalette) {
                val resolved = ConceptATokens.resolvePresenceColor(p.forTheme(isDark).toHex(), sheet, isDark)
                assertTrue(
                    "Presence ${p.id} (dark=$isDark) contrast < 4.5 on sheet",
                    ColorSpace.contrastRatio(resolved, sheet) >= 4.5
                )
            }

            for (tagKey in ConceptATokens.DatabaseTagColors.keys) {
                val (chipBg, chipFg) = ConceptATokens.resolveDatabaseTagColor(tagKey, sheet, isDark)
                assertTrue(
                    "DB tag $tagKey (dark=$isDark) contrast < 4.5",
                    ColorSpace.contrastRatio(chipFg, chipBg) >= 4.5
                )
            }
        }
    }

    @Test
    fun concentricInnerRadius_enforcesFormulaAnd4DpFloor() {
        assertEquals(6.dp, concentricInnerRadius(10.dp, 4.dp))
        assertEquals(12.dp, concentricInnerRadius(20.dp, 8.dp))
        assertEquals(14.dp, concentricInnerRadius(26.dp, 12.dp))
        assertEquals(24.dp, concentricInnerRadius(30.dp, 6.dp))
        assertEquals(18.dp, concentricInnerRadius(24.dp, 6.dp))
        assertEquals(4.dp, concentricInnerRadius(8.dp, 6.dp))
        assertEquals(4.dp, concentricInnerRadius(6.dp, 12.dp))
        assertEquals(11.dp, TabletIndexCardGeometry.concentricInnerRadius(16.dp, 5.dp))
    }

    @Test
    fun disableTransparency_switchesGlassyPlateTo100PercentOpaqueMatte() {
        for (isDark in listOf(false, true)) {
            val glass = AdaptiveContrastEngine.buildThemeTokens(isDark = isDark, disableTransparency = false)
            val matte = AdaptiveContrastEngine.buildThemeTokens(isDark = isDark, disableTransparency = true)
            assertEquals(0.85f, glass.glassyPlateAlpha, 0.001f)
            assertEquals(1.0f, matte.glassyPlateAlpha, 0.001f)
            assertEquals(ConceptATokens.forTheme(isDark).railPlateGlass, glass.glassyPlateSurface)
            assertEquals(ConceptATokens.forTheme(isDark).railPlateMatte, matte.glassyPlateSurface)
            assertTrue(matte.borderSubtleAlpha > glass.borderSubtleAlpha)
        }
    }
}
