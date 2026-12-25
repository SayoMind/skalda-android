package com.skalda.core.designsystem

import kotlin.math.abs

/** Six-level surface and ink ladder for Concept A ("Warm Tactile Paper & Index Stack"). */
data class ConceptASurfaceLadder(
    val windowBackdrop: Rgb,
    val windowBackdropGradientTop: Rgb,
    val windowBackdropGradientBottom: Rgb,
    val railPlateGlass: Rgb,
    val railPlateGlassAlpha: Float,
    val railPlateMatte: Rgb,
    val inactiveTabSpine: Rgb,
    val inactiveTabHover: Rgb,
    val sheet: Rgb,
    val elevatedCard: Rgb,
    val recessedWell: Rgb,
    val inkPrimary: Rgb,
    val inkSecondary: Rgb,
    val inkTertiary: Rgb,
    val borderBase: Rgb,
    val borderAlphaGlass: Float,
    val borderAlphaMatte: Float,
    val dividerAlpha: Float,
    val hoverOverlay: Rgb,
    val hoverAlpha: Float,
    val pressedAlpha: Float,
    val blockHoverAlpha: Float,
    val paperGrainOpacity: Float
)

/** One curated Concept A OKLCH accent preset with Light and Dark WCAG AA calibrated stops. */
data class ConceptAAccentPreset(
    val id: String,
    val name: String,
    val hue: Double,
    val lightChroma: Double,
    val darkChroma: Double,
    val lightFill: Rgb,
    val lightOnAccent: Rgb,
    val darkFill: Rgb,
    val darkOnAccent: Rgb
) {
    fun fillForTheme(isDark: Boolean): Rgb = if (isDark) darkFill else lightFill
    fun onAccentForTheme(isDark: Boolean): Rgb = if (isDark) darkOnAccent else lightOnAccent
}

/** Semantic P2P and collaboration status colors calibrated for Concept A Light and Dark themes. */
data class ConceptASemanticPalette(
    val live: Rgb,
    val reconnecting: Rgb,
    val offline: Rgb,
    val error: Rgb,
    val synced: Rgb
)

/** One stop in the six-color warm OKLCH Presence peer palette. */
data class ConceptAPresenceColor(
    val id: String,
    val hue: Double,
    val light: Rgb,
    val dark: Rgb
) {
    fun forTheme(isDark: Boolean): Rgb = if (isDark) dark else light
}

/** Semantic callout colors (foreground + surface tint alpha). */
data class ConceptACalloutStyle(
    val fg: Rgb,
    val bgAlpha: Float
)

/** Semantic callout set for one theme polarity. */
data class ConceptACalloutPalette(
    val info: ConceptACalloutStyle,
    val tip: ConceptACalloutStyle,
    val warning: ConceptACalloutStyle,
    val danger: ConceptACalloutStyle
)

/** Text marker highlight colors (RGBA) for one theme polarity. */
data class ConceptAMarkerPalette(
    val amber: Pair<Rgb, Float>,
    val moss: Pair<Rgb, Float>,
    val rose: Pair<Rgb, Float>
)

/** Syntax highlighting palette for code blocks. */
data class ConceptACodeSyntaxPalette(
    val keyword: Rgb,
    val function: Rgb,
    val string: Rgb,
    val number: Rgb,
    val commentOpacity: Float
)

/**
 * A page colour adapted to one theme in OKLCH: the page background, its inks, inactive tab spine & hover,
 * elevated card/banner surface, recessed code well, border tint, and accent strip — so every element on a
 * colored paper inherits the sheet's OKLCH hue with zero muddy neutral gray boxes.
 */
data class PagePalette(
    val background: Rgb,
    val text: Rgb,
    val secondaryText: Rgb,
    val inactiveTab: Rgb,
    val strip: Rgb,
    val inactiveTabHover: Rgb,
    val elevatedCard: Rgb,
    val codeWell: Rgb,
    val borderTint: Rgb
)

/** A named page colour preset (the key is stored in DB for cross-platform parity with Windows). */
data class PageColorPreset(val key: String, val seed: Rgb)

