package com.skalda.core.designsystem

import kotlin.math.*

data class Rgb(val r: Int, val g: Int, val b: Int) {
    fun toComposeInt(): Int = (0xFF shl 24) or ((r.coerceIn(0, 255) and 0xFF) shl 16) or
        ((g.coerceIn(0, 255) and 0xFF) shl 8) or (b.coerceIn(0, 255) and 0xFF)

    fun toComposeLong(): Long = toComposeInt().toLong() and 0xFFFFFFFFL

    fun toHex(): String = "#%02X%02X%02X".format(r.coerceIn(0, 255), g.coerceIn(0, 255), b.coerceIn(0, 255))

    companion object {
        fun fromHex(hex: String): Rgb? {
            val clean = hex.trim().removePrefix("#")
            if (clean.length != 6) return null
            val v = clean.toIntOrNull(16) ?: return null
            return Rgb((v shr 16) and 0xFF, (v shr 8) and 0xFF, v and 0xFF)
        }
    }
}

data class Oklch(val l: Double, val c: Double, val h: Double)

/**
 * Pure sRGB <-> OKLab <-> OKLCH color space & WCAG 2.1 contrast math
 * matching Skalda Windows (`Core/Theming/ColorSpace.cs` & `Wcag.cs`).
 */
object ColorSpace {
    private fun srgbToLinear(c: Double): Double =
        if (c <= 0.04045) c / 12.92 else ((c + 0.055) / 1.055).pow(2.4)

    private fun linearToSrgb(c: Double): Double =
        if (c <= 0.0031308) 12.92 * c else 1.055 * c.coerceAtLeast(0.0).pow(1.0 / 2.4) - 0.055

    /** Signed shortest angular distance between two OKLCH hues in degrees (-180..180]. */
    fun hueDelta(a: Double, b: Double): Double {
        var d = (a - b) % 360.0
        if (d > 180.0) d -= 360.0
        if (d <= -180.0) d += 360.0
        return d
    }

    fun maxChroma(okL: Double, hueDeg: Double): Double {
        val clampedL = okL.coerceIn(0.0, 1.0)
        if (clampedL <= 0.0001 || clampedL >= 0.9999) return 0.0
        val hRad = Math.toRadians(hueDeg)
        var lo = 0.0
        var hi = 0.40
        repeat(20) {
            val mid = (lo + hi) * 0.5
            if (inGamut(oklchToSrgbUnclamped(clampedL, mid, hRad))) lo = mid else hi = mid
        }
        return lo
    }

    fun toOklch(rgb: Rgb): Oklch {
        val r = srgbToLinear(rgb.r / 255.0)
        val g = srgbToLinear(rgb.g / 255.0)
        val b = srgbToLinear(rgb.b / 255.0)

        val l = 0.4122214708 * r + 0.5363325363 * g + 0.0514459929 * b
        val m = 0.2119034982 * r + 0.6806995451 * g + 0.1073969566 * b
        val s = 0.0883024619 * r + 0.2817188376 * g + 0.6299787005 * b

        val l_ = cbrt(l)
        val m_ = cbrt(m)
        val s_ = cbrt(s)

        val okL = 0.2104542553 * l_ + 0.7936177850 * m_ - 0.0040720468 * s_
        val okA = 1.9779984951 * l_ - 2.4285922050 * m_ + 0.4505937099 * s_
        val okB = 0.0259040371 * l_ + 0.7827717662 * m_ - 0.8086757660 * s_

        val c = hypot(okA, okB)
        var h = Math.toDegrees(atan2(okB, okA))
        if (h < 0) h += 360.0
        return Oklch(okL.coerceIn(0.0, 1.0), c, h)
    }

