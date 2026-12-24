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
 * Pure, framework-agnostic token set computed in OKLCH space and guaranteed by `AdaptiveContrastEngine`
 * to satisfy WCAG 2.1 AA (`>= 4.5:1` text, `>= 3.0:1` icons/UI) across every surface in Dark & Light modes.
 */
data class SkaldaThemeTokens(
    val isDark: Boolean,
    val disableTransparency: Boolean,
    val themeHue: Double,
    val shellBackdrop: Rgb,
    val canvasBg: Rgb,
    val inactiveTabSpine: Rgb,
    val cardSurface: Rgb,
    val sheetSurface: Rgb,
    val elevatedMenuSurface: Rgb,
    val inputSurface: Rgb,
    val tonalSurface: Rgb,
    val glassyPlateSurface: Rgb,
    val glassyPlateAlpha: Float,
    val inkPrimary: Rgb,
    val inkSecondary: Rgb,
    val inkOnSheet: Rgb,
    val inkSecondaryOnSheet: Rgb,
    val accentFill: Rgb,
    val onAccentFill: Rgb,
    val accentContainer: Rgb,
    val onAccentContainer: Rgb,
    val accentText: Rgb,
    val borderSubtleRgb: Rgb,
    val borderSubtleAlpha: Float,
    val dangerFill: Rgb,
    val onDangerFill: Rgb,
    val dangerText: Rgb,
    val successFill: Rgb,
    val onSuccessFill: Rgb,
    val warningFill: Rgb,
    val onWarningFill: Rgb
)

data class SkaldaPresetPalette(val id: String, val hex: String)

/**
 * Pure algorithmic WCAG 2.1 + OKLCH dynamic contrast engine (zero hardcoded preset IDs).
 * Port of Skalda Windows `Core/Theming/AdaptiveContrastEngine.cs`.
 */
object AdaptiveContrastEngine {
    const val TEXT_RATIO = 4.5
    const val UI_RATIO = 3.0
    val DARK_INK = Rgb(22, 24, 29)
    val LIGHT_INK = Rgb(244, 245, 248)

