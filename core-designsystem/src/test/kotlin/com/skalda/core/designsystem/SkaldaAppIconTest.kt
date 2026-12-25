package com.skalda.core.designsystem

import org.junit.Assert.assertEquals
import org.junit.Test

class SkaldaAppIconTest {
    @Test
    fun allSixSkins_arePresentWithExpectedKeysAndPaperFallback() {
        assertEquals(
            listOf("paper", "walnut", "cranberry", "ochre", "moss", "slate"),
            SkaldaAppIconSkin.entries.map { it.key }
        )
        assertEquals(SkaldaAppIconSkin.PAPER, SkaldaAppIconSkin.Default)
        assertEquals(SkaldaAppIconSkin.WALNUT, SkaldaAppIconSkin.fromKey("WALNUT"))
        assertEquals(SkaldaAppIconSkin.MOSS, SkaldaAppIconSkin.fromKey(" moss "))
        assertEquals(SkaldaAppIconSkin.PAPER, SkaldaAppIconSkin.fromKey(null))
        assertEquals(SkaldaAppIconSkin.PAPER, SkaldaAppIconSkin.fromKey(""))
        assertEquals(SkaldaAppIconSkin.PAPER, SkaldaAppIconSkin.fromKey("unknown"))
    }
}
