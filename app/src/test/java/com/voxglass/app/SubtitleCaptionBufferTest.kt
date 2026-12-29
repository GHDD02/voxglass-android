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
    }
}