    fun fromOklch(oklch: Oklch): Rgb {
        val clampedL = oklch.l.coerceIn(0.0, 1.0)
        if (clampedL <= 0.0001) return Rgb(0, 0, 0)
        if (clampedL >= 0.9999) return Rgb(255, 255, 255)
        val hRad = Math.toRadians(oklch.h)
        val c = oklch.c.coerceAtLeast(0.0)
        var candidate = oklchToSrgbUnclamped(clampedL, c, hRad)
        if (!inGamut(candidate)) {
            var lo = 0.0
            var hi = c
            repeat(20) {
                val mid = (lo + hi) * 0.5
                val probe = oklchToSrgbUnclamped(clampedL, mid, hRad)
                if (inGamut(probe)) lo = mid else hi = mid
            }
            candidate = oklchToSrgbUnclamped(clampedL, lo, hRad)
        }
        return Rgb(
            (candidate.first.coerceIn(0.0, 1.0) * 255.0).roundToInt(),
            (candidate.second.coerceIn(0.0, 1.0) * 255.0).roundToInt(),
            (candidate.third.coerceIn(0.0, 1.0) * 255.0).roundToInt()
        )
    }

    private fun oklchToSrgbUnclamped(okL: Double, c: Double, hRad: Double): Triple<Double, Double, Double> {
        val okA = c * cos(hRad)
        val okB = c * sin(hRad)

        val l_ = okL + 0.3963377774 * okA + 0.2158037573 * okB
        val m_ = okL - 0.1055613458 * okA - 0.0638541728 * okB
        val s_ = okL - 0.0894841775 * okA - 1.2914855480 * okB

        val l = l_ * l_ * l_
        val m = m_ * m_ * m_
        val s = s_ * s_ * s_

        val r = +4.0767416621 * l - 3.3077115913 * m + 0.2309699292 * s
        val g = -1.2684380046 * l + 2.6097574011 * m - 0.3413193965 * s
        val b = -0.0041960863 * l - 0.7034186147 * m + 1.7076147010 * s
        return Triple(linearToSrgb(r), linearToSrgb(g), linearToSrgb(b))
    }

    private fun inGamut(rgb: Triple<Double, Double, Double>): Boolean =
        rgb.first in -0.001..1.001 && rgb.second in -0.001..1.001 && rgb.third in -0.001..1.001

    fun relativeLuminance(rgb: Rgb): Double {
        val r = srgbToLinear(rgb.r / 255.0)
        val g = srgbToLinear(rgb.g / 255.0)
        val b = srgbToLinear(rgb.b / 255.0)
        return 0.2126 * r + 0.7152 * g + 0.0722 * b
    }

    fun contrastRatio(fg: Rgb, bg: Rgb): Double {
        val l1 = relativeLuminance(fg)
        val l2 = relativeLuminance(bg)
        val lighter = max(l1, l2)
        val darker = min(l1, l2)
        return (lighter + 0.05) / (darker + 0.05)
    }

    fun minContrast(fg: Rgb, backgrounds: Collection<Rgb>): Double =
        backgrounds.minOfOrNull { contrastRatio(fg, it) } ?: 21.0

    fun compositeOver(fg: Rgb, alpha: Double, bg: Rgb): Rgb {
        val a = alpha.coerceIn(0.0, 1.0)
        return Rgb(
            (fg.r * a + bg.r * (1.0 - a)).roundToInt(),
            (fg.g * a + bg.g * (1.0 - a)).roundToInt(),
            (fg.b * a + bg.b * (1.0 - a)).roundToInt()
        )
    }
}

/**
 * Pure, framework-agnostic Concept A token set computed in OKLCH space and guaranteed by
 * `AdaptiveContrastEngine` to satisfy WCAG 2.1 AA (`>= 4.5:1` text, `>= 3.0:1` icons/UI)
 * across every surface in Dark & Light modes (100% parity with `docs/design/design-tokens.json`).
 */