    val BUILTIN_PRESETS = listOf(
        SkaldaPresetPalette("aurora", "#7C5CFF"),
        SkaldaPresetPalette("ocean", "#2B8CFF"),
        SkaldaPresetPalette("forest", "#3FA66B"),
        SkaldaPresetPalette("sunset", "#FF7A59"),
        SkaldaPresetPalette("rose", "#EC4899"),
        SkaldaPresetPalette("amber", "#F59E0B"),
        SkaldaPresetPalette("teal", "#0D9488"),
        SkaldaPresetPalette("graphite", "#64748B")
    )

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
     * Resolves the top-edge RGB of a page cover (`color:#HEX` or theme-harmonized vertical gradient)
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
        val customBg = customBackgroundHex?.let { Rgb.fromHex(it) }
        val baseSheet = customBg ?: tokens.sheetSurface
        if (isDatabase) return tokens.sheetSurface
        val spec = coverSpec?.trim().orEmpty()
        return when {
            spec.isEmpty() || spec.equals("none", ignoreCase = true) -> baseSheet
            spec.startsWith("asset:", ignoreCase = true) -> {
                if (hasUploadedPhotoCover) resolveCoverGradientStops(tokens.themeHue, tokens.isDark).first else baseSheet
            }
            spec.startsWith("color:", ignoreCase = true) -> Rgb.fromHex(spec.removePrefix("color:")) ?: baseSheet
            else -> resolveCoverGradientStops(tokens.themeHue, tokens.isDark).first
        }
    }

    /**
     * Computes a calm recessed OKLCH fill for an inactive tab spine in `TabletIndexCardStrip`,
     * optionally harmonized with the page's custom background/cover hue, plus WCAG AA (`>= 4.5:1`) text ink.
     */
    fun computeInactiveTabSpine(
        tokens: SkaldaThemeTokens,
        pageTintRgb: Rgb? = null
    ): Pair<Rgb, Rgb> {
        val baseLch = ColorSpace.toOklch(tokens.inactiveTabSpine)
        val spineRgb = if (pageTintRgb != null) {
            val tintLch = ColorSpace.toOklch(pageTintRgb)
            if (tintLch.c >= 0.015) {
                ColorSpace.fromOklch(
                    Oklch(
                        l = baseLch.l,
                        c = (tintLch.c * 0.22).coerceIn(baseLch.c, 0.032),
                        h = tintLch.h
                    )
                )
            } else {
                tokens.inactiveTabSpine
            }
        } else {
            tokens.inactiveTabSpine
        }
        val ink = selectBestInk(spineRgb, TEXT_RATIO)
        return spineRgb to ink
    }

    /**
     * Builds the unified One UI 9 + Skalda OKLCH token palette for Light or Dark mode,
     * guaranteeing WCAG AA (`>= 4.5:1`) for all text pairs on every surface layer
     * and crisp depth separation between `shellBackdrop` and floating `sheetSurface`.
     */
    fun buildThemeTokens(
        accentHex: String,
        isDark: Boolean,
        disableTransparency: Boolean = false
    ): SkaldaThemeTokens {
        val rawAccent = Rgb.fromHex(accentHex) ?: Rgb(79, 140, 255)
        val accentLch = ColorSpace.toOklch(rawAccent)
        val hasChroma = accentLch.c >= 0.012
        val hue = if (hasChroma) accentLch.h else 252.0
        val surfaceChroma = if (hasChroma) (accentLch.c * 0.12).coerceIn(0.007, 0.016) else 0.008

        val shellBackdrop: Rgb
        val inactiveTabSpine: Rgb
        val cardSurface: Rgb
        val sheetSurface: Rgb
        val elevatedMenuSurface: Rgb
        val inputSurface: Rgb
        val tonalSurface: Rgb
        val glassyPlateSurface: Rgb
        val glassyAlpha: Float

        if (isDark) {
            // Deep #07090D-class dark ShellBackdrop vs clearly elevated matte One UI 9.5 floating ContentSheet & tonal islands
            shellBackdrop = ColorSpace.fromOklch(Oklch(0.136, surfaceChroma * 0.85, hue))
            inactiveTabSpine = ColorSpace.fromOklch(Oklch(0.178, surfaceChroma * 0.95, hue))
            sheetSurface = ColorSpace.fromOklch(Oklch(0.218, surfaceChroma * 1.05, hue))
            cardSurface = ColorSpace.fromOklch(Oklch(0.246, surfaceChroma * 1.12, hue))
            elevatedMenuSurface = ColorSpace.fromOklch(Oklch(0.270, surfaceChroma * 1.15, hue))
            inputSurface = ColorSpace.fromOklch(Oklch(0.274, surfaceChroma * 1.15, hue))
            tonalSurface = ColorSpace.fromOklch(Oklch(0.304, (surfaceChroma * 1.45).coerceAtMost(0.024), hue))
            glassyPlateSurface = ColorSpace.fromOklch(Oklch(0.276, (surfaceChroma * 1.3).coerceAtMost(0.022), hue))
            glassyAlpha = if (disableTransparency) 1.0f else 0.90f
        } else {
            // Soft hue-tinted Light ShellBackdrop (L ~ 93.2%) vs crisp pure white floating ContentSheet & soft tonal islands
            shellBackdrop = ColorSpace.fromOklch(Oklch(0.930, surfaceChroma * 0.95, hue))
            inactiveTabSpine = ColorSpace.fromOklch(Oklch(0.962, surfaceChroma * 0.65, hue))
            sheetSurface = Rgb(255, 255, 255)
            cardSurface = Rgb(255, 255, 255)
            elevatedMenuSurface = ColorSpace.fromOklch(Oklch(0.988, surfaceChroma * 0.4, hue))
            inputSurface = ColorSpace.fromOklch(Oklch(0.942, surfaceChroma * 1.0, hue))
            tonalSurface = ColorSpace.fromOklch(Oklch(0.916, (surfaceChroma * 1.35).coerceAtMost(0.022), hue))
            glassyPlateSurface = ColorSpace.fromOklch(Oklch(0.982, surfaceChroma * 0.55, hue))
            glassyAlpha = if (disableTransparency) 1.0f else 0.90f
        }

        val allBaseSurfaces = listOf(
            shellBackdrop,
            inactiveTabSpine,
            cardSurface,
            sheetSurface,
            elevatedMenuSurface,
            inputSurface,
            tonalSurface,
            ColorSpace.compositeOver(glassyPlateSurface, glassyAlpha.toDouble(), shellBackdrop),
            ColorSpace.compositeOver(glassyPlateSurface, glassyAlpha.toDouble(), sheetSurface)
        )

        val primarySeed = if (isDark) {
            ColorSpace.fromOklch(Oklch(0.958, (surfaceChroma * 0.35).coerceAtMost(0.006), hue))
        } else {
            ColorSpace.fromOklch(Oklch(0.185, (surfaceChroma * 0.5).coerceAtMost(0.008), hue))
        }
        val inkPrimary = if (ColorSpace.minContrast(primarySeed, allBaseSurfaces) >= 7.0) {
            primarySeed
        } else {
            selectBestInk(allBaseSurfaces, 7.0)
        }

        val secondarySeed = if (isDark) {
            ColorSpace.fromOklch(Oklch(0.79, (surfaceChroma * 0.8).coerceAtMost(0.015), hue))
        } else {
            ColorSpace.fromOklch(Oklch(0.42, (surfaceChroma * 0.8).coerceAtMost(0.015), hue))
        }
        val inkSecondary = adaptAccentForContrast(secondarySeed, allBaseSurfaces, 4.75)

        val inkOnSheet = selectBestInk(sheetSurface, 7.0)
        val inkSecondaryOnSheet = adaptAccentForContrast(secondarySeed, sheetSurface, 4.75)

        val accentChroma = if (hasChroma) accentLch.c.coerceIn(0.09, 0.17) else 0.04
        val accentFill = if (isDark) {
            ColorSpace.fromOklch(Oklch(0.70, accentChroma, hue))
        } else {
            ColorSpace.fromOklch(Oklch(0.48, accentChroma, hue))
        }
        val onAccentFill = selectBestInk(accentFill, 4.8)

        val containerChroma = if (hasChroma) accentLch.c.coerceIn(0.035, 0.075) else 0.015
        val accentContainer = if (isDark) {
            ColorSpace.fromOklch(Oklch(0.325, containerChroma, hue))
        } else {
            ColorSpace.fromOklch(Oklch(0.878, containerChroma, hue))
        }
        val onContainerSeed = if (isDark) {
            ColorSpace.fromOklch(Oklch(0.94, containerChroma * 0.5, hue))
        } else {
            ColorSpace.fromOklch(Oklch(0.24, accentChroma * 0.75, hue))
        }
        val onAccentContainer = adaptAccentForContrast(onContainerSeed, accentContainer, 4.8)

        val accentText = adaptAccentForContrast(rawAccent, allBaseSurfaces, 4.65)

        val borderRgb = if (isDark) {
            ColorSpace.fromOklch(Oklch(0.92, surfaceChroma * 0.5, hue))
        } else {
            ColorSpace.fromOklch(Oklch(0.22, surfaceChroma * 0.5, hue))
        }
        val borderAlpha = if (isDark) 0.10f else 0.08f

        val dangerSeed = Rgb(220, 38, 38)
        val dangerFill = if (isDark) Rgb(239, 68, 68) else Rgb(185, 28, 28)
        val onDangerFill = selectBestInk(dangerFill, 4.75)
        val dangerText = adaptAccentForContrast(dangerSeed, allBaseSurfaces, 4.65)

        val successFill = if (isDark) Rgb(16, 185, 129) else Rgb(5, 150, 105)
        val onSuccessFill = selectBestInk(successFill, 4.75)

        val warningFill = if (isDark) Rgb(245, 158, 11) else Rgb(180, 83, 9)
        val onWarningFill = selectBestInk(warningFill, 4.75)

        return SkaldaThemeTokens(
            isDark = isDark,
            disableTransparency = disableTransparency,
            themeHue = hue,
            shellBackdrop = shellBackdrop,
            canvasBg = shellBackdrop,
            inactiveTabSpine = inactiveTabSpine,
            cardSurface = cardSurface,
            sheetSurface = sheetSurface,
            elevatedMenuSurface = elevatedMenuSurface,
            inputSurface = inputSurface,
            tonalSurface = tonalSurface,
            glassyPlateSurface = glassyPlateSurface,
            glassyPlateAlpha = glassyAlpha,
            inkPrimary = inkPrimary,
            inkSecondary = inkSecondary,
            inkOnSheet = inkOnSheet,
            inkSecondaryOnSheet = inkSecondaryOnSheet,
            accentFill = accentFill,
            onAccentFill = onAccentFill,
            accentContainer = accentContainer,
            onAccentContainer = onAccentContainer,
            accentText = accentText,
            borderSubtleRgb = borderRgb,
            borderSubtleAlpha = borderAlpha,
            dangerFill = dangerFill,
            onDangerFill = onDangerFill,
            dangerText = dangerText,
            successFill = successFill,
            onSuccessFill = onSuccessFill,
            warningFill = warningFill,
            onWarningFill = onWarningFill
        )
    }
}