/**
 * Canonical Concept A ("Warm Tactile Paper & Index Stack") design tokens mirrored by
 * `docs/design/design-tokens.json` for 100% visual & mathematical parity across Windows and Android.
 */
object ConceptATokens {
    val Light = ConceptASurfaceLadder(
        windowBackdrop = Rgb(0xE9, 0xE2, 0xD7),
        windowBackdropGradientTop = Rgb(0xEC, 0xE5, 0xDA),
        windowBackdropGradientBottom = Rgb(0xE2, 0xD9, 0xCB),
        railPlateGlass = Rgb(0xE1, 0xD8, 0xCB),
        railPlateGlassAlpha = 0.84f,
        railPlateMatte = Rgb(0xDF, 0xD6, 0xC9),
        inactiveTabSpine = Rgb(0xF1, 0xEB, 0xE1),
        inactiveTabHover = Rgb(0xF6, 0xF1, 0xE9),
        sheet = Rgb(0xFA, 0xF7, 0xF1),
        elevatedCard = Rgb(0xF3, 0xED, 0xE3),
        recessedWell = Rgb(0xEF, 0xE8, 0xDC),
        inkPrimary = Rgb(0x24, 0x1E, 0x1A),
        inkSecondary = Rgb(0x63, 0x5A, 0x52),
        inkTertiary = Rgb(0x7B, 0x70, 0x66),
        borderBase = Rgb(0x36, 0x2A, 0x20),
        borderAlphaGlass = 0.10f,
        borderAlphaMatte = 0.14f,
        dividerAlpha = 0.10f,
        hoverOverlay = Rgb(0x36, 0x2A, 0x20),
        hoverAlpha = 0.088f,
        pressedAlpha = 0.135f,
        blockHoverAlpha = 0.052f,
        paperGrainOpacity = 0.022f
    )

    val Dark = ConceptASurfaceLadder(
        windowBackdrop = Rgb(0x14, 0x11, 0x0F),
        windowBackdropGradientTop = Rgb(0x20, 0x1A, 0x16),
        windowBackdropGradientBottom = Rgb(0x14, 0x11, 0x0F),
        railPlateGlass = Rgb(0x2A, 0x24, 0x1F),
        railPlateGlassAlpha = 0.84f,
        railPlateMatte = Rgb(0x24, 0x1F, 0x1B),
        inactiveTabSpine = Rgb(0x1D, 0x18, 0x15),
        inactiveTabHover = Rgb(0x24, 0x1E, 0x1A),
        sheet = Rgb(0x25, 0x20, 0x1C),
        elevatedCard = Rgb(0x2F, 0x29, 0x24),
        recessedWell = Rgb(0x1B, 0x17, 0x14),
        inkPrimary = Rgb(0xED, 0xE6, 0xDC),
        inkSecondary = Rgb(0xB2, 0xA8, 0x9C),
        inkTertiary = Rgb(0x96, 0x8C, 0x81),
        borderBase = Rgb(0xF5, 0xE7, 0xD4),
        borderAlphaGlass = 0.10f,
        borderAlphaMatte = 0.13f,
        dividerAlpha = 0.09f,
        hoverOverlay = Rgb(0xF5, 0xE7, 0xD4),
        hoverAlpha = 0.105f,
        pressedAlpha = 0.155f,
        blockHoverAlpha = 0.06f,
        paperGrainOpacity = 0.018f
    )

    fun forTheme(isDark: Boolean): ConceptASurfaceLadder = if (isDark) Dark else Light

    val LightSemantic = ConceptASemanticPalette(
        live = Rgb(0x2A, 0x79, 0x46),
        reconnecting = Rgb(0x94, 0x5F, 0x00),
        offline = Rgb(0x71, 0x69, 0x63),
        error = Rgb(0xB7, 0x44, 0x43),
        synced = Rgb(0x00, 0x77, 0x75)
    )

