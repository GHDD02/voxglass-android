package com.voxglass.app

import com.voxglass.app.data.AutoReplaceRule
import com.voxglass.app.data.TextPostProcessor
import com.voxglass.app.data.TranscriptWord
import com.voxglass.app.data.joinWordsPlain
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TextPostProcessorTest {

    @Test
    fun singleAndMultiWordAutoReplacePreservesCaseAndPunctuation() {
        val words = listOf(
            TranscriptWord("Тайни", 0.0f, 0.3f),
            TranscriptWord("аср,", 0.32f, 0.6f),
            TranscriptWord("привет", 0.7f, 1.0f),
            TranscriptWord("кубернетес!", 1.05f, 1.5f)
        )
        val rules = listOf(
            AutoReplaceRule("тайни аср", "TinyASR"),
            AutoReplaceRule("кубернетес", "Kubernetes")
        )
        val out = TextPostProcessor.processWords(words, rules)
        assertEquals("TinyASR, привет Kubernetes!", joinWordsPlain(out))
        assertEquals(0.0f, out[0].start, 0.001f)
        assertEquals(0.6f, out[0].end, 0.001f)
    }

    @Test
    fun collapsesQuickStutterDuplicatesButKeepsIntentionalPauseRepeat() {
        val words = listOf(
            TranscriptWord("привет", 0.0f, 0.3f),
            TranscriptWord("привет", 0.45f, 0.7f), // gap 0.15s -> stutter
            TranscriptWord("да,", 1.0f, 1.2f),
            TranscriptWord("да", 1.3f, 1.5f),      // punctuation boundary -> keep
            TranscriptWord("жди", 2.0f, 2.3f),
            TranscriptWord("жди", 3.2f, 3.5f)      // gap 0.9s -> intentional repeat
        )
        val out = TextPostProcessor.processWords(words, emptyList())
        assertEquals("привет да, да жди жди", joinWordsPlain(out))
    }

    @Test
    fun fixesJoinFlagOnStandalonePunctuation() {
        val words = listOf(
            TranscriptWord("Привет", 0.0f, 0.3f, join = false),
            TranscriptWord(",", 0.3f, 0.35f, join = false),
            TranscriptWord("мир", 0.4f, 0.7f, join = false),
            TranscriptWord("!", 0.7f, 0.75f, join = false)
        )
        val out = TextPostProcessor.processWords(words, emptyList())
        assertTrue(out[1].join)
        assertTrue(out[3].join)
        assertEquals("Привет, мир!", joinWordsPlain(out))
    }

    @Test
    fun applyRulesToTextUsesWordBoundariesForCyrillicAndLatin() {
        val rules = listOf(AutoReplaceRule("бот", "VoxGlass"))
        assertEquals("Привет VoxGlass и работа", TextPostProcessor.applyRulesToText("Привет бот и работа", rules))
    }
}
