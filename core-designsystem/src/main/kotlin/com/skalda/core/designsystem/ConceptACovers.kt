package com.skalda.core.designsystem

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

enum class ConceptACoverCategory {
    LANDSCAPES,
    PAPER,
    FOREST_BERRY,
    GEOMETRY
}

enum class ConceptACoverStyle {
    LANDSCAPE_RIDGE,
    AURORA_SKY,
    PAPER_DUNES,
    LINEN_WEAVE,
    ORGANIC_STRATA,
    ARCHES,
    SUN_RINGS,
    TOPOGRAPHIC,
    ORIGAMI_FOLDS,
    STUDIO_GRID,
    LUMINOUS_ARCS
}

data class ConceptACoverDef(
    val slug: String,
    val category: ConceptACoverCategory,
    val style: ConceptACoverStyle,
    val top: Rgb,
    val mid: Rgb,
    val bottom: Rgb,
    val accentA: Rgb,
    val accentB: Rgb,
    val glow: Rgb,
    val glowX: Double,
    val glowY: Double,
    val glowRadius: Double,
    val seed: Int
) {
    val id: String get() = ConceptACovers.PREFIX + slug
}

/**
 * Canonical 30 curated Concept A ("Warm Tactile Paper & Index Stack") procedural covers,
 * 100% parity-matched by slug, category, palette, and rendering algorithm with Skalda Windows
 * (`Skalda.Core.Theming.ConceptACovers`).
 */
object ConceptACovers {
    const val PREFIX = "cover:"

    /** Flagship Concept A cover applied to the initial "Getting Started" page of new vaults. */
    const val DEFAULT_WELCOME_COVER_ID = PREFIX + "fjord-mist"

    private fun hex(s: String): Rgb = Rgb.fromHex(s)!!

