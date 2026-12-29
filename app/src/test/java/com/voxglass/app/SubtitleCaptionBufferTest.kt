package com.voxglass.app

import com.voxglass.app.data.AutoReplaceRule
import com.voxglass.app.data.TranscriptWord
import com.voxglass.app.engine.SubtitleCaptionBuffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SubtitleCaptionBufferTest {

    @Test
    fun wrapsIntoIndependentPerLineBlocksWithStableAndTailSplit() {
        val committed = listOf(
            TranscriptWord("Мы", 0.0f, 0.2f),
            TranscriptWord("встретимся", 0.25f, 0.7f),
            TranscriptWord("у", 0.75f, 0.8f),
            TranscriptWord("главного", 0.85f, 1.3f),
            TranscriptWord("входа", 1.35f, 1.7f)
        )
        val open = listOf(TranscriptWord("в", 1.75f, 1.8f))
        val tail = listOf(TranscriptWord("семь", 1.85f, 2.1f), TranscriptWord("вечера", 2.15f, 2.5f))

        val snap = SubtitleCaptionBuffer.build(
            committedWords = committed,
            openPartial = open,
            tailPartial = tail,
            maxLines = 2,
            maxCharsPerLine = 26,
            nowMs = 1234L
        )

        assertEquals(2, snap.lines.size)
        assertEquals(1234L, snap.lastUpdateMs)
        assertTrue(snap.lines.all { it.isNotBlank })
        assertTrue(snap.lines[0].stableText.isNotEmpty())
        assertTrue(snap.lines[1].liveTailText.contains("семь"))
    }

    @Test
    fun respectsMaxLinesAndAppliesAutoReplaceLive() {
        val committed = listOf(
            TranscriptWord("первая", 0.0f, 0.3f),
            TranscriptWord("длинная", 0.35f, 0.7f),
            TranscriptWord("строка", 0.75f, 1.0f),
            TranscriptWord("вторая", 1.1f, 1.4f),
            TranscriptWord("строка", 1.45f, 1.7f),
            TranscriptWord("проверка", 1.8f, 2.1f),
            TranscriptWord("тайни", 2.2f, 2.5f),
            TranscriptWord("аср", 2.55f, 2.9f)
        )
        val snap = SubtitleCaptionBuffer.build(
            committedWords = committed,
            openPartial = emptyList(),
            tailPartial = emptyList(),
            maxLines = 1,
            maxCharsPerLine = 22,
            rules = listOf(AutoReplaceRule("тайни аср", "TinyASR")),
            nowMs = 5000L
        )

        assertEquals(1, snap.lines.size)
        assertTrue(snap.lines[0].stableText.contains("TinyASR"))
    }

    @Test
    fun returnsEmptyWhenNoTokensPresent() {
        val snap = SubtitleCaptionBuffer.build(
            committedWords = listOf(TranscriptWord("\n\n", 0f, 0f)),
            openPartial = emptyList(),
            tailPartial = emptyList(),
            maxLines = 2,
            maxCharsPerLine = 32,
            nowMs = 999L
        )
        assertTrue(snap.lines.isEmpty())
        assertEquals(0L, snap.lastUpdateMs)
    }

    @Test
    fun recommendedCharsScalesWithOrientationAndFontSize() {
        val portrait = SubtitleCaptionBuffer.recommendedCharsPerLine(isLandscape = false, subtitleFontSp = 18)
        val landscape = SubtitleCaptionBuffer.recommendedCharsPerLine(isLandscape = true, subtitleFontSp = 18)
        val bigFont = SubtitleCaptionBuffer.recommendedCharsPerLine(isLandscape = true, subtitleFontSp = 24)
        assertTrue(landscape > portrait)
        assertTrue(bigFont < landscape)
        assertTrue(portrait <= 30)
    }

    @Test
    fun clearsGhostWordsAfterScenePauseGap() {
        val committed = listOf(
            TranscriptWord("Прошлая", 1.0f, 1.4f),
            TranscriptWord("сцена", 1.5f, 1.9f),
            TranscriptWord("завершена.", 2.0f, 2.5f)
        )
        val newScene = listOf(
            TranscriptWord("Новая", 6.0f, 6.4f),
            TranscriptWord("реплика", 6.5f, 6.9f)
        )
        val snap = SubtitleCaptionBuffer.build(
            committedWords = committed,
            openPartial = newScene,
            tailPartial = emptyList(),
            maxLines = 2,
            maxCharsPerLine = 40,
            nowMs = 9000L
        )
        assertEquals(1, snap.lines.size)
        assertEquals("Новая реплика", snap.lines[0].stableText)
    }

    @Test
    fun appliesMultiWordAutoReplaceAcrossOpenAndTailBoundary() {
        val open = listOf(TranscriptWord("Привет,", 0.0f, 0.4f), TranscriptWord("тайни", 0.5f, 0.8f))
        val tail = listOf(TranscriptWord("аср", 0.9f, 1.2f))
        val snap = SubtitleCaptionBuffer.build(
            committedWords = emptyList(),
            openPartial = open,
            tailPartial = tail,
            maxLines = 2,
            maxCharsPerLine = 40,
            rules = listOf(AutoReplaceRule("тайни аср", "TinyASR")),
            nowMs = 2000L
        )
        val fullLine = snap.lines.joinToString(" ") { it.stableText + it.liveTailText }
        assertTrue("Expected TinyASR in '$fullLine'", fullLine.contains("TinyASR"))
    }

    @Test
    fun dropsOldCommittedWordsOlderThanDialogueAgeLimit() {
        val committed = listOf(
            TranscriptWord("Старая", 0.0f, 0.5f),
            TranscriptWord("строка", 0.6f, 1.0f),
            TranscriptWord("Середина", 3.0f, 3.5f),
            TranscriptWord("потока", 3.6f, 4.0f),
            TranscriptWord("Свежее", 6.0f, 6.5f),
            TranscriptWord("слово", 6.6f, 7.0f),
            TranscriptWord("прямо", 8.0f, 8.4f),
            TranscriptWord("сейчас", 8.5f, 9.0f)
        )
        val snap = SubtitleCaptionBuffer.build(
            committedWords = committed,
            openPartial = emptyList(),
            tailPartial = emptyList(),
            maxLines = 3,
            maxCharsPerLine = 40,
            nowMs = 10_000L
        )
        val joined = snap.lines.joinToString(" ") { it.stableText + it.liveTailText }
        assertTrue(!joined.contains("Старая"))
        assertTrue(joined.contains("Свежее"))
    }
}
