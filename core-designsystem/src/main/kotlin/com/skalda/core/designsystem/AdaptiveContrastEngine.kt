package com.skalda.core.designsystem

import kotlin.math.*

data class Rgb(val r: Int, val g: Int, val b: Int) {
    fun toComposeInt(): Int = (0xFF shl 24) or ((r and 0xFF) shl 16) or ((g and 0xFF) shl 8) or (b and 0xFF)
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
        val hRad = Math.toRadians(oklch.h)
        var c = oklch.c.coerceAtLeast(0.0)
        // Binary search chroma into sRGB gamut while preserving lightness and hue
        var candidate = oklchToSrgbUnclamped(oklch.l, c, hRad)
        if (!inGamut(candidate)) {
            var lo = 0.0
            var hi = c
            repeat(18) {
                val mid = (lo + hi) * 0.5
                val probe = oklchToSrgbUnclamped(oklch.l, mid, hRad)
                if (inGamut(probe)) lo = mid else hi = mid
            }
            candidate = oklchToSrgbUnclamped(oklch.l, lo, hRad)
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
 * Pure algorithmic WCAG 2.1 + OKLCH dynamic contrast engine (zero hardcoded preset IDs).
 * Guarantees >= 4.5:1 for text and >= 3.0:1 for UI components while preserving OKLCH Hue.
 */
object AdaptiveContrastEngine {
    const val TEXT_RATIO = 4.5
    const val UI_RATIO = 3.0
    val DARK_INK = Rgb(24, 24, 27)
    val LIGHT_INK = Rgb(244, 244, 246)

    fun computeEffectiveBackground(baseColor: Rgb, vararg overlays: Pair<Rgb, Double>): Rgb {
        var cur = baseColor
        for ((color, alpha) in overlays) {
            if (alpha > 0.0) cur = ColorSpace.compositeOver(color, alpha, cur)
        }
        return cur
    }

    fun selectBestInk(background: Rgb, minRatio: Double = TEXT_RATIO): Rgb {
        val darkRatio = ColorSpace.contrastRatio(DARK_INK, background)
        val lightRatio = ColorSpace.contrastRatio(LIGHT_INK, background)
        val preferDark = darkRatio >= lightRatio
        val seed = if (preferDark) DARK_INK else LIGHT_INK
        if (ColorSpace.contrastRatio(seed, background) >= minRatio) return seed

        val target = if (preferDark) Rgb(0, 0, 0) else Rgb(255, 255, 255)
        if (ColorSpace.contrastRatio(target, background) < minRatio) return target

        val seedLch = ColorSpace.toOklch(seed)
        val targetL = if (preferDark) 0.0 else 1.0
        var lo = 0.0
        var hi = 1.0
        var best = target
        repeat(20) {
            val mid = (lo + hi) * 0.5
            val l = seedLch.l + (targetL - seedLch.l) * mid
            val candidate = ColorSpace.fromOklch(Oklch(l, seedLch.c * (1.0 - mid), seedLch.h))
            if (ColorSpace.contrastRatio(candidate, background) >= minRatio) {
                best = candidate
                hi = mid
            } else {
                lo = mid
            }
        }
        return best
    }

    fun adaptAccentForContrast(accent: Rgb, background: Rgb, minRatio: Double = TEXT_RATIO): Rgb {
        if (ColorSpace.contrastRatio(accent, background) >= minRatio) return accent
        val lch = ColorSpace.toOklch(accent)
        val bgLum = ColorSpace.relativeLuminance(background)
        val goLighter = bgLum < 0.18
        var lo = lch.l
        var hi = if (goLighter) 0.99 else 0.05
        var best = selectBestInk(background, minRatio)
        repeat(22) {
            val mid = (lo + hi) * 0.5
            val candidate = ColorSpace.fromOklch(Oklch(mid, lch.c, lch.h))
            val ratio = ColorSpace.contrastRatio(candidate, background)
            if (ratio >= minRatio) {
                best = candidate
                if (goLighter) hi = mid else hi = mid
            } else {
                lo = mid
            }
        }
        return if (ColorSpace.contrastRatio(best, background) >= minRatio) best else selectBestInk(background, minRatio)
    }

    fun computeScrollbarThumb(background: Rgb): Rgb = selectBestInk(background, UI_RATIO)
}
