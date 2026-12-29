package com.voxglass.app.engine

import androidx.compose.runtime.Immutable
import com.voxglass.app.data.AutoReplaceRule
import com.voxglass.app.data.TextPostProcessor
import com.voxglass.app.data.TranscriptWord

@Immutable
data class SubtitleLine(
    val stableText: String,
    val liveTailText: String
) {
    val isNotBlank: Boolean
        get() = stableText.isNotBlank() || liveTailText.isNotBlank()
}

@Immutable
data class SubtitleSnapshot(
    val lines: List<SubtitleLine> = emptyList(),
    val lastUpdateMs: Long = 0L
)

object SubtitleCaptionBuffer {

    private data class TaggedToken(
        val text: String,
        val join: Boolean,
        val isTail: Boolean
    )

    fun recommendedCharsPerLine(isLandscape: Boolean, subtitleFontSp: Int): Int {
        val base = if (isLandscape) 52f else 33f
        val scaled = base * (18f / subtitleFontSp.coerceIn(14, 28).toFloat())
        return scaled.toInt().coerceIn(20, 66)
    }

    fun build(
        committedWords: List<TranscriptWord>,
        openPartial: List<TranscriptWord>,
        tailPartial: List<TranscriptWord>,
        maxLines: Int,
        maxCharsPerLine: Int,
        rules: List<AutoReplaceRule> = emptyList(),
        nowMs: Long = 0L
    ): SubtitleSnapshot {
        val clampedLines = maxLines.coerceIn(1, 3)
        val clampedWidth = maxCharsPerLine.coerceIn(16, 80)

        // Take only recent committed words after the last paragraph break if newer speech exists
        val recentCommitted = extractRecentWindow(committedWords, maxWords = 45)
        val processedStableWords = if (rules.isNotEmpty()) {
            TextPostProcessor.processWords(recentCommitted + openPartial, rules)
        } else {
            recentCommitted + openPartial
        }
        val processedTailWords = if (rules.isNotEmpty()) {
            TextPostProcessor.processWords(tailPartial, rules)
        } else {
            tailPartial
        }

        val tokens = ArrayList<TaggedToken>(processedStableWords.size + processedTailWords.size)
        for (w in processedStableWords) {
            if (w.text == "\n" || w.text == "\n\n") continue
            val t = w.text.replace('\n', ' ').trim()
            if (t.isNotEmpty()) {
                tokens.add(TaggedToken(text = t, join = w.join, isTail = false))
            }
        }
        for (w in processedTailWords) {
            if (w.text == "\n" || w.text == "\n\n") continue
            val t = w.text.replace('\n', ' ').trim()
            if (t.isNotEmpty()) {
                tokens.add(TaggedToken(text = t, join = w.join, isTail = true))
            }
        }

        if (tokens.isEmpty()) {
            return SubtitleSnapshot(lines = emptyList(), lastUpdateMs = 0L)
        }

        // Greedy word-boundary wrapping tracking exact stable/tail split per line
        val wrapped = mutableListOf<SubtitleLine>()
        val stableBuf = StringBuilder()
        val tailBuf = StringBuilder()

        fun currentLen(): Int = stableBuf.length + tailBuf.length

        fun flushLine() {
            val s = stableBuf.toString().trim()
            val t = tailBuf.toString().trimEnd()
            if (s.isNotEmpty() || t.isNotBlank()) {
                // If stable is empty, also trim leading spaces from tail so pill wraps tightly
                val cleanTail = if (s.isEmpty()) t.trimStart() else t
                wrapped.add(SubtitleLine(stableText = s, liveTailText = cleanTail))
            }
            stableBuf.setLength(0)
            tailBuf.setLength(0)
        }

        for (tok in tokens) {
            val hasContentOnLine = currentLen() > 0
            val needsSpace = hasContentOnLine && !tok.join
            val addLen = tok.text.length + if (needsSpace) 1 else 0

            if (hasContentOnLine && currentLen() + addLen > clampedWidth && !tok.join) {
                flushLine()
                if (tok.isTail) {
                    tailBuf.append(tok.text)
                } else {
                    stableBuf.append(tok.text)
                }
            } else {
                val target = if (tok.isTail) tailBuf else stableBuf
                if (needsSpace) {
                    target.append(' ')
                }
                target.append(tok.text)
            }
        }
        flushLine()

        val visible = wrapped
            .filter { it.isNotBlank }
            .takeLast(clampedLines)

        return SubtitleSnapshot(
            lines = visible,
            lastUpdateMs = if (visible.isNotEmpty()) nowMs else 0L
        )
    }

    private fun extractRecentWindow(committedWords: List<TranscriptWord>, maxWords: Int): List<TranscriptWord> {
        if (committedWords.isEmpty()) return emptyList()
        val lastParagraphIdx = committedWords.indexOfLast { it.text == "\n\n" }
        val tailSlice = if (lastParagraphIdx in 0 until committedWords.lastIndex) {
            val afterBreak = committedWords.subList(lastParagraphIdx + 1, committedWords.size)
            if (afterBreak.any { it.text.isNotBlank() && it.text != "\n" }) afterBreak else committedWords
        } else {
            committedWords
        }
        return if (tailSlice.size > maxWords) {
            tailSlice.subList(tailSlice.size - maxWords, tailSlice.size)
        } else {
            tailSlice
        }
    }
}
