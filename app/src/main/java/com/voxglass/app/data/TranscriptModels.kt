package com.voxglass.app.data

import androidx.compose.runtime.Immutable
import kotlinx.serialization.Serializable

@Serializable
enum class TranscriptSource(val label: String) {
    MICROPHONE("Микрофон"),
    SYSTEM("Система"),
    FILE("Файл")
}

@Serializable
enum class LanguageMode(val code: String, val label: String) {
    AUTO("auto", "Авто RU/EN"),
    RU("ru", "Русский"),
    EN("en", "English")
}

@Serializable
enum class HistoryFilter(val label: String) {
    ALL("Все"),
    FAVORITES("Избранное"),
    MICROPHONE("Микрофон"),
    SYSTEM("Система"),
    FILES("Файлы")
}

@Serializable
enum class ExportFormat(val label: String, val extension: String, val mimeType: String) {
    TXT("TXT", "txt", "text/plain"),
    MARKDOWN("Markdown", "md", "text/markdown"),
    SRT("SRT", "srt", "application/x-subrip"),
    VTT("WebVTT", "vtt", "text/vtt")
}

@Immutable
@Serializable
data class TranscriptWord(
    val text: String,
    val start: Float,
    val end: Float,
    val join: Boolean = false
)

@Immutable
@Serializable
data class Bookmark(
    val id: String,
    val timeSec: Float,
    val label: String,
    val wordIndex: Int = -1
)

@Immutable
@Serializable
data class TranscriptRecord(
    val id: String,
    val title: String,
    val createdAtMillis: Long,
    val source: TranscriptSource,
    val language: String,
    val durationSec: Float,
    val words: List<TranscriptWord>,
    val bookmarks: List<Bookmark> = emptyList(),
    val waveform: List<Float> = emptyList(),
    val audioPath: String? = null,
    val isFavorite: Boolean = false
) {
    val wordCount: Int
        get() = words.count { it.text.isNotBlank() && it.text != "\n" && it.text != "\n\n" }
}

@Immutable
data class ParagraphBlock(
    val startSec: Float,
    val startWordIndex: Int,
    val endWordIndex: Int,
    val words: List<IndexedWord>
)

@Immutable
data class IndexedWord(
    val index: Int,
    val word: TranscriptWord
)

fun formatDuration(sec: Float): String {
    val total = sec.coerceAtLeast(0f).toInt()
    val hours = total / 3600
    val minutes = (total % 3600) / 60
    val seconds = total % 60
    return if (hours > 0) {
        "%d:%02d:%02d".format(hours, minutes, seconds)
    } else {
        "%02d:%02d".format(minutes, seconds)
    }
}

fun buildParagraphs(words: List<TranscriptWord>): List<ParagraphBlock> {
    if (words.isEmpty()) return emptyList()
    val blocks = mutableListOf<ParagraphBlock>()
    val current = mutableListOf<IndexedWord>()

    fun flush() {
        if (current.isNotEmpty()) {
            blocks.add(
                ParagraphBlock(
                    startSec = current.first().word.start,
                    startWordIndex = current.first().index,
                    endWordIndex = current.last().index,
                    words = current.toList()
                )
            )
            current.clear()
        }
    }

    words.forEachIndexed { index, word ->
        if (word.text == "\n\n" || word.text == "\n") {
            flush()
        } else {
            current.add(IndexedWord(index, word))
        }
    }
    flush()
    return blocks
}

fun joinWordsPlain(words: List<TranscriptWord>): String {
    val sb = StringBuilder()
    var atLineStart = true
    for (w in words) {
        val t = w.text
        if (t == "\n\n") {
            if (sb.isNotEmpty() && !sb.endsWith("\n\n")) {
                if (sb.endsWith("\n")) sb.append('\n') else sb.append("\n\n")
            }
            atLineStart = true
            continue
        }
        if (t == "\n") {
            if (sb.isNotEmpty() && !sb.endsWith("\n")) {
                sb.append('\n')
            }
            atLineStart = true
            continue
        }
        if (!atLineStart && !w.join && !t.startsWith("\n")) {
            sb.append(' ')
        }
        sb.append(t)
        atLineStart = t.endsWith("\n")
    }
    return sb.toString().trim()
}
