package com.skalda.core.rust

import org.junit.Assert.assertEquals
import org.junit.Test

class SkaldaRustBridgeTest {
    @Test
    fun evaluatesChainedFormulasAndNeutralAura() {
        val out = SkaldaRustBridge.evalFormulasBatch(
            formulas = mapOf(
                "A" to """round(prop("B") + 1.1)""",
                "B" to """prop("Price") * (1+2)""",
                "Cycle" to """prop("Cycle")"""
            ),
            fields = mapOf("Price" to "2,5")
        )
        assertEquals("9", out["A"])
        assertEquals("7.5", out["B"])
        assertEquals("#ERROR", out["Cycle"])

        val cov = SkaldaRustBridge.resolveAuraPalette("cover", "cover:fjord-mist", "#B3434E")
        assertEquals(listOf(62, 108, 146), cov.a)

        val neu = SkaldaRustBridge.resolveAuraPalette("neutral", "cover:fjord-mist", "#356CA6")
        assertEquals(listOf(0, 0, 0), neu.a)
    }
}
