package com.voxglass.app

import com.voxglass.app.ime.EnterAction
import com.voxglass.app.ime.KeyType
import com.voxglass.app.ime.KeyboardGeometry
import com.voxglass.app.ime.KeyboardHeightPreset
import com.voxglass.app.ime.KeyboardLanguage
import com.voxglass.app.ime.KeyboardLayouts
import com.voxglass.app.ime.KeyboardPage
import com.voxglass.app.ime.ShiftState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class KeyboardLayoutTest {

    @Test
    fun portraitGeometryMatchesPhotoReference321dp() {
        val geom = KeyboardGeometry.compute(
            showNumberRow = true,
            heightPreset = KeyboardHeightPreset.STANDARD,
            isLandscape = false
        )
        assertEquals(45f, geom.toolbarHeightDp, 0.01f)
        assertEquals(36f, geom.numberRowHeightDp, 0.01f)
        assertEquals(45f, geom.mainRowHeightDp, 0.01f)
        assertEquals(11f, geom.rowGapDp, 0.01f)
        assertEquals(4f, geom.sideMarginDp, 0.01f)
        assertEquals(3.5f, geom.keyGapDp, 0.01f)
        assertEquals(9f, geom.keyCornerRadiusDp, 0.01f)
        assertEquals(321f, geom.totalHeightDp, 0.01f)
    }

    @Test
    fun compactAndTallPresetsAndNoNumberRowScaleProperly() {
        val compact = KeyboardGeometry.compute(true, KeyboardHeightPreset.COMPACT, false)
        val tall = KeyboardGeometry.compute(true, KeyboardHeightPreset.TALL, false)
        val noNum = KeyboardGeometry.compute(false, KeyboardHeightPreset.STANDARD, false)
        val land = KeyboardGeometry.compute(true, KeyboardHeightPreset.STANDARD, true)

        assertTrue(compact.totalHeightDp < 321f)
        assertTrue(tall.totalHeightDp > 321f)
        assertEquals(274f, noNum.totalHeightDp, 0.01f)
        assertTrue(land.totalHeightDp <= 220f)
    }

    @Test
    fun russianLayoutMatches11x11x9WithYoAndHardSignHints() {
        val rows = KeyboardLayouts.buildRows(
            language = KeyboardLanguage.RU,
            page = KeyboardPage.LETTERS,
            showNumberRow = true,
            separateYoKey = false,
            shiftState = ShiftState.OFF,
            enterAction = EnterAction.RETURN
        )
        assertEquals(5, rows.size)
        assertEquals(10, rows[0].size) // number row 1-0
        assertEquals(11, rows[1].size) // й..х
        assertEquals(11, rows[2].size) // ф..э
        assertEquals(11, rows[3].size) // shift + 9 + backspace

        val eKey = rows[1].first { it.output == "е" }
        assertEquals("ё", eKey.hint)
        assertTrue(eKey.altChars.contains("ё"))

        val softKey = rows[3].first { it.output == "ь" }
        assertEquals("ъ", softKey.hint)
        assertTrue(softKey.altChars.contains("ъ"))
    }

    @Test
    fun separateYoKeyProduces12KeyTopRowWithoutHint() {
        val rows = KeyboardLayouts.buildRows(
            language = KeyboardLanguage.RU,
            page = KeyboardPage.LETTERS,
            showNumberRow = false,
            separateYoKey = true,
            shiftState = ShiftState.ONCE,
            enterAction = EnterAction.SEARCH
        )
        assertEquals(4, rows.size)
        assertEquals(12, rows[0].size)
        assertEquals("Ё", rows[0].last().output)
        assertEquals(null, rows[0].first { it.output == "Е" }.hint)
    }

    @Test
    fun symbolsPagesMatchLettersRowCountAndKeepNoHeightJump() {
        val letters = KeyboardLayouts.buildRows(KeyboardLanguage.EN, KeyboardPage.LETTERS, true, false, ShiftState.OFF, EnterAction.DONE)
        val s1 = KeyboardLayouts.buildRows(KeyboardLanguage.EN, KeyboardPage.SYMBOLS_1, true, false, ShiftState.OFF, EnterAction.DONE)
        val s2 = KeyboardLayouts.buildRows(KeyboardLanguage.EN, KeyboardPage.SYMBOLS_2, true, false, ShiftState.OFF, EnterAction.DONE)
        assertEquals(letters.size, s1.size)
        assertEquals(letters.size, s2.size)
    }

    @Test
    fun urlAndEmailFieldsCustomizeBottomKeys() {
        val urlRows = KeyboardLayouts.buildRows(KeyboardLanguage.EN, KeyboardPage.LETTERS, true, false, ShiftState.OFF, EnterAction.GO, isUrlField = true)
        val emailRows = KeyboardLayouts.buildRows(KeyboardLanguage.EN, KeyboardPage.LETTERS, true, false, ShiftState.OFF, EnterAction.NEXT, isEmailField = true)
        assertTrue(urlRows.last().any { it.output == "/" })
        assertTrue(urlRows.last().first { it.type == KeyType.PERIOD }.altChars.contains(".com"))
        assertTrue(emailRows.last().any { it.output == "@" })
        assertTrue(emailRows.last().first { it.type == KeyType.PERIOD }.altChars.contains("@gmail.com"))
    }
}