    val All: List<ConceptACoverDef> = listOf(
        // === 1. Landscapes & North (8) ===
        ConceptACoverDef(
            "fjord-mist", ConceptACoverCategory.LANDSCAPES, ConceptACoverStyle.LANDSCAPE_RIDGE,
            hex("#243544"), hex("#2E485B"), hex("#1E3240"),
            hex("#5F849A"), hex("#14222D"), hex("#DCEBF5"), 0.82, 0.28, 0.22, 101
        ),
        ConceptACoverDef(
            "karelia-autumn", ConceptACoverCategory.LANDSCAPES, ConceptACoverStyle.LANDSCAPE_RIDGE,
            hex("#4B2A26"), hex("#744032"), hex("#3B2823"),
            hex("#C98A68"), hex("#291A16"), hex("#F5CEAA"), 0.22, 0.30, 0.24, 102
        ),
        ConceptACoverDef(
            "pine-ridge", ConceptACoverCategory.LANDSCAPES, ConceptACoverStyle.LANDSCAPE_RIDGE,
            hex("#1D2926"), hex("#273D38"), hex("#162220"),
            hex("#6EA594"), hex("#0F1816"), hex("#DDECE6"), 0.21, 0.27, 0.20, 103
        ),
        ConceptACoverDef(
            "misty-peaks", ConceptACoverCategory.LANDSCAPES, ConceptACoverStyle.LANDSCAPE_RIDGE,
            hex("#2B3D4E"), hex("#486076"), hex("#263544"),
            hex("#8AA4BC"), hex("#1C2834"), hex("#E3ECF4"), 0.74, 0.30, 0.22, 104
        ),
        ConceptACoverDef(
            "aurora-whisper", ConceptACoverCategory.LANDSCAPES, ConceptACoverStyle.AURORA_SKY,
            hex("#1A262B"), hex("#203237"), hex("#141F24"),
            hex("#5C9E8C"), hex("#8BB8A8"), hex("#C9E5DA"), 0.52, 0.36, 0.38, 105
        ),
        ConceptACoverDef(
            "ladoga-dusk", ConceptACoverCategory.LANDSCAPES, ConceptACoverStyle.LANDSCAPE_RIDGE,
            hex("#273142"), hex("#3A4860"), hex("#202735"),
            hex("#7A8BA8"), hex("#171C28"), hex("#E5C8A8"), 0.78, 0.32, 0.25, 106
        ),
        ConceptACoverDef(
            "white-nights", ConceptACoverCategory.LANDSCAPES, ConceptACoverStyle.LANDSCAPE_RIDGE,
            hex("#D7D4CE"), hex("#E4DFD6"), hex("#C9C2B8"),
            hex("#8E8A84"), hex("#6B6762"), hex("#FAF6EE"), 0.72, 0.26, 0.26, 107
        ),
        ConceptACoverDef(
            "tundra-moss", ConceptACoverCategory.LANDSCAPES, ConceptACoverStyle.LANDSCAPE_RIDGE,
            hex("#374438"), hex("#4E604E"), hex("#2C372D"),
            hex("#8BA184"), hex("#202921"), hex("#E7DFC8"), 0.28, 0.29, 0.22, 108
        ),

        // === 2. Warm Paper & Linen (8) ===
        ConceptACoverDef(
            "nordic-paper", ConceptACoverCategory.PAPER, ConceptACoverStyle.PAPER_DUNES,
            hex("#E6DDD0"), hex("#EFE8DC"), hex("#DDD2C1"),
            hex("#A58E72"), hex("#7A654E"), hex("#FFFBF2"), 0.80, 0.26, 0.24, 201
        ),
        ConceptACoverDef(
            "cotton-linen", ConceptACoverCategory.PAPER, ConceptACoverStyle.LINEN_WEAVE,
            hex("#EAE3D7"), hex("#F1EBE0"), hex("#DFD6C7"),
            hex("#B5A590"), hex("#8E7D68"), hex("#FCF8F0"), 0.25, 0.25, 0.32, 202
        ),
        ConceptACoverDef(
            "ochre-dunes", ConceptACoverCategory.PAPER, ConceptACoverStyle.PAPER_DUNES,
            hex("#D8BE9B"), hex("#E2CCA8"), hex("#C8A77E"),
            hex("#9E774D"), hex("#7D5B37"), hex("#F8ECD4"), 0.76, 0.28, 0.25, 203
        ),
        ConceptACoverDef(
            "parchment-light", ConceptACoverCategory.PAPER, ConceptACoverStyle.ORGANIC_STRATA,
            hex("#E8DEC9"), hex("#F0E7D4"), hex("#DCCEB4"),
            hex("#B39E7C"), hex("#8C795A"), hex("#FDF8EC"), 0.30, 0.24, 0.30, 204
        ),
        ConceptACoverDef(
            "limestone-arch", ConceptACoverCategory.PAPER, ConceptACoverStyle.ORGANIC_STRATA,
            hex("#DCD7CF"), hex("#E6E1D9"), hex("#CFC9BF"),
            hex("#9E978D"), hex("#7B756C"), hex("#F5F2EC"), 0.68, 0.30, 0.26, 205
        ),
        ConceptACoverDef(
            "oat-ceramic", ConceptACoverCategory.PAPER, ConceptACoverStyle.LINEN_WEAVE,
            hex("#DFD5C6"), hex("#E8DFD2"), hex("#D3C6B4"),
            hex("#A89680"), hex("#857460"), hex("#F7F2E8"), 0.65, 0.28, 0.28, 206
        ),
        ConceptACoverDef(
            "sand-horizon", ConceptACoverCategory.PAPER, ConceptACoverStyle.PAPER_DUNES,
            hex("#E5D8C7"), hex("#DFCEBA"), hex("#CEB9A2"),
            hex("#9C8269"), hex("#7A624B"), hex("#F9F1E4"), 0.24, 0.28, 0.25, 207
        ),
        ConceptACoverDef(
            "espresso-velvet", ConceptACoverCategory.PAPER, ConceptACoverStyle.ORGANIC_STRATA,
            hex("#2B221D"), hex("#3D3028"), hex("#221B17"),
            hex("#7A6050"), hex("#191310"), hex("#D9BFA8"), 0.78, 0.30, 0.26, 208
        ),

        // === 3. Forest & Berry Tones (7) ===
        ConceptACoverDef(
            "cranberry-sunset", ConceptACoverCategory.FOREST_BERRY, ConceptACoverStyle.LANDSCAPE_RIDGE,
            hex("#592E2B"), hex("#874736"), hex("#6E4A2E"),
            hex("#D79C78"), hex("#3D1E1C"), hex("#FADBB8"), 0.83, 0.28, 0.25, 301
        ),
        ConceptACoverDef(
            "rowan-ember", ConceptACoverCategory.FOREST_BERRY, ConceptACoverStyle.PAPER_DUNES,
            hex("#643426"), hex("#8D4C34"), hex("#522C21"),
            hex("#C97C56"), hex("#3A1D15"), hex("#F4C7A2"), 0.26, 0.28, 0.24, 302
        ),
        ConceptACoverDef(
            "pine-canopy", ConceptACoverCategory.FOREST_BERRY, ConceptACoverStyle.ORGANIC_STRATA,
            hex("#22362B"), hex("#2E4A3A"), hex("#1B2B22"),
            hex("#618C71"), hex("#142119"), hex("#CCE0D2"), 0.74, 0.26, 0.26, 303
        ),
        ConceptACoverDef(
            "damson-twilight", ConceptACoverCategory.FOREST_BERRY, ConceptACoverStyle.LANDSCAPE_RIDGE,
            hex("#3D293E"), hex("#583B57"), hex("#2E2030"),
            hex("#9A749C"), hex("#231724"), hex("#E3CBE6"), 0.76, 0.27, 0.24, 304
        ),
        ConceptACoverDef(
            "cedar-bark", ConceptACoverCategory.FOREST_BERRY, ConceptACoverStyle.ORGANIC_STRATA,
            hex("#4A3327"), hex("#644636"), hex("#3A271E"),
            hex("#9C765D"), hex("#2A1B14"), hex("#E8CFB8"), 0.32, 0.30, 0.25, 305
        ),
        ConceptACoverDef(
            "rosehip-tea", ConceptACoverCategory.FOREST_BERRY, ConceptACoverStyle.PAPER_DUNES,
            hex("#E1CCCA"), hex("#EAD8D6"), hex("#D4B9B7"),
            hex("#A87E7D"), hex("#876060"), hex("#FAF0EE"), 0.72, 0.26, 0.26, 306
        ),
        ConceptACoverDef(
            "sage-meadow", ConceptACoverCategory.FOREST_BERRY, ConceptACoverStyle.PAPER_DUNES,
            hex("#D4DED3"), hex("#E0E8DF"), hex("#C4D1C3"),
            hex("#869E86"), hex("#657D66"), hex("#F3F7F2"), 0.28, 0.27, 0.26, 307
        ),

        // === 4. Calm Geometry (7) ===
        ConceptACoverDef(
            "night-slate", ConceptACoverCategory.GEOMETRY, ConceptACoverStyle.LUMINOUS_ARCS,
            hex("#1E2733"), hex("#293647"), hex("#18202B"),
            hex("#637D9C"), hex("#455D7A"), hex("#D4E1F0"), 0.78, 0.32, 0.30, 401
        ),
        ConceptACoverDef(
            "arch-terracotta", ConceptACoverCategory.GEOMETRY, ConceptACoverStyle.ARCHES,
            hex("#EAE0D4"), hex("#EFE7DC"), hex("#DFD2C2"),
            hex("#BA7C63"), hex("#98604B"), hex("#FBF5EC"), 0.22, 0.30, 0.28, 402
        ),
        ConceptACoverDef(
            "sun-dial", ConceptACoverCategory.GEOMETRY, ConceptACoverStyle.SUN_RINGS,
            hex("#E7DFCF"), hex("#EFE8DA"), hex("#DDD2BE"),
            hex("#B38B4D"), hex("#8F6C36"), hex("#FCF7EA"), 0.78, 0.54, 0.32, 403
        ),
        ConceptACoverDef(
            "woven-amber", ConceptACoverCategory.GEOMETRY, ConceptACoverStyle.LINEN_WEAVE,
            hex("#E3D3B7"), hex("#EBDDC4"), hex("#D6C1A0"),
            hex("#AE8B58"), hex("#8C6C3E"), hex("#FAF3E3"), 0.30, 0.28, 0.30, 404
        ),
        ConceptACoverDef(
            "fjord-contour", ConceptACoverCategory.GEOMETRY, ConceptACoverStyle.TOPOGRAPHIC,
            hex("#213B3E"), hex("#2C4E52"), hex("#1A3033"),
            hex("#6AA3A6"), hex("#4A7E82"), hex("#CFE6E6"), 0.75, 0.34, 0.28, 405
        ),
        ConceptACoverDef(
            "ink-folds", ConceptACoverCategory.GEOMETRY, ConceptACoverStyle.ORIGAMI_FOLDS,
            hex("#262320"), hex("#34302C"), hex("#1D1A18"),
            hex("#6E655D"), hex("#4D4640"), hex("#E5DCD0"), 0.80, 0.25, 0.28, 406
        ),
        ConceptACoverDef(
            "studio-grid", ConceptACoverCategory.GEOMETRY, ConceptACoverStyle.STUDIO_GRID,
            hex("#EAE5DC"), hex("#F1EDE5"), hex("#E0D9CE"),
            hex("#A89D90"), hex("#857A6E"), hex("#FCF9F2"), 0.82, 0.26, 0.32, 407
        )
    )