    val DarkSemantic = ConceptASemanticPalette(
        live = Rgb(0x58, 0xA5, 0x6F),
        reconnecting = Rgb(0xC5, 0x8A, 0x35),
        offline = Rgb(0x9C, 0x94, 0x8D),
        error = Rgb(0xE9, 0x71, 0x6C),
        synced = Rgb(0x31, 0xA5, 0xA1)
    )

    fun semanticForTheme(isDark: Boolean): ConceptASemanticPalette = if (isDark) DarkSemantic else LightSemantic

    /** Warm paper light ink for dark fills, and warm espresso ink for light fills. */
    val OnDarkFillInk = Rgb(0xFA, 0xF7, 0xF1)
    val OnLightFillInk = Rgb(0x1A, 0x14, 0x12)

    /** Eight curated autumn/forest stationery accents (all >= 5.1:1 WCAG AA on default paper and fill). */
    val Accents: List<ConceptAAccentPreset> = listOf(
        ConceptAAccentPreset("cranberry", "Cranberry", 18.0, 0.145, 0.132, Rgb(0xB3, 0x43, 0x4E), OnDarkFillInk, Rgb(0xDB, 0x71, 0x77), OnLightFillInk),
        ConceptAAccentPreset("rowan", "Rowan", 38.0, 0.138, 0.128, Rgb(0xAE, 0x4B, 0x2B), OnDarkFillInk, Rgb(0xD7, 0x77, 0x59), OnLightFillInk),
        ConceptAAccentPreset("ochre", "Ochre", 74.0, 0.115, 0.118, Rgb(0x91, 0x5F, 0x00), OnDarkFillInk, Rgb(0xBD, 0x87, 0x34), OnLightFillInk),
        ConceptAAccentPreset("moss", "Pine Moss", 152.0, 0.106, 0.105, Rgb(0x2E, 0x77, 0x47), OnDarkFillInk, Rgb(0x58, 0xA0, 0x6D), OnLightFillInk),
        ConceptAAccentPreset("ladoga", "Fjord Teal", 196.0, 0.102, 0.100, Rgb(0x00, 0x75, 0x77), OnDarkFillInk, Rgb(0x2A, 0xA0, 0xA1), OnLightFillInk),
        ConceptAAccentPreset("slate", "Storm Slate", 252.0, 0.110, 0.105, Rgb(0x35, 0x6C, 0xA6), OnDarkFillInk, Rgb(0x5F, 0x95, 0xCF), OnLightFillInk),
        ConceptAAccentPreset("plum", "Damson Plum", 322.0, 0.118, 0.112, Rgb(0x8D, 0x54, 0x96), OnDarkFillInk, Rgb(0xB5, 0x7D, 0xBE), OnLightFillInk),
        ConceptAAccentPreset("espresso", "Espresso", 55.0, 0.024, 0.024, Rgb(0x75, 0x66, 0x5D), OnDarkFillInk, Rgb(0x9E, 0x8E, 0x84), OnLightFillInk)
    )

    val DefaultAccent: ConceptAAccentPreset = Accents[0]

    fun findAccentPreset(idOrHex: String?): ConceptAAccentPreset? {
        val clean = idOrHex?.trim()?.takeIf { it.isNotEmpty() } ?: return null
        return Accents.firstOrNull { preset ->
            preset.id.equals(clean, ignoreCase = true) ||
                preset.lightFill.toHex().equals(clean, ignoreCase = true) ||
                preset.darkFill.toHex().equals(clean, ignoreCase = true)
        }
    }

    /** Six-color warm OKLCH Presence peer palette (all >= 4.5:1 on Concept A sheets). */
    val PresencePalette: List<ConceptAPresenceColor> = listOf(
        ConceptAPresenceColor("ochre", 74.0, Rgb(0x92, 0x60, 0x00), Rgb(0xC7, 0x8D, 0x37)),
        ConceptAPresenceColor("cranberry", 18.0, Rgb(0xAC, 0x4C, 0x53), Rgb(0xDE, 0x7C, 0x80)),
        ConceptAPresenceColor("moss", 150.0, Rgb(0x21, 0x7A, 0x3E), Rgb(0x57, 0xA9, 0x6B)),
        ConceptAPresenceColor("slate", 248.0, Rgb(0x20, 0x6E, 0xAF), Rgb(0x55, 0x9E, 0xDF)),
        ConceptAPresenceColor("plum", 316.0, Rgb(0x8B, 0x56, 0x9F), Rgb(0xBA, 0x84, 0xCF)),
        ConceptAPresenceColor("terracotta", 42.0, Rgb(0xA9, 0x51, 0x2D), Rgb(0xDB, 0x81, 0x5D))
    )

