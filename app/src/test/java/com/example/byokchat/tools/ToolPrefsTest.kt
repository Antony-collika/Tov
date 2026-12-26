package com.example.byokchat.tools

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ToolPrefsTest {

    @Test
    fun stripOverridesKeepsDescriptionButDropsNameAndParamDescriptions() {
        val pref = ToolPref(
            mode = "ASK",
            name = "renamed",
            description = "Edited description.",
            paramDescriptions = mapOf("path" to "Edited param."),
        )
        val stripped = ToolPrefs.stripOverrides(pref)
        assertEquals("ASK", stripped.mode)
        assertNull(stripped.name)
        assertEquals("Edited description.", stripped.description)
        assertTrue(stripped.paramDescriptions.isEmpty())
    }

    @Test
    fun entryWithOnlyADescriptionIsKept() {
        assertFalse(ToolPref(description = "Edited.").isEmpty())
        assertFalse(ToolPref(mode = "OFF").isEmpty())
        assertTrue(ToolPref().isEmpty())
        assertTrue(ToolPref(mode = null, description = null).isEmpty())
    }

    @Test
    fun effectiveDescriptionPrefersANonBlankOverride() {
        assertEquals("Edited.", resolveEffectiveDescription("Original.", "Edited."))
        assertEquals("Original.", resolveEffectiveDescription("Original.", null))
        assertEquals("Original.", resolveEffectiveDescription("Original.", "   "))
        assertEquals("Original.", resolveEffectiveDescription("Original.", ""))
    }
}