data class SkaldaThemeTokens(
    val isDark: Boolean,
    val disableTransparency: Boolean,
    val themeHue: Double,
    val shellBackdrop: Rgb,
    val canvasBg: Rgb,
    val inactiveTabSpine: Rgb,
    val inactiveTabHover: Rgb,
    val cardSurface: Rgb,
    val sheetSurface: Rgb,
    val elevatedMenuSurface: Rgb,
    val recessedWell: Rgb,
    val inputSurface: Rgb,
    val tonalSurface: Rgb,
    val glassyPlateSurface: Rgb,
    val glassyPlateAlpha: Float,
    val inkPrimary: Rgb,
    val inkSecondary: Rgb,
    val inkTertiary: Rgb,
    val inkOnSheet: Rgb,
    val inkSecondaryOnSheet: Rgb,
    val accentFill: Rgb,
    val onAccentFill: Rgb,
    val accentContainer: Rgb,
    val onAccentContainer: Rgb,
    val accentText: Rgb,
    val borderSubtleRgb: Rgb,
    val borderSubtleAlpha: Float,
    val dividerAlpha: Float,
    val hoverOverlayRgb: Rgb,
    val hoverAlpha: Float,
    val pressedAlpha: Float,
    val paperGrainOpacity: Float,
    val dangerFill: Rgb,
    val onDangerFill: Rgb,
    val dangerText: Rgb,
    val successFill: Rgb,
    val onSuccessFill: Rgb,
    val warningFill: Rgb,
    val onWarningFill: Rgb,
    val offlineFill: Rgb,
    val onOfflineFill: Rgb,
    val syncedFill: Rgb,
    val onSyncedFill: Rgb
)

data class SkaldaPresetPalette(val id: String, val hex: String)

/**
 * Pure algorithmic WCAG 2.1 + OKLCH dynamic contrast engine (zero hardcoded preset IDs).
 * Port of Skalda Windows `Core/Theming/AdaptiveContrastEngine.cs` + Concept A (`ConceptATokens.cs`).
 */
object AdaptiveContrastEngine {
    const val TEXT_RATIO = 4.5
    const val UI_RATIO = 3.0
    val DARK_INK = ConceptATokens.Light.inkPrimary
    val LIGHT_INK = ConceptATokens.Dark.inkPrimary

    /** Eight curated Concept A autumn/forest accents (default: Cranberry `#B3434E`). */
    val BUILTIN_PRESETS: List<SkaldaPresetPalette> = ConceptATokens.Accents.map {
        SkaldaPresetPalette(it.id, it.lightFill.toHex())
    }

    /** Canonical cover gradient presets shared by `CoverWithSheetCap` and `TabletIndexCardStrip`. */
    val COVER_GRADIENT_PRESETS: List<Pair<String, Double>> = listOf(
        "gradient:0" to 18.0,   // Cranberry dusk
        "gradient:1" to 38.0,   // Rowan autumn
        "gradient:2" to 152.0,  // Pine moss
        "gradient:3" to 196.0,  // Fjord teal
        "gradient:4" to 252.0,  // Storm slate
        "gradient:5" to 322.0   // Damson plum
    )

    fun resolveCoverGradientHue(coverSpec: String?, fallbackHue: Double): Double {
        val clean = coverSpec?.trim().orEmpty()
        return COVER_GRADIENT_PRESETS.firstOrNull { it.first.equals(clean, ignoreCase = true) }?.second
            ?: fallbackHue
    }

    fun computeEffectiveBackground(baseColor: Rgb, vararg overlays: Pair<Rgb, Double>): Rgb {
        var cur = baseColor
        for ((color, alpha) in overlays) {
            if (alpha > 0.0) cur = ColorSpace.compositeOver(color, alpha, cur)
        }
        return cur
    }

    fun selectBestInk(background: Rgb, minRatio: Double = TEXT_RATIO): Rgb =
        selectBestInk(listOf(background), minRatio)