    val PresencePaletteHex: List<String> = PresencePalette.map { it.dark.toHex() }

    /**
     * Resolves a peer presence color onto [sheet] guaranteeing WCAG AA (`>= 4.5:1`) contrast.
     * Matches Concept A Presence stops when provided, or adapts any incoming peer hex in OKLCH.
     */
    fun resolvePresenceColor(rawHexOrPeerId: String, sheet: Rgb, isDark: Boolean): Rgb {
        val matched = PresencePalette.firstOrNull {
            it.light.toHex().equals(rawHexOrPeerId, ignoreCase = true) ||
                it.dark.toHex().equals(rawHexOrPeerId, ignoreCase = true)
        }
        val seed = matched?.forTheme(isDark)
            ?: Rgb.fromHex(rawHexOrPeerId)?.let { parsed ->
                // Map legacy P2P palette seeds into warm OKLCH stops while keeping hue fidelity
                val lch = ColorSpace.toOklch(parsed)
                ColorSpace.fromOklch(
                    Oklch(
                        l = if (isDark) 0.67 else 0.50,
                        c = lch.c.coerceIn(0.08, if (isDark) 0.135 else 0.145),
                        h = lch.h
                    )
                )
            }
            ?: PresencePalette[abs(rawHexOrPeerId.hashCode()) % PresencePalette.size].forTheme(isDark)
        return AdaptiveContrastEngine.adaptAccentForContrast(seed, sheet, AdaptiveContrastEngine.TEXT_RATIO)
    }

    val LightCallouts = ConceptACalloutPalette(
        info = ConceptACalloutStyle(Rgb(0x2B, 0x5F, 0x96), 0.085f),
        tip = ConceptACalloutStyle(Rgb(0x26, 0x6E, 0x43), 0.085f),
        warning = ConceptACalloutStyle(Rgb(0x8E, 0x5B, 0x08), 0.095f),
        danger = ConceptACalloutStyle(Rgb(0xB7, 0x44, 0x43), 0.095f)
    )

    val DarkCallouts = ConceptACalloutPalette(
        info = ConceptACalloutStyle(Rgb(0x7E, 0xB2, 0xE6), 0.13f),
        tip = ConceptACalloutStyle(Rgb(0x6B, 0xC4, 0x90), 0.13f),
        warning = ConceptACalloutStyle(Rgb(0xDF, 0xAD, 0x5E), 0.14f),
        danger = ConceptACalloutStyle(Rgb(0xE9, 0x71, 0x6C), 0.14f)
    )

    fun calloutsForTheme(isDark: Boolean): ConceptACalloutPalette = if (isDark) DarkCallouts else LightCallouts

    val LightMarkers = ConceptAMarkerPalette(
        amber = Rgb(218, 165, 58) to 0.25f,
        moss = Rgb(58, 146, 92) to 0.18f,
        rose = Rgb(182, 74, 84) to 0.17f
    )

    val DarkMarkers = ConceptAMarkerPalette(
        amber = Rgb(218, 168, 72) to 0.24f,
        moss = Rgb(98, 189, 136) to 0.22f,
        rose = Rgb(224, 118, 123) to 0.24f
    )

    fun markersForTheme(isDark: Boolean): ConceptAMarkerPalette = if (isDark) DarkMarkers else LightMarkers

