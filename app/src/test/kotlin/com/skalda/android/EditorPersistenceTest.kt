package com.skalda.android

import com.skalda.core.model.InkDocument
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class EditorPersistenceTest {
    @Test
    fun editingStarterPreservesOtherPropertiesAndNestedKeys() {
        val props = """{"nested":{"starter_slot":"keep"},"starter_slot":"welcome"}"""
        assertEquals("""{"nested":{"starter_slot":"keep"}}""", stripStarterSlotProp(props))
        assertEquals("{}", stripStarterSlotProp("""{"starter_slot":"welcome"}"""))
        assertEquals("broken", stripStarterSlotProp("broken"))
    }

    @Test
    fun erasedInkDoesNotResurrectTranscriptOrPreview() {
        val erased = InkDocument(previewAsset = "asset:old", previewHash = "old", recognizedText = "text", revision = 2)
            .withoutStaleInkMetadata()
        assertNull(erased.previewAsset)
        assertNull(erased.previewHash)
        assertEquals("", erased.recognizedText)
        assertEquals(2L, erased.revision)
    }
}
