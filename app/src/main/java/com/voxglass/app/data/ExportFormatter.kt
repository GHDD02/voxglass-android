package com.voxglass.app.data

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object ExportFormatter {

    fun format(
        record: TranscriptRecord,
        format: ExportFormat,
        includeTimestamps: Boolean = true,
        includeBookmarks: Boolean = true
    ): String {
        return when (format) {
            ExportFormat.TXT -> formatTxt(record, includeTimestamps, includeBookmarks)
            ExportFormat.MARKDOWN -> formatMarkdown(record, includeTimestamps, includeBookmarks)
            ExportFormat.SRT -> formatSrt(record)
            ExportFormat.VTT -> formatVtt(record)
        }
    }

    private fun formatTxt(
        record: TranscriptRecord,
        includeTimestamps: Boolean,
        includeBookmarks: Boolean
    ): String {
        val sb = StringBuilder()
        val paragraphs = buildParagraphs(record.words)
        paragraphs.forEachIndexed { idx, p ->
            if (idx > 0) sb.append("\n\n")
            if (includeTimestamps) {
                sb.append('[').append(formatDuration(p.startSec)).append("] ")
            }
            sb.append(joinParagraph(p.words))
        }
        if (includeBookmarks && record.bookmarks.isNotEmpty()) {
            sb.append("\n\n--- Метки ---\n")
            record.bookmarks.sortedBy { it.timeSec }.forEach { b ->
                sb.append("★ [").append(formatDuration(b.timeSec)).append("] ").append(b.label).append('\n')
            }
        }
        return sb.toString().trim()
    }

    private fun formatMarkdown(
        record: TranscriptRecord,
        includeTimestamps: Boolean,
        includeBookmarks: Boolean
    ): String {
        val sb = StringBuilder()
        val dateStr = SimpleDateFormat("dd.MM.yyyy HH:mm", Locale.forLanguageTag("ru")).format(Date(record.createdAtMillis))
        sb.append("# ").append(record.title).append("\n\n")
        sb.append("- **Источник:** ").append(record.source.label).append('\n')
        sb.append("- **Язык:** ").append(record.language.uppercase(Locale.ROOT)).append('\n')
        sb.append("- **Длительность:** ").append(formatDuration(record.durationSec)).append('\n')
        sb.append("- **Дата:** ").append(dateStr).append("\n\n")

        if (includeBookmarks && record.bookmarks.isNotEmpty()) {
            sb.append("## ★ Закладки\n\n")
            record.bookmarks.sortedBy { it.timeSec }.forEach { b ->
                sb.append("- `").append(formatDuration(b.timeSec)).append("` — ").append(b.label).append('\n')
            }
            sb.append('\n')
        }

        sb.append("## Расшифровка\n\n")
        val paragraphs = buildParagraphs(record.words)
        paragraphs.forEachIndexed { idx, p ->
            if (idx > 0) sb.append("\n\n")
            if (includeTimestamps) {
                sb.append("**`[").append(formatDuration(p.startSec)).append("]`** ")
            }
            sb.append(joinParagraph(p.words))
        }
        return sb.toString().trim()
    }

    private fun formatSrt(record: TranscriptRecord): String {
        val cues = buildSubtitleCues(record.words)
        if (cues.isEmpty()) return ""
        val sb = StringBuilder()
        cues.forEachIndexed { index, cue ->
            if (index > 0) sb.append("\n\n")
            sb.append(index + 1).append('\n')
            sb.append(formatSubtitleTime(cue.start, ',')).append(" --> ").append(formatSubtitleTime(cue.end, ','))
            sb.append('\n').append(cue.text)
        }
        return sb.toString()
    }

    private fun formatVtt(record: TranscriptRecord): String {
        val cues = buildSubtitleCues(record.words)
        val sb = StringBuilder("WEBVTT\n")
        cues.forEachIndexed { index, cue ->
            sb.append('\n').append(index + 1).append('\n')
            sb.append(formatSubtitleTime(cue.start, '.')).append(" --> ").append(formatSubtitleTime(cue.end, '.'))
            sb.append('\n').append(cue.text).append('\n')
        }
        return sb.toString().trimEnd()
    }

    private data class SubtitleCue(val start: Float, val end: Float, val text: String)

    private fun buildSubtitleCues(words: List<TranscriptWord>): List<SubtitleCue> {
        val cues = mutableListOf<SubtitleCue>()
        val current = mutableListOf<TranscriptWord>()

        fun flush() {
            if (current.isEmpty()) return
            val start = current.first().start
            val end = maxOf(current.last().end, start + 0.4f)
            val text = joinWordsPlain(current)
            if (text.isNotEmpty()) {
                cues.add(SubtitleCue(start, end, text))
            }
            current.clear()
        }

        for (w in words) {
            if (w.text == "\n" || w.text == "\n\n") {
                flush()
                continue
            }
            if (current.isNotEmpty()) {
                val elapsed = w.end - current.first().start
                val gap = w.start - current.last().end
                val curLen = current.sumOf { it.text.length + 1 }
                if (elapsed >= 4.2f || gap >= 1.2f || curLen + w.text.length > 74 || current.size >= 11) {
                    flush()
                }
            }
            current.add(w)
            if (w.text.endsWith(".") || w.text.endsWith("!") || w.text.endsWith("?")) {
                if (current.size >= 4 || (w.end - current.first().start) >= 2.0f) {
                    flush()
                }
            }
        }
        flush()
        if (cues.size > 1) {
            for (i in 0 until cues.lastIndex) {
                val cur = cues[i]
                val next = cues[i + 1]
                if (cur.end >= next.start && next.start > cur.start + 0.05f) {
                    cues[i] = cur.copy(end = next.start - 0.01f)
                }
            }
        }
        return cues.map { cue -> cue.copy(text = wrapTwoLines(cue.text, maxLineChars = 42)) }
    }

    private fun wrapTwoLines(text: String, maxLineChars: Int): String {
        val clean = text.trim()
        if (clean.length <= maxLineChars || clean.contains('\n')) return clean
        val mid = clean.length / 2
        var bestSpace = -1
        var bestDist = Int.MAX_VALUE
        for (i in clean.indices) {
            if (clean[i] == ' ') {
                val dist = kotlin.math.abs(i - mid)
                if (dist < bestDist) {
                    bestDist = dist
                    bestSpace = i
                }
            }
        }
        return if (bestSpace in 1 until clean.lastIndex) {
            clean.substring(0, bestSpace).trimEnd() + "\n" + clean.substring(bestSpace + 1).trimStart()
        } else {
            clean
        }
    }

    private fun joinParagraph(words: List<IndexedWord>): String {
        val sb = StringBuilder()
        words.forEachIndexed { idx, iw ->
            if (idx > 0 && !iw.word.join) sb.append(' ')
            sb.append(iw.word.text)
        }
        return sb.toString()
    }

    internal fun formatSubtitleTime(seconds: Float, msSeparator: Char): String {
        val totalMs = kotlin.math.round(seconds.coerceAtLeast(0f).toDouble() * 1000.0).toLong()
        val hours = totalMs / 3_600_000
        val minutes = (totalMs % 3_600_000) / 60_000
        val secs = (totalMs % 60_000) / 1000
        val ms = totalMs % 1000
        return "%02d:%02d:%02d%c%03d".format(hours, minutes, secs, msSeparator, ms)
    }

    fun buildSafeFileName(title: String, format: ExportFormat): String {
        val clean = title
            .replace(Regex("[\\\\/:*?\"<>|]+"), "_")
            .trim()
            .ifEmpty { "voxglass_transcript" }
            .take(64)
        return "$clean.${format.extension}"
    }
}
