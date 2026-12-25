package com.skalda.core.designsystem

import com.skalda.core.model.InkColorRole
import com.skalda.core.model.InkPaperTemplate

/**
 * Concept A adaptive ink palette:
 * - Default primary ink (`ink_primary`) adapts automatically between warm graphite (`#241E1A`) on light paper
 *   and warm ivory (`#EDE6DC`) on dark paper so daytime handwriting reads cleanly at night and vice versa.
 * - Quick ink swatches map directly to `ConceptATokens.Accents` (`design-tokens.json`) with WCAG AA contrast.
 */
object InkColorPalette {
    data class InkSwatch(
        val role: InkColorRole,
        val lightRgb: Rgb,
        val darkRgb: Rgb
    ) {
        fun forTheme(isDark: Boolean): Rgb = if (isDark) darkRgb else lightRgb
    }

    val Swatches: List<InkSwatch> = listOf(
        InkSwatch(
            role = InkColorRole.INK_PRIMARY,
            lightRgb = ConceptATokens.Light.inkPrimary,
            darkRgb = ConceptATokens.Dark.inkPrimary
        ),
        InkSwatch(
            role = InkColorRole.CRANBERRY,
            lightRgb = ConceptATokens.findAccentPreset("cranberry")!!.lightFill,
            darkRgb = ConceptATokens.findAccentPreset("cranberry")!!.darkFill
        ),
        InkSwatch(
            role = InkColorRole.OCHRE,
            lightRgb = ConceptATokens.findAccentPreset("ochre")!!.lightFill,
            darkRgb = ConceptATokens.findAccentPreset("ochre")!!.darkFill
        ),
        InkSwatch(
            role = InkColorRole.MOSS,
            lightRgb = ConceptATokens.findAccentPreset("moss")!!.lightFill,
            darkRgb = ConceptATokens.findAccentPreset("moss")!!.darkFill
        ),
        InkSwatch(
            role = InkColorRole.SLATE,
            lightRgb = ConceptATokens.findAccentPreset("slate")!!.lightFill,
            darkRgb = ConceptATokens.findAccentPreset("slate")!!.darkFill
        ),
        InkSwatch(
            role = InkColorRole.PLUM,
            lightRgb = ConceptATokens.findAccentPreset("plum")!!.lightFill,
            darkRgb = ConceptATokens.findAccentPreset("plum")!!.darkFill
        )
    )

    /**
     * Resolves an ink stroke's display RGB color on [sheetRgb] in Light or Dark mode.
     * Semantic Concept A keys flip seamlessly between Light and Dark stops; custom HEX colors
     * adapt in OKLCH lightness when needed to maintain >= 4.5:1 legibility.
     */
    fun resolveStrokeRgb(
        colorRole: String,
        customColorHex: String?,
        isDark: Boolean,
        sheetRgb: Rgb = ConceptATokens.forTheme(isDark).sheet,
        isHighlighter: Boolean = false
    ): Rgb {
        val role = InkColorRole.fromWire(colorRole)
        val base = when (role) {
            InkColorRole.CUSTOM -> {
                val parsed = Rgb.fromHex(customColorHex.orEmpty())
                if (parsed != null) {
                    if (isHighlighter) parsed
                    else AdaptiveContrastEngine.adaptAccentForContrast(parsed, sheetRgb, AdaptiveContrastEngine.TEXT_RATIO)
                } else {
                    ConceptATokens.forTheme(isDark).inkPrimary
                }
            }
            else -> {
                val swatch = Swatches.firstOrNull { it.role == role } ?: Swatches.first()
                if (isHighlighter && role == InkColorRole.INK_PRIMARY) {
                    // Warm archival amber highlighter when primary ink is selected on highlighter tool
                    if (isDark) ConceptATokens.DarkMarkers.amber.first else ConceptATokens.LightMarkers.amber.first
                } else {
                    swatch.forTheme(isDark)
                }
            }
        }
        return base
    }

    /**
     * Delicate stationery ruling color derived from the active page's `borderTint` so
     * ruled, dotted, grid, and Cornell templates feel printed into warm paper rather than harsh chrome.
     */
    fun rulingLineColor(
        pagePalette: PagePalette,
        template: InkPaperTemplate,
        isDark: Boolean
    ): Pair<Rgb, Float> {
        val alpha = when (template) {
            InkPaperTemplate.BLANK -> 0f
            InkPaperTemplate.DOT_GRID -> if (isDark) 0.24f else 0.22f
            InkPaperTemplate.RULED -> if (isDark) 0.14f else 0.13f
            InkPaperTemplate.SQUARED_GRID -> if (isDark) 0.12f else 0.11f
            InkPaperTemplate.CORNELL -> if (isDark) 0.15f else 0.14f
        }
        return pagePalette.borderTint to alpha
    }

    /** Warm cranberry margin line for Cornell notes template. */
    fun cornellMarginColor(isDark: Boolean): Pair<Rgb, Float> {
        val cranberry = ConceptATokens.findAccentPreset("cranberry")!!.fillForTheme(isDark)
        return cranberry to if (isDark) 0.34f else 0.28f
    }
}