    private val bySlug: Map<String, ConceptACoverDef> = All.associateBy { it.slug.lowercase() }

    fun byCategory(category: ConceptACoverCategory): List<ConceptACoverDef> =
        All.filter { it.category == category }

    fun tryGet(cover: String?): ConceptACoverDef? {
        val clean = cover?.trim().orEmpty()
        if (clean.isEmpty()) return null
        val slug = if (clean.startsWith(PREFIX, ignoreCase = true)) {
            clean.substring(PREFIX.length)
        } else {
            clean
        }
        return bySlug[slug.lowercase()]
    }

    /** Maps `cover:*` directly and gracefully migrates legacy `gradient:n` / `pattern:*` to Concept A covers. */
    fun resolveOrFallback(cover: String?): ConceptACoverDef? {
        tryGet(cover)?.let { return it }
        val clean = cover?.trim().orEmpty()
        if (clean.isEmpty()) return null
        if (clean.startsWith("gradient:", ignoreCase = true)) {
            val idx = clean.substring(9).toIntOrNull() ?: return null
            return All[((idx % All.size) + All.size) % All.size]
        }
        if (clean.startsWith("pattern:", ignoreCase = true)) {
            var hash = 2166136261u
            for (ch in clean) {
                hash = hash xor ch.code.toUInt()
                hash *= 16777619u
            }
            return All[(hash % All.size.toUInt()).toInt()]
        }
        return null
    }

