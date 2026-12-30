package com.voxglass.app

import com.voxglass.app.ime.ImeDictionaryEngine
import com.voxglass.app.ime.KeyboardLanguage
import com.voxglass.app.ime.LayoutSwitcher
import com.voxglass.app.ime.SuggestionItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

class ImeDictionaryEngineTest {
    private lateinit var engine: ImeDictionaryEngine

    @Before
    fun setup() {
        engine = ImeDictionaryEngine()
        engine.loadFromLists(
            ru = listOf("привет", "приветствую", "спасибо", "хорошо", "работа", "клавиатура"),
            en = listOf("hello", "help", "keyboard", "settings", "voice", "morning")
        )
    }

    @Test
    fun prefixSuggestionsRespectCaseAndLimit() {
        val suggs = engine.suggest("Пр", KeyboardLanguage.RU, limit = 3)
        assertEquals("Привет", suggs.first().text)
        assertTrue(suggs.any { it.text == "Приветствую" })
    }

    @Test
    fun wrongLayoutDetectionConvertsBothDirections() {
        assertEquals("привет", LayoutSwitcher.convertEnToRu("ghbdtn"))
        assertEquals("hello", LayoutSwitcher.convertRuToEn("руддщ"))

        val ruFromEn = engine.suggest("ghbdtn", KeyboardLanguage.EN)
        assertEquals("привет", ruFromEn.first().text)
        assertEquals(SuggestionItem.Kind.WRONG_LAYOUT, ruFromEn.first().kind)

        val enFromRu = engine.suggest("руддщ", KeyboardLanguage.RU)
        assertEquals("hello", enFromRu.first().text)
        assertEquals(SuggestionItem.Kind.WRONG_LAYOUT, enFromRu.first().kind)
    }

    @Test
    fun conservativeAutocorrectFixesTyposAndSkipsAcronymsOrUrls() {
        assertEquals("hello", engine.autoCorrectCandidate("hllo", KeyboardLanguage.EN))
        assertEquals("Привет", engine.autoCorrectCandidate("Првиет", KeyboardLanguage.RU))
        assertNull(engine.autoCorrectCandidate("USA", KeyboardLanguage.EN))
        assertNull(engine.autoCorrectCandidate("test@mail.ru", KeyboardLanguage.EN))
        assertNull(engine.autoCorrectCandidate("hello", KeyboardLanguage.EN))
    }

    @Test
    fun hotwordsAndUserWordsTakePriority() {
        val suggs = engine.suggest(
            rawPrefix = "vox",
            language = KeyboardLanguage.EN,
            hotwords = listOf("VoxGlass"),
            userWords = listOf("voxel")
        )
        assertEquals("VoxGlass", suggs.first().text)
        assertEquals(SuggestionItem.Kind.HOTWORD, suggs.first().kind)
    }
}
