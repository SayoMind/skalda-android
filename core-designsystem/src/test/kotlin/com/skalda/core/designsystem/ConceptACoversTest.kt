package com.skalda.core.designsystem

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ConceptACoversTest {
    private val expectedWindowsCoverSlugs = listOf(
        // Landscapes & North (8)
        "fjord-mist", "karelia-autumn", "pine-ridge", "misty-peaks",
        "aurora-whisper", "ladoga-dusk", "white-nights", "tundra-moss",
        // Warm Paper & Linen (8)
        "nordic-paper", "cotton-linen", "ochre-dunes", "parchment-light",
        "limestone-arch", "oat-ceramic", "sand-horizon", "espresso-velvet",
        // Forest & Berry Tones (7)
        "cranberry-sunset", "rowan-ember", "pine-canopy", "damson-twilight",
        "cedar-bark", "rosehip-tea", "sage-meadow",
        // Calm Geometry (7)
        "night-slate", "arch-terracotta", "sun-dial", "woven-amber",
        "fjord-contour", "ink-folds", "studio-grid"
    )

    @Test
    fun all30ConceptACovers_matchWindowsRegistryIdsAndCategoryCounts() {
        assertEquals(30, ConceptACovers.All.size)
        assertEquals("cover:fjord-mist", ConceptACovers.DEFAULT_WELCOME_COVER_ID)
        assertEquals(expectedWindowsCoverSlugs, ConceptACovers.All.map { it.slug })
        assertEquals(8, ConceptACovers.byCategory(ConceptACoverCategory.LANDSCAPES).size)
        assertEquals(8, ConceptACovers.byCategory(ConceptACoverCategory.PAPER).size)
        assertEquals(7, ConceptACovers.byCategory(ConceptACoverCategory.FOREST_BERRY).size)
        assertEquals(7, ConceptACovers.byCategory(ConceptACoverCategory.GEOMETRY).size)
        for (slug in expectedWindowsCoverSlugs) {
            assertNotNull("Expected cover:$slug", ConceptACovers.tryGet("cover:$slug"))
        }
    }

    @Test
    fun all30ConceptACovers_haveWcagAaContrastOnTabSpineAndOverlayPill() {
        val pillBg = ConceptATokens.Dark.windowBackdrop
        val pillInk = ConceptATokens.Dark.inkPrimary
        val pillContrast = ColorSpace.contrastRatio(pillInk, pillBg)
        assertTrue("Cover action pill contrast $pillContrast must be >= 4.5", pillContrast >= 4.5)

        for (def in ConceptACovers.All) {
            val pixels = ConceptACovers.renderArgb(def, 120, 40)
            assertEquals(120 * 40, pixels.size)
            val topInk = AdaptiveContrastEngine.selectBestInk(def.top, AdaptiveContrastEngine.TEXT_RATIO)
            val ratio = ColorSpace.contrastRatio(topInk, def.top)
            assertTrue(
                "Cover ${def.id} top-band ink contrast $ratio must be >= 4.5:1",
                ratio >= AdaptiveContrastEngine.TEXT_RATIO
            )
            // Sample mid-top band pixels across rendered cover to verify legibility
            val y = 6
            for (x in listOf(15, 60, 105)) {
                val argb = pixels[y * 120 + x]
                val sampled = Rgb((argb shr 16) and 0xFF, (argb shr 8) and 0xFF, argb and 0xFF)
                val sampledRatio = ColorSpace.contrastRatio(topInk, sampled)
                assertTrue(
                    "Cover ${def.id} rendered top band at x=$x contrast $sampledRatio must be >= 4.5:1",
                    sampledRatio >= AdaptiveContrastEngine.TEXT_RATIO
                )
            }
        }
    }
}