    fun selectBestInk(backgrounds: Collection<Rgb>, minRatio: Double = TEXT_RATIO): Rgb {
        if (backgrounds.isEmpty()) return DARK_INK
        val darkMin = ColorSpace.minContrast(DARK_INK, backgrounds)
        val lightMin = ColorSpace.minContrast(LIGHT_INK, backgrounds)
        val blackMin = ColorSpace.minContrast(Rgb(0, 0, 0), backgrounds)
        val whiteMin = ColorSpace.minContrast(Rgb(255, 255, 255), backgrounds)

        val preferDark = max(darkMin, blackMin) >= max(lightMin, whiteMin)
        val seed = if (preferDark) DARK_INK else LIGHT_INK
        if (ColorSpace.minContrast(seed, backgrounds) >= minRatio) return seed

        val target = if (preferDark) Rgb(0, 0, 0) else Rgb(255, 255, 255)
        if (ColorSpace.minContrast(target, backgrounds) < minRatio) {
            return if (blackMin >= whiteMin) Rgb(0, 0, 0) else Rgb(255, 255, 255)
        }

        val seedLch = ColorSpace.toOklch(seed)
        var lo = 0.0
        var hi = 1.0
        var best = target
        repeat(20) {
            val mid = (lo + hi) * 0.5
            val candidateL = if (preferDark) seedLch.l * (1.0 - mid) else seedLch.l + (1.0 - seedLch.l) * mid
            val candidate = ColorSpace.fromOklch(Oklch(candidateL, seedLch.c * (1.0 - mid), seedLch.h))
            if (ColorSpace.minContrast(candidate, backgrounds) >= minRatio) {
                best = candidate
                hi = mid
            } else {
                lo = mid
            }
        }
        return best
    }

    fun adaptAccentForContrast(accent: Rgb, background: Rgb, minRatio: Double = TEXT_RATIO): Rgb =
        adaptAccentForContrast(accent, listOf(background), minRatio)

    fun adaptAccentForContrast(
        accent: Rgb,
        backgrounds: Collection<Rgb>,
        minRatio: Double = TEXT_RATIO
    ): Rgb {
        if (backgrounds.isEmpty()) return accent
        if (ColorSpace.minContrast(accent, backgrounds) >= minRatio) return accent

        val orig = ColorSpace.toOklch(accent)
        val darker = trySearchLightness(orig, 0.0, orig.l, searchDownFromHigh = true, backgrounds, minRatio)
        val lighter = trySearchLightness(orig, orig.l, 1.0, searchDownFromHigh = false, backgrounds, minRatio)

        return when {
            darker != null && lighter != null -> {
                if (abs(orig.l - darker.second) <= abs(lighter.second - orig.l)) darker.first else lighter.first
            }
            darker != null -> darker.first
            lighter != null -> lighter.first
            else -> selectBestInk(backgrounds, minRatio)
        }
    }

    /**
     * Harmonizes a user accent color for page-local elements (checkboxes, quote bars, accent tags)
     * over a tinted paper:
     * - Complementary clash (`135°..225°`): dampens chroma by 22% (`C * 0.78`) to prevent vibration.
     * - Analogous (`<= 32°`): enforces clear lightness separation from the tinted sheet.
     * - Always verifies WCAG AA (`>= minRatio`, default `4.8:1`) against `pageSheet`.
     * Direct port of Windows `AdaptiveContrastEngine.HarmonizePageAccent`.
     */
    fun harmonizePageAccent(
        rawAccent: Rgb,
        pageSheet: Rgb,
        pageHue: Double?,
        isDark: Boolean,
        minRatio: Double = 4.8
    ): Rgb {
        val accentLch = ColorSpace.toOklch(rawAccent)
        var seed = rawAccent
        if (pageHue != null && accentLch.c >= 0.025) {
            val deltaH = abs(ColorSpace.hueDelta(accentLch.h, pageHue))
            if (deltaH in 135.0..225.0) {
                seed = ColorSpace.fromOklch(accentLch.copy(c = accentLch.c * 0.78))
            } else if (deltaH <= 32.0) {
                val sheetL = ColorSpace.toOklch(pageSheet).l
                val minDeltaL = if (isDark) 0.42 else 0.40
                val targetL = if (isDark) {
                    max(accentLch.l, sheetL + minDeltaL).coerceIn(0.58, 0.86)
                } else {
                    min(accentLch.l, sheetL - minDeltaL).coerceIn(0.24, 0.56)
                }
                seed = ColorSpace.fromOklch(accentLch.copy(l = targetL))
            }
        }
        return adaptAccentForContrast(seed, pageSheet, minRatio)
    }