    /** Warm stationery database select chip colors (harmonized with Concept A paper). */
    val DatabaseTagColors: Map<String, Rgb> = linkedMapOf(
        "gray" to Rgb(0x75, 0x66, 0x5D),
        "brown" to Rgb(0x9B, 0x6A, 0x49),
        "orange" to Rgb(0xB3, 0x56, 0x2D),
        "yellow" to Rgb(0x9A, 0x6C, 0x12),
        "green" to Rgb(0x2E, 0x77, 0x47),
        "blue" to Rgb(0x35, 0x6C, 0xA6),
        "purple" to Rgb(0x8D, 0x54, 0x96),
        "pink" to Rgb(0xAD, 0x46, 0x62),
        "red" to Rgb(0xB3, 0x43, 0x4E)
    )

    fun resolveDatabaseTagColor(keyOrStatus: String, surface: Rgb, isDark: Boolean): Pair<Rgb, Rgb> {
        val clean = keyOrStatus.trim().lowercase()
        val seed = DatabaseTagColors[clean] ?: when (clean) {
            "to do", "todo", "not started" -> DatabaseTagColors.getValue("gray")
            "in progress", "doing", "active" -> DatabaseTagColors.getValue("yellow")
            "done", "complete", "completed" -> DatabaseTagColors.getValue("green")
            "blocked", "urgent", "high" -> DatabaseTagColors.getValue("red")
            else -> {
                val values = DatabaseTagColors.values.toList()
                values[abs(clean.hashCode()) % values.size]
            }
        }
        val lch = ColorSpace.toOklch(seed)
        val chipBg = ColorSpace.fromOklch(
            Oklch(
                l = if (isDark) 0.34 else 0.90,
                c = lch.c.coerceAtMost(if (isDark) 0.065 else 0.055),
                h = lch.h
            )
        )
        val textSeed = AdaptiveContrastEngine.adaptAccentForContrast(seed, chipBg, AdaptiveContrastEngine.TEXT_RATIO)
        return chipBg to textSeed
    }

    val LightCodeSyntax = ConceptACodeSyntaxPalette(
        keyword = Rgb(0x9C, 0x36, 0x3F),
        function = Rgb(0x8C, 0x5B, 0x12),
        string = Rgb(0x29, 0x6E, 0x44),
        number = Rgb(0x2D, 0x5F, 0x94),
        commentOpacity = 0.78f
    )

    val DarkCodeSyntax = ConceptACodeSyntaxPalette(
        keyword = Rgb(0xE5, 0x8A, 0x8E),
        function = Rgb(0xDF, 0xB0, 0x6A),
        string = Rgb(0x79, 0xC2, 0x95),
        number = Rgb(0x89, 0xB4, 0xE2),
        commentOpacity = 0.78f
    )

    fun codeSyntaxForTheme(isDark: Boolean): ConceptACodeSyntaxPalette = if (isDark) DarkCodeSyntax else LightCodeSyntax

    /**
     * Adapts an arbitrary custom seed color in OKLCH to guarantee WCAG AA contrast (>= [minRatio])
     * against [sheet] and returns the matching high-contrast `onAccent` ink.
     * Direct port of Windows `ConceptATokens.AdaptCustomAccent`.
     */
    fun adaptCustomAccent(seed: Rgb, sheet: Rgb, isDark: Boolean, minRatio: Double = 5.0): Pair<Rgb, Rgb> {
        val lch = ColorSpace.toOklch(seed)
        val hue = if (lch.c < 0.008) 55.0 else lch.h
        val chroma = if (lch.c < 0.008) 0.022 else minOf(lch.c, if (isDark) 0.138 else 0.148)
        val target = ColorSpace.fromOklch(Oklch(if (isDark) 0.67 else 0.53, chroma, hue))
        val adapted = AdaptiveContrastEngine.adaptAccentForContrast(target, sheet, minRatio)
        var onAccent = if (ColorSpace.contrastRatio(OnDarkFillInk, adapted) >= ColorSpace.contrastRatio(OnLightFillInk, adapted)) {
            OnDarkFillInk
        } else {
            OnLightFillInk
        }
        if (ColorSpace.contrastRatio(onAccent, adapted) < AdaptiveContrastEngine.TEXT_RATIO) {
            onAccent = AdaptiveContrastEngine.selectBestInk(adapted, AdaptiveContrastEngine.TEXT_RATIO)
        }
        return adapted to onAccent
    }
}