    /** Renders a Concept A cover into opaque ARGB_8888 `IntArray` pixels (`width * height`). */
    fun renderArgb(def: ConceptACoverDef, width: Int, height: Int): IntArray {
        val w = max(1, width)
        val h = max(1, height)
        val px = IntArray(w * h)
        val invW = 1.0 / max(1, w - 1)
        val invH = 1.0 / max(1, h - 1)
        val aspect = w.toDouble() / max(1, h)

        val topR = def.top.r.toDouble()
        val topG = def.top.g.toDouble()
        val topB = def.top.b.toDouble()
        val midR = def.mid.r.toDouble()
        val midG = def.mid.g.toDouble()
        val midB = def.mid.b.toDouble()
        val botR = def.bottom.r.toDouble()
        val botG = def.bottom.g.toDouble()
        val botB = def.bottom.b.toDouble()
        val accAR = def.accentA.r.toDouble()
        val accAG = def.accentA.g.toDouble()
        val accAB = def.accentA.b.toDouble()
        val accBR = def.accentB.r.toDouble()
        val accBG = def.accentB.g.toDouble()
        val accBB = def.accentB.b.toDouble()
        val glowR = def.glow.r.toDouble()
        val glowG = def.glow.g.toDouble()
        val glowB = def.glow.b.toDouble()

        val phase1 = (def.seed % 17) * 0.37
        val phase2 = (def.seed % 23) * 0.51
        val phase3 = (def.seed % 13) * 0.63
        val glowInvR2 = 1.0 / max(0.004, def.glowRadius * def.glowRadius)

        for (y in 0 until h) {
            val ny = y * invH
            val gradT = ny.coerceIn(0.0, 1.0)
            val topBandFade = smoothStep(0.05, 0.22, ny)

            for (x in 0 until w) {
                val nx = x * invW
                val diagT = (gradT * 0.84 + nx * 0.16 * min(1.0, ny * 3.0)).coerceIn(0.0, 1.0)

                var r: Double
                var g: Double
                var b: Double
                if (diagT < 0.5) {
                    val t = diagT * 2.0
                    r = topR + (midR - topR) * t
                    g = topG + (midG - topG) * t
                    b = topB + (midB - topB) * t
                } else {
                    val t = (diagT - 0.5) * 2.0
                    r = midR + (botR - midR) * t
                    g = midG + (botG - midG) * t
                    b = midB + (botB - midB) * t
                }

                val discDx = (nx - def.glowX) * aspect
                val discDy = ny - def.glowY
                val discR2 = discDx * discDx + discDy * discDy
                val gx = (nx - def.glowX) * (aspect * 0.45)
                val gy = ny - def.glowY
                val d2 = gx * gx + gy * gy
                val glowStrength = exp(-d2 * glowInvR2) * 0.22 * (0.35 + 0.65 * topBandFade)
                if (glowStrength > 0.0001) {
                    val a = glowStrength.coerceIn(0.0, 1.0)
                    r = r * (1.0 - a) + glowR * a
                    g = g * (1.0 - a) + glowG * a
                    b = b * (1.0 - a) + glowB * a
                }

                val edgeDist = kotlin.math.abs(nx - 0.5) * 2.0
                val sideDepth = edgeDist * edgeDist * 0.085 * topBandFade
                r = lerp(r, botR * 0.82, sideDepth)
                g = lerp(g, botG * 0.82, sideDepth)
                b = lerp(b, botB * 0.82, sideDepth)

                when (def.style) {
                    ConceptACoverStyle.LANDSCAPE_RIDGE -> {
                        val disc = smoothStep(0.22, 0.165, sqrt(discR2)) * 0.21 * topBandFade
                        if (disc > 0.0001) {
                            r = lerp(r, glowR, disc); g = lerp(g, glowG, disc); b = lerp(b, glowB, disc)
                        }
                        val r1 = 0.62 - 0.14 * sin(nx * 4.4 + phase1) - 0.06 * sin(nx * 9.1 + phase2)
                        val m1 = smoothStep(r1 - 0.012, r1 + 0.012, ny)
                        if (m1 > 0.001) {
                            val crestMist = exp(-((ny - r1) * 10.0).pow(2)) * 0.08
                            val a = (m1 * 0.24 + crestMist).coerceIn(0.0, 1.0)
                            r = lerp(r, accAR, a); g = lerp(g, accAG, a); b = lerp(b, accAB, a)
                        }
                        val r2 = 0.76 - 0.10 * sin(nx * 5.6 + phase2 + 1.4) - 0.04 * cos(nx * 11.2 + phase3)
                        val m2 = smoothStep(r2 - 0.010, r2 + 0.010, ny)
                        if (m2 > 0.001) {
                            val a = (m2 * 0.36).coerceIn(0.0, 1.0)
                            r = lerp(r, accBR, a); g = lerp(g, accBG, a); b = lerp(b, accBB, a)
                        }
                        val r3 = 0.87 - 0.065 * sin(nx * 3.8 + phase3 + 2.6) - 0.025 * sin(nx * 14.0 + phase1)
                        val m3 = smoothStep(r3 - 0.008, r3 + 0.008, ny)
                        if (m3 > 0.001) {
                            val a = (m3 * 0.52).coerceIn(0.0, 1.0)
                            r = lerp(r, accBR, a); g = lerp(g, accBG, a); b = lerp(b, accBB, a)
                        }
                    }
                    ConceptACoverStyle.AURORA_SKY -> {
                        val ribbon1Y = 0.44 + 0.12 * sin(nx * 5.2 + phase1) + 0.05 * cos(nx * 9.5)
                        val a1 = (exp(-((ny - ribbon1Y) * 6.2).pow(2)) * (0.28 + 0.14 * sin(nx * 12.0 + 0.5))).coerceIn(0.0, 0.42)
                        r = lerp(r, accAR, a1); g = lerp(g, accAG, a1); b = lerp(b, accAB, a1)
                        val ribbon2Y = 0.56 + 0.10 * cos(nx * 4.1 + phase2)
                        val a2 = (exp(-((ny - ribbon2Y) * 7.5).pow(2)) * 0.24).coerceIn(0.0, 1.0)
                        r = lerp(r, accBR, a2); g = lerp(g, accBG, a2); b = lerp(b, accBB, a2)
                        val hLine = 0.82 - 0.08 * sin(nx * 4.8 + phase3) - 0.03 * sin(nx * 13.0)
                        val hm = (smoothStep(hLine - 0.01, hLine + 0.01, ny) * 0.72).coerceIn(0.0, 1.0)
                        r = lerp(r, botR * 0.65, hm); g = lerp(g, botG * 0.65, hm); b = lerp(b, botB * 0.65, hm)
                    }
                    ConceptACoverStyle.PAPER_DUNES -> {
                        val disc = smoothStep(0.11, 0.09, sqrt(gx * gx + gy * gy)) * 0.28
                        r = lerp(r, glowR, disc); g = lerp(g, glowG, disc); b = lerp(b, glowB, disc)
                        val dA = 0.63 + 0.11 * sin(nx * 4.2 + phase1) + 0.04 * cos(nx * 7.8 + phase2)
                        val mA = smoothStep(dA - 0.012, dA + 0.012, ny) * 0.22
                        r = lerp(r, accAR, mA); g = lerp(g, accAG, mA); b = lerp(b, accAB, mA)
                        val dB = 0.80 + 0.08 * sin(nx * 3.4 + phase2 + 2.1)
                        val mB = smoothStep(dB - 0.012, dB + 0.012, ny) * 0.22
                        r = lerp(r, accBR, mB); g = lerp(g, accBG, mB); b = lerp(b, accBB, mB)
                    }
                    ConceptACoverStyle.LINEN_WEAVE -> {
                        val beam = exp(-((nx * 0.65 + ny * 0.55 - 0.58) * 3.8).pow(2)) * 0.16
                        r = lerp(r, glowR, beam); g = lerp(g, glowG, beam); b = lerp(b, glowB, beam)
                        val warp = sin(x * 0.52) * 0.5 + 0.5
                        val weft = sin(y * 0.52) * 0.5 + 0.5
                        val weave = ((warp + weft) * 0.5 - 0.5) * 0.065 * (ny * 2.2).coerceIn(0.2, 1.0)
                        if (weave > 0.0) {
                            r = lerp(r, accAR, weave); g = lerp(g, accAG, weave); b = lerp(b, accAB, weave)
                        } else {
                            val aw = -weave * 0.7
                            r = lerp(r, glowR, aw); g = lerp(g, glowG, aw); b = lerp(b, glowB, aw)
                        }
                    }
                    ConceptACoverStyle.ORGANIC_STRATA -> {
                        for (band in 0 until 3) {
                            val baseY = 0.48 + band * 0.16
                            val wave = baseY + 0.06 * sin(nx * (3.2 + band * 1.1) + phase1 + band * 1.7)
                            val m = smoothStep(wave - 0.018, wave + 0.018, ny)
                            val a = m * if (band == 2) 0.20 else 0.13
                            if (band == 2) {
                                r = lerp(r, accBR, a); g = lerp(g, accBG, a); b = lerp(b, accBB, a)
                            } else {
                                r = lerp(r, accAR, a); g = lerp(g, accAG, a); b = lerp(b, accAB, a)
                            }
                        }
                    }
                    ConceptACoverStyle.ARCHES -> {
                        val ax1 = (nx - 0.30) * aspect * 0.55; val ay1 = ny - 1.02
                        val m1 = smoothStep(0.64, 0.62, sqrt(ax1 * ax1 + ay1 * ay1)) * 0.20
                        r = lerp(r, accAR, m1); g = lerp(g, accAG, m1); b = lerp(b, accAB, m1)
                        val ax2 = (nx - 0.68) * aspect * 0.55; val ay2 = ny - 1.05
                        val m2 = smoothStep(0.76, 0.74, sqrt(ax2 * ax2 + ay2 * ay2)) * 0.16
                        r = lerp(r, accBR, m2); g = lerp(g, accBG, m2); b = lerp(b, accBB, m2)
                        val ax3 = (nx - 0.84) * aspect * 0.55; val ay3 = ny - 0.98
                        val m3 = smoothStep(0.46, 0.44, sqrt(ax3 * ax3 + ay3 * ay3)) * 0.22
                        r = lerp(r, glowR, m3); g = lerp(g, glowG, m3); b = lerp(b, glowB, m3)
                    }
                    ConceptACoverStyle.SUN_RINGS -> {
                        val dx = (nx - def.glowX) * aspect * 0.45
                        val dy = ny - def.glowY
                        val dist = sqrt(dx * dx + dy * dy)
                        val ringPhase = abs((dist * 14.0) % 1.0 - 0.5)
                        val line = smoothStep(0.065, 0.025, ringPhase) * exp(-dist * 1.1) * 0.28
                        r = lerp(r, accAR, line); g = lerp(g, accAG, line); b = lerp(b, accAB, line)
                    }
                    ConceptACoverStyle.TOPOGRAPHIC -> {
                        val field = sin(nx * 4.8 + phase1) * cos(ny * 3.6 + phase2) +
                            0.45 * sin((nx * 2.4 - ny * 2.8) * 3.1 + phase3)
                        val frac = abs((field * 3.4 + 10.0) % 1.0 - 0.5)
                        val contour = smoothStep(0.055, 0.018, frac) * 0.24 * (ny * 2.5).coerceIn(0.25, 1.0)
                        r = lerp(r, accAR, contour); g = lerp(g, accAG, contour); b = lerp(b, accAB, contour)
                    }
                    ConceptACoverStyle.ORIGAMI_FOLDS -> {
                        val p1 = smoothStep(0.008, -0.008, (nx * 0.58 + ny * 0.82) - 0.78) * 0.14
                        val p2 = smoothStep(-0.008, 0.008, (nx * -0.42 + ny * 0.90) - 0.28) * 0.22
                        r = lerp(r, accAR, p1); g = lerp(g, accAG, p1); b = lerp(b, accAB, p1)
                        r = lerp(r, accBR, p2); g = lerp(g, accBG, p2); b = lerp(b, accBB, p2)
                        val crease = exp(-(((nx * 0.58 + ny * 0.82) - 0.78) * 48.0).pow(2)) * 0.16
                        r = lerp(r, glowR, crease); g = lerp(g, glowG, crease); b = lerp(b, glowB, crease)
                    }
                    ConceptACoverStyle.STUDIO_GRID -> {
                        val cell = max(18, h / 7)
                        val gxMod = min(x % cell, cell - x % cell).toDouble()
                        val gyMod = min(y % cell, cell - y % cell).toDouble()
                        val line = smoothStep(1.3, 0.3, min(gxMod, gyMod)) * 0.16 * (ny * 2.0).coerceIn(0.25, 1.0)
                        r = lerp(r, accAR, line); g = lerp(g, accAG, line); b = lerp(b, accAB, line)
                    }
                    ConceptACoverStyle.LUMINOUS_ARCS -> {
                        val c1 = sqrt(((nx - 0.76) * aspect * 0.45).pow(2) + (ny - 0.88).pow(2))
                        val arc1 = smoothStep(0.024, 0.006, abs(c1 - 0.62)) * 0.34
                        val arc2 = smoothStep(0.020, 0.005, abs(c1 - 0.86)) * 0.22
                        val fill1 = smoothStep(0.62, 0.60, c1) * 0.16
                        r = lerp(r, accAR, fill1); g = lerp(g, accAG, fill1); b = lerp(b, accAB, fill1)
                        val arcs = (arc1 + arc2).coerceIn(0.0, 1.0)
                        r = lerp(r, glowR, arcs); g = lerp(g, glowG, arcs); b = lerp(b, glowB, arcs)
                    }
                }

                if (ny > 0.72) {
                    val vig = ((ny - 0.72) / 0.28) * 0.16
                    r = lerp(r, botR * 0.76, vig); g = lerp(g, botG * 0.76, vig); b = lerp(b, botB * 0.76, vig)
                }

                // Match Windows' deterministic paper grain, including unsigned shifts.
                var noise = x * 374761393 + y * 668265263 + def.seed * 1442695041
                noise = (noise xor (noise ushr 13)) * 1274126177
                val grain = (((noise xor (noise ushr 16)) and 255) / 255.0 - 0.5) * 3.6
                val ri = (r + grain).roundToInt().coerceIn(0, 255)
                val gi = (g + grain).roundToInt().coerceIn(0, 255)
                val bi = (b + grain).roundToInt().coerceIn(0, 255)
                px[y * w + x] = (0xFF shl 24) or (ri shl 16) or (gi shl 8) or bi
            }
        }
        return px
    }

    private fun lerp(a: Double, b: Double, alpha: Double): Double {
        if (alpha <= 0.0001) return a
        val t = alpha.coerceIn(0.0, 1.0)
        return a * (1.0 - t) + b * t
    }

    private fun smoothStep(edge0: Double, edge1: Double, x: Double): Double {
        val t = ((x - edge0) / (edge1 - edge0)).coerceIn(0.0, 1.0)
        return t * t * (3.0 - 2.0 * t)
    }
}