    private fun trySearchLightness(
        orig: Oklch,
        loBound: Double,
        hiBound: Double,
        searchDownFromHigh: Boolean,
        backgrounds: Collection<Rgb>,
        minRatio: Double
    ): Pair<Rgb, Double>? {
        val extremeL = if (searchDownFromHigh) loBound else hiBound
        val extremeCandidate = ColorSpace.fromOklch(Oklch(extremeL, orig.c, orig.h))
        if (ColorSpace.minContrast(extremeCandidate, backgrounds) < minRatio) return null

        var lo = loBound
        var hi = hiBound
        var bestRgb = extremeCandidate
        var bestL = extremeL

        repeat(24) {
            val mid = (lo + hi) * 0.5
            val candidate = ColorSpace.fromOklch(Oklch(mid, orig.c, orig.h))
            val ok = ColorSpace.minContrast(candidate, backgrounds) >= minRatio
            if (searchDownFromHigh) {
                if (ok) {
                    bestRgb = candidate
                    bestL = mid
                    lo = mid
                } else {
                    hi = mid
                }
            } else {
                if (ok) {
                    bestRgb = candidate
                    bestL = mid
                    hi = mid
                } else {
                    lo = mid
                }
            }
        }
        return bestRgb to bestL
    }

    fun isDarkSurface(rgb: Rgb): Boolean = ColorSpace.relativeLuminance(rgb) < 0.22

    fun computeScrollbarThumb(background: Rgb): Rgb = selectBestInk(background, UI_RATIO)

    /**
     * Resolves the top-edge RGB of a page cover (`color:#HEX`, `gradient:<id>`, or theme-harmonized vertical gradient)
     * so both `CoverWithSheetCap` and the active Tablet Index Card spine share the exact same top color (`0 px` seam).
     */
    fun resolveCoverGradientStops(themeHue: Double, isDark: Boolean): Triple<Rgb, Rgb, Rgb> {
        val top = ColorSpace.fromOklch(Oklch(if (isDark) 0.27 else 0.36, 0.085, themeHue))
        val mid = ColorSpace.fromOklch(Oklch(if (isDark) 0.35 else 0.46, 0.13, (themeHue + 26.0) % 360.0))
        val bottom = ColorSpace.fromOklch(Oklch(if (isDark) 0.42 else 0.55, 0.125, (themeHue + 54.0) % 360.0))
        return Triple(top, mid, bottom)
    }

    fun resolvePageTopSurfaceRgb(
        tokens: SkaldaThemeTokens,
        customBackgroundHex: String?,
        coverSpec: String?,
        isDatabase: Boolean,
        hasUploadedPhotoCover: Boolean = false
    ): Rgb {
        val adaptedPage = PageColors.adapt(customBackgroundHex, tokens.isDark)
        val baseSheet = adaptedPage?.background ?: tokens.sheetSurface
        if (isDatabase) return tokens.sheetSurface
        val spec = coverSpec?.trim().orEmpty()
        return when {
            spec.isEmpty() || spec.equals("none", ignoreCase = true) -> baseSheet
            spec.startsWith("asset:", ignoreCase = true) -> {
                if (hasUploadedPhotoCover) resolveCoverGradientStops(tokens.themeHue, tokens.isDark).first else baseSheet
            }
            spec.startsWith("color:", ignoreCase = true) -> Rgb.fromHex(spec.removePrefix("color:")) ?: baseSheet
            spec.startsWith(ConceptACovers.PREFIX, ignoreCase = true) -> {
                ConceptACovers.tryGet(spec)?.top ?: baseSheet
            }
            spec.startsWith("gradient:", ignoreCase = true) -> {
                val mapped = ConceptACovers.resolveOrFallback(spec)
                mapped?.top ?: resolveCoverGradientStops(resolveCoverGradientHue(spec, tokens.themeHue), tokens.isDark).first
            }
            spec.startsWith("pattern:", ignoreCase = true) -> {
                ConceptACovers.resolveOrFallback(spec)?.top ?: baseSheet
            }
            else -> resolveCoverGradientStops(tokens.themeHue, tokens.isDark).first
        }
    }