/**
 * Page backgrounds for Concept A ("Warm Tactile Paper & Index Stack"), mirroring Windows `PageColors.cs`:
 * Default warm cotton/walnut paper + 11 OKLCH-adapted paper tones (or any custom `#RRGGBB` hex).
 */
object PageColors {
    const val DEFAULT = "default"

    val Presets: List<PageColorPreset> = listOf(
        PageColorPreset("cream", Rgb(0xF3, 0xE3, 0xC3)),     // warm parchment
        PageColorPreset("sand", Rgb(0xD9, 0xC2, 0xA0)),      // warm sand
        PageColorPreset("peach", Rgb(0xF4, 0xB8, 0x9A)),     // terracotta clay
        PageColorPreset("rose", Rgb(0xD8, 0xA0, 0xA8)),      // dusty rose
        PageColorPreset("lavender", Rgb(0xB9, 0xA8, 0xE0)),  // lavender
        PageColorPreset("sky", Rgb(0x9C, 0xC8, 0xEE)),       // nordic mist
        PageColorPreset("ocean", Rgb(0x7F, 0xB7, 0xC2)),     // deep fjord
        PageColorPreset("mint", Rgb(0xA8, 0xDC, 0xC4)),      // seafoam mint
        PageColorPreset("sage", Rgb(0xB4, 0xC7, 0xA4)),      // sage
        PageColorPreset("lemon", Rgb(0xEE, 0xE2, 0x9A)),     // warm amber
        PageColorPreset("graphite", Rgb(0x8A, 0x8D, 0x92))   // warm slate
    )

    /** A preset key or `#RRGGBB`; null for default, blank, or invalid input. */
    fun normalize(value: String?): String? {
        val v = value?.trim().orEmpty()
        if (v.isEmpty() || v.equals(DEFAULT, ignoreCase = true)) return null
        val preset = Presets.firstOrNull { it.key.equals(v, ignoreCase = true) }
        if (preset != null) return preset.key
        return Rgb.fromHex(v)?.toHex()
    }

    fun seed(value: String?): Rgb? {
        val v = normalize(value) ?: return null
        return Presets.firstOrNull { it.key.equals(v, ignoreCase = true) }?.seed ?: Rgb.fromHex(v)
    }

    /** Returns the OKLCH hue of a tinted page background, or null if default / neutral. */
    fun hueOf(value: String?): Double? {
        val s = seed(value) ?: return null
        val o = ColorSpace.toOklch(s)
        return if (o.c < 0.02) null else o.h
    }

    /** The Concept A default paper palette when no custom page background is set. */
    fun defaultPalette(isDark: Boolean): PagePalette {
        val s = ConceptATokens.forTheme(isDark)
        val accent = ConceptATokens.DefaultAccent.fillForTheme(isDark)
        return PagePalette(
            background = s.sheet,
            text = s.inkPrimary,
            secondaryText = s.inkSecondary,
            inactiveTab = s.inactiveTabSpine,
            strip = accent,
            inactiveTabHover = s.inactiveTabHover,
            elevatedCard = s.elevatedCard,
            codeWell = s.recessedWell,
            borderTint = s.borderBase
        )
    }

