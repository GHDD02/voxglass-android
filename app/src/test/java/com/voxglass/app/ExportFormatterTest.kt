package com.voxglass.app

import com.voxglass.app.data.Bookmark
import com.voxglass.app.data.ExportFormat
import com.voxglass.app.data.ExportFormatter
import com.voxglass.app.data.TranscriptRecord
import com.voxglass.app.data.TranscriptSource
import com.voxglass.app.data.TranscriptWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ExportFormatterTest {

    private val sampleRecord = TranscriptRecord(
        id = "rec-1",
        title = "Встреча: Итоги/Q4",
        createdAtMillis = 1767000000000L,
        source = TranscriptSource.MICROPHONE,
        language = "ru",
        durationSec = 14.5f,
        words = listOf(
            TranscriptWord("Привет,", 0.2f, 0.7f),
            TranscriptWord("это", 0.7f, 1.0f),
            TranscriptWord("проверка", 1.0f, 1.6f),
            TranscriptWord("TinyASR", 1.6f, 2.2f),
            TranscriptWord(".", 2.2f, 2.3f, join = true),
            TranscriptWord("\n\n", 2.3f, 2.4f, join = true),
            TranscriptWord("Second", 5.0f, 5.4f),
            TranscriptWord("paragraph", 5.4f, 6.0f),
            TranscriptWord("works", 6.0f, 6.4f),
            TranscriptWord("great!", 6.4f, 6.9f)
        ),
        bookmarks = listOf(
            Bookmark("bm-1", 1.6f, "Название движка", 3)
        )
    )

    @Test
    fun txtRespectsJoinAndParagraphsAndBookmarks() {
        val txt = ExportFormatter.format(sampleRecord, ExportFormat.TXT, includeTimestamps = true, includeBookmarks = true)
        assertTrue(txt.contains("[00:00] Привет, это проверка TinyASR."))
        assertTrue(txt.contains("\n\n[00:05] Second paragraph works great!"))
        assertTrue(txt.contains("★ [00:01] Название движка"))
    }

    @Test
    fun markdownContainsHeadersAndBookmarksSection() {
        val md = ExportFormatter.format(sampleRecord, ExportFormat.MARKDOWN, includeTimestamps = true, includeBookmarks = true)
        assertTrue(md.startsWith("# Встреча: Итоги/Q4"))
        assertTrue(md.contains("## ★ Закладки"))
        assertTrue(md.contains("## Расшифровка"))
        assertTrue(md.contains("TinyASR."))
    }

    @Test
    fun srtUsesCommaTimecodesAndSplitsParagraphs() {
        val srt = ExportFormatter.format(sampleRecord, ExportFormat.SRT)
        assertTrue(srt.contains("1\n00:00:00,200 --> 00:00:02,300\nПривет, это проверка TinyASR."))
        assertTrue(srt.contains("2\n00:00:05,000 --> 00:00:06,900\nSecond paragraph works great!"))
    }

    @Test
    fun vttStartsWithHeaderAndUsesDotTimecodes() {
        val vtt = ExportFormatter.format(sampleRecord, ExportFormat.VTT)
        assertTrue(vtt.startsWith("WEBVTT\n"))
        assertTrue(vtt.contains("00:00:00.200 --> 00:00:02.300"))
        assertTrue(vtt.contains("00:00:05.000 --> 00:00:06.900"))
    }

    @Test
    fun buildSafeFileNameReplacesInvalidChars() {
        val name = ExportFormatter.buildSafeFileName("Встреча: Итоги/Q4*?", ExportFormat.SRT)
        assertEquals("Встреча_ Итоги_Q4_.srt", name)
    }
}