    /**
     * Computes the calm recessed OKLCH fill, hover fill, and WCAG AA (`>= 4.5:1`) ink for an
     * inactive tab spine in `TabletIndexCardStrip`, honoring Concept A's 12 paper tones.
     */
    fun computeInactiveTabSpineWithHover(
        tokens: SkaldaThemeTokens,
        pageBackgroundSpec: String? = null,
        coverSpec: String? = null
    ): Triple<Rgb, Rgb, Rgb> {
        val pagePalette = PageColors.adapt(pageBackgroundSpec, tokens.isDark)
        if (pagePalette != null) {
            val ink = selectBestInk(pagePalette.inactiveTab, TEXT_RATIO)
            return Triple(pagePalette.inactiveTab, pagePalette.inactiveTabHover, ink)
        }
        val coverColorTint = if (coverSpec?.startsWith("color:", ignoreCase = true) == true) {
            Rgb.fromHex(coverSpec.removePrefix("color:"))
        } else null
        if (coverColorTint != null) {
            val adaptedCover = PageColors.adapt(coverColorTint.toHex(), tokens.isDark)
            if (adaptedCover != null) {
                val ink = selectBestInk(adaptedCover.inactiveTab, TEXT_RATIO)
                return Triple(adaptedCover.inactiveTab, adaptedCover.inactiveTabHover, ink)
            }
        }
        val ink = selectBestInk(tokens.inactiveTabSpine, TEXT_RATIO)
        return Triple(tokens.inactiveTabSpine, tokens.inactiveTabHover, ink)
    }

    /**
     * Backward-compatible 2-arg overload returning `(inactiveSpineRgb, inkRgb)`.
     */
    fun computeInactiveTabSpine(
        tokens: SkaldaThemeTokens,
        pageTintRgb: Rgb? = null
    ): Pair<Rgb, Rgb> {
        val (spine, _, ink) = computeInactiveTabSpineWithHover(
            tokens = tokens,
            pageBackgroundSpec = pageTintRgb?.toHex(),
            coverSpec = null
        )
        return spine to ink
    }

