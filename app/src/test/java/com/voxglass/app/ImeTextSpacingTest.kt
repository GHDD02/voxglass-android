package com.voxglass.app

import com.voxglass.app.ime.ImeTextSpacing
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ImeTextSpacingTest {

    @Test
    fun extractsCurrentWordAndDeletesWholeWord() {
        assertEquals("прив", ImeTextSpacing.extractCurrentWord("Привет, мир! прив"))
        assertEquals("", ImeTextSpacing.extractCurrentWord("Привет "))
        assertEquals(6, ImeTextSpacing.wordDeleteLength("один привет"))
        assertEquals(7, ImeTextSpacing.wordDeleteLength("один привет "))
    }

    @Test
    fun handlesAutoCapitalizationAndDoubleSpacePeriod() {
        assertTrue(ImeTextSpacing.shouldAutoCapitalize("", autoCapEnabled = true))
        assertTrue(ImeTextSpacing.shouldAutoCapitalize("Привет. ", autoCapEnabled = true))
        assertFalse(ImeTextSpacing.shouldAutoCapitalize("Привет ", autoCapEnabled = true))
        assertFalse(ImeTextSpacing.shouldAutoCapitalize("", autoCapEnabled = true, isSpecialNoCapField = true))

        assertTrue(ImeTextSpacing.shouldConvertDoubleSpaceToPeriod("Привет ", doubleSpaceEnabled = true))
        assertFalse(ImeTextSpacing.shouldConvertDoubleSpaceToPeriod("Привет. ", doubleSpaceEnabled = true))
        assertFalse(ImeTextSpacing.shouldConvertDoubleSpaceToPeriod("Привет ", doubleSpaceEnabled = true, isSpecialField = true))
    }

    @Test
    fun formatsVoiceInsertionSpacingAndCase() {
        assertEquals(
            " Привет мир",
            ImeTextSpacing.formatVoiceInsert("привет мир", beforeCursor = "Скажи,", afterCursor = "", autoCapEnabled = true)
        )
        assertEquals(
            "Привет мир",
            ImeTextSpacing.formatVoiceInsert("привет мир", beforeCursor = "Готово. ", afterCursor = "", autoCapEnabled = true)
        )
        assertEquals(
            " привет ",
            ImeTextSpacing.formatVoiceInsert("привет", beforeCursor = "я сказал", afterCursor = "друг", autoCapEnabled = true)
        )
    }
}