    /** The colours of a tinted page background for Light or Dark theme, or null for the default paper. */
    fun adapt(value: String?, isDark: Boolean): PagePalette? {
        val seed = seed(value) ?: return null
        val o = ColorSpace.toOklch(seed)
        val neutral = o.c < 0.02
        return if (!isDark) {
            val baseC = if (neutral) 0.008 else minOf(o.c * 0.42, 0.028)
            val bg = ColorSpace.fromOklch(Oklch(if (neutral) 0.946 else 0.966, baseC, o.h))
            val inactive = ColorSpace.fromOklch(Oklch(if (neutral) 0.910 else 0.932, minOf(baseC * 1.12, 0.036), o.h))
            val inactiveHover = ColorSpace.fromOklch(Oklch(if (neutral) 0.928 else 0.948, minOf(baseC * 1.06, 0.033), o.h))
            val elevatedCard = ColorSpace.fromOklch(Oklch(if (neutral) 0.916 else 0.936, minOf(baseC * 1.12, 0.035), o.h))
            val codeWell = ColorSpace.fromOklch(Oklch(if (neutral) 0.898 else 0.918, minOf(baseC * 1.10, 0.034), o.h))
            val strip = ColorSpace.fromOklch(Oklch(0.56, if (neutral) 0.015 else (o.c * 1.35).coerceIn(0.06, 0.145), o.h))
            val text = ensureContrast(
                ColorSpace.fromOklch(Oklch(0.225, minOf(baseC * 0.65, 0.016), o.h)),
                bg,
                towardDark = true,
                minRatio = 7.0
            )
            val secondary = ensureContrast(
                ColorSpace.fromOklch(Oklch(0.465, minOf(baseC * 0.75, 0.018), o.h)),
                bg,
                towardDark = true,
                minRatio = AdaptiveContrastEngine.TEXT_RATIO
            )
            val borderTint = ColorSpace.fromOklch(Oklch(0.28, minOf(baseC * 1.2, 0.026), o.h))
            PagePalette(bg, text, secondary, inactive, strip, inactiveHover, elevatedCard, codeWell, borderTint)
        } else {
            val baseC = if (neutral) 0.010 else minOf(o.c * 0.50, 0.052)
            val bg = ColorSpace.fromOklch(Oklch(if (neutral) 0.265 else 0.295, baseC, o.h))
            val inactive = ColorSpace.fromOklch(Oklch(if (neutral) 0.215 else 0.238, baseC * 0.92, o.h))
            val inactiveHover = ColorSpace.fromOklch(Oklch(if (neutral) 0.240 else 0.264, baseC * 0.96, o.h))
            val elevatedCard = ColorSpace.fromOklch(Oklch(if (neutral) 0.302 else 0.332, minOf(baseC * 1.08, 0.058), o.h))
            val codeWell = ColorSpace.fromOklch(Oklch(if (neutral) 0.205 else 0.228, baseC * 0.90, o.h))
            val strip = ColorSpace.fromOklch(Oklch(0.70, if (neutral) 0.015 else (o.c * 1.2).coerceIn(0.06, 0.13), o.h))
            val text = ensureContrast(
                ColorSpace.fromOklch(Oklch(0.922, minOf(baseC * 0.35, 0.014), o.h)),
                bg,
                towardDark = false,
                minRatio = 7.0
            )
            val secondary = ensureContrast(
                ColorSpace.fromOklch(Oklch(0.735, minOf(baseC * 0.45, 0.018), o.h)),
                bg,
                towardDark = false,
                minRatio = AdaptiveContrastEngine.TEXT_RATIO
            )
            val borderTint = ColorSpace.fromOklch(Oklch(0.92, minOf(baseC * 0.55, 0.020), o.h))
            PagePalette(bg, text, secondary, inactive, strip, inactiveHover, elevatedCard, codeWell, borderTint)
        }
    }

    private fun ensureContrast(seed: Rgb, background: Rgb, towardDark: Boolean, minRatio: Double): Rgb {
        if (ColorSpace.contrastRatio(seed, background) >= minRatio) return seed
        val orig = ColorSpace.toOklch(seed)
        var lo = if (towardDark) 0.0 else orig.l
        var hi = if (towardDark) orig.l else 1.0
        var best = if (towardDark) Rgb(0, 0, 0) else Rgb(255, 255, 255)
        repeat(24) {
            val mid = (lo + hi) * 0.5
            val candidate = ColorSpace.fromOklch(Oklch(mid, orig.c, orig.h))
            val ok = ColorSpace.contrastRatio(candidate, background) >= minRatio
            if (towardDark) {
                if (ok) {
                    best = candidate
                    lo = mid
                } else {
                    hi = mid
                }
            } else {
                if (ok) {
                    best = candidate
                    hi = mid
                } else {
                    lo = mid
                }
            }
        }
        return best
    }
}