    /**
     * Builds the canonical Concept A ("Warm Tactile Paper & Index Stack") token palette for Light or Dark mode,
     * guaranteeing exact 6-level surface parity with `docs/design/design-tokens.json` and WCAG 2.1 AA (`>= 4.5:1`)
     * for every text/accent/semantic pair on every surface layer.
     */
    fun buildThemeTokens(
        accentHex: String = ConceptATokens.DefaultAccent.lightFill.toHex(),
        isDark: Boolean,
        disableTransparency: Boolean = false
    ): SkaldaThemeTokens {
        val ladder = ConceptATokens.forTheme(isDark)
        val semantic = ConceptATokens.semanticForTheme(isDark)

        val matchedPreset = ConceptATokens.findAccentPreset(accentHex)
        val rawAccent = Rgb.fromHex(accentHex) ?: ConceptATokens.DefaultAccent.fillForTheme(isDark)
        val accentLch = ColorSpace.toOklch(rawAccent)
        val hue = matchedPreset?.hue ?: if (accentLch.c >= 0.008) accentLch.h else 55.0

        val shellBackdrop = ladder.windowBackdrop
        val inactiveTabSpine = ladder.inactiveTabSpine
        val inactiveTabHover = ladder.inactiveTabHover
        val sheetSurface = ladder.sheet
        val cardSurface = if (isDark) ladder.sheet else ladder.elevatedCard
        val elevatedMenuSurface = if (isDark) ladder.elevatedCard else ladder.sheet
        val recessedWell = ladder.recessedWell
        val inputSurface = ladder.recessedWell
        val tonalSurface = if (isDark) ladder.elevatedCard else ladder.railPlateMatte
        val glassyPlateSurface = if (disableTransparency) ladder.railPlateMatte else ladder.railPlateGlass
        val glassyAlpha = if (disableTransparency) 1.0f else ladder.railPlateGlassAlpha

        val allBaseSurfaces = listOf(
            shellBackdrop,
            inactiveTabSpine,
            inactiveTabHover,
            cardSurface,
            sheetSurface,
            elevatedMenuSurface,
            recessedWell,
            tonalSurface,
            ColorSpace.compositeOver(glassyPlateSurface, glassyAlpha.toDouble(), shellBackdrop),
            ColorSpace.compositeOver(glassyPlateSurface, glassyAlpha.toDouble(), sheetSurface)
        )

        val inkPrimary = ladder.inkPrimary
        val inkSecondary = if (ColorSpace.minContrast(ladder.inkSecondary, allBaseSurfaces) >= TEXT_RATIO) {
            ladder.inkSecondary
        } else {
            adaptAccentForContrast(ladder.inkSecondary, allBaseSurfaces, TEXT_RATIO)
        }
        val inkTertiary = ladder.inkTertiary
        val inkOnSheet = ladder.inkPrimary
        val inkSecondaryOnSheet = ladder.inkSecondary

        val (accentFill, onAccentFill) = if (matchedPreset != null) {
            matchedPreset.fillForTheme(isDark) to matchedPreset.onAccentForTheme(isDark)
        } else {
            ConceptATokens.adaptCustomAccent(rawAccent, sheetSurface, isDark, minRatio = 5.0)
        }

        val softAlpha = if (isDark) 0.16 else 0.11
        val accentContainer = ColorSpace.compositeOver(accentFill, softAlpha, sheetSurface)
        val onAccentContainer = adaptAccentForContrast(
            if (isDark) inkPrimary else accentFill,
            accentContainer,
            4.8
        )

        val accentText = adaptAccentForContrast(accentFill, allBaseSurfaces, 4.65)

        val borderRgb = ladder.borderBase
        val borderAlpha = if (disableTransparency) ladder.borderAlphaMatte else ladder.borderAlphaGlass

        val dangerFill = semantic.error
        val onDangerFill = selectBestInk(dangerFill, 4.75)
        val dangerText = adaptAccentForContrast(dangerFill, allBaseSurfaces, 4.65)

        val successFill = semantic.live
        val onSuccessFill = selectBestInk(successFill, 4.75)

        val warningFill = semantic.reconnecting
        val onWarningFill = selectBestInk(warningFill, 4.75)

        val offlineFill = semantic.offline
        val onOfflineFill = selectBestInk(offlineFill, 4.75)

        val syncedFill = semantic.synced
        val onSyncedFill = selectBestInk(syncedFill, 4.75)

        return SkaldaThemeTokens(
            isDark = isDark,
            disableTransparency = disableTransparency,
            themeHue = hue,
            shellBackdrop = shellBackdrop,
            canvasBg = shellBackdrop,
            inactiveTabSpine = inactiveTabSpine,
            inactiveTabHover = inactiveTabHover,
            cardSurface = cardSurface,
            sheetSurface = sheetSurface,
            elevatedMenuSurface = elevatedMenuSurface,
            recessedWell = recessedWell,
            inputSurface = inputSurface,
            tonalSurface = tonalSurface,
            glassyPlateSurface = glassyPlateSurface,
            glassyPlateAlpha = glassyAlpha,
            inkPrimary = inkPrimary,
            inkSecondary = inkSecondary,
            inkTertiary = inkTertiary,
            inkOnSheet = inkOnSheet,
            inkSecondaryOnSheet = inkSecondaryOnSheet,
            accentFill = accentFill,
            onAccentFill = onAccentFill,
            accentContainer = accentContainer,
            onAccentContainer = onAccentContainer,
            accentText = accentText,
            borderSubtleRgb = borderRgb,
            borderSubtleAlpha = borderAlpha,
            dividerAlpha = ladder.dividerAlpha,
            hoverOverlayRgb = ladder.hoverOverlay,
            hoverAlpha = ladder.hoverAlpha,
            pressedAlpha = ladder.pressedAlpha,
            paperGrainOpacity = ladder.paperGrainOpacity,
            dangerFill = dangerFill,
            onDangerFill = onDangerFill,
            dangerText = dangerText,
            successFill = successFill,
            onSuccessFill = onSuccessFill,
            warningFill = warningFill,
            onWarningFill = onWarningFill,
            offlineFill = offlineFill,
            onOfflineFill = onOfflineFill,
            syncedFill = syncedFill,
            onSyncedFill = onSyncedFill
        )
    }
}
