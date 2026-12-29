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

    private const val SCENE_PAUSE_GAP_SEC = 2.5f
    private const val MAX_DIALOGUE_AGE_SEC = 7.5f

    private data class TaggedToken(
        val text: String,
        val join: Boolean,
        val isTail: Boolean
    )

    fun recommendedCharsPerLine(isLandscape: Boolean, subtitleFontSp: Int): Int {
        // Tuned conservatively for wide Cyrillic glyphs (Ш, Щ, Ж, Ю, М)
        val base = if (isLandscape) 46f else 29f
        val scaled = base * (18f / subtitleFontSp.coerceIn(14, 28).toFloat())
        return scaled.toInt().coerceIn(18, 60)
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

        val recentCommitted = extractRecentWindow(committedWords, openPartial, tailPartial, maxWords = 45)
        val stableRaw = recentCommitted + openPartial
        val combinedRaw = stableRaw + tailPartial

        val tokens = if (rules.isNotEmpty() && combinedRaw.isNotEmpty()) {
            buildUnifiedTokensWithRules(stableRaw, tailPartial, rules)
        } else {
            buildPlainTokens(stableRaw, isTail = false) + buildPlainTokens(tailPartial, isTail = true)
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

    private fun buildPlainTokens(words: List<TranscriptWord>, isTail: Boolean): List<TaggedToken> {
        if (words.isEmpty()) return emptyList()
        val out = ArrayList<TaggedToken>(words.size)
        for (w in words) {
            if (w.text == "\n" || w.text == "\n\n") continue
            val t = w.text.replace('\n', ' ').trim()
            if (t.isNotEmpty()) {
                out.add(TaggedToken(text = t, join = w.join, isTail = isTail))
            }
        }
        return out
    }

    /**
     * Applies AutoReplace rules across the combined [stable + tail] stream so multi-word rules
     * straddling the live boundary take effect immediately, preserving `isTail` styling.
     */
    private fun buildUnifiedTokensWithRules(
        stableWords: List<TranscriptWord>,
        tailWords: List<TranscriptWord>,
        rules: List<AutoReplaceRule>
    ): List<TaggedToken> {
        val cleanStable = stableWords.filter { it.text != "\n" && it.text != "\n\n" && it.text.isNotBlank() }
        val cleanTail = tailWords.filter { it.text != "\n" && it.text != "\n\n" && it.text.isNotBlank() }
        val all = cleanStable + cleanTail
        if (all.isEmpty()) return emptyList()

        // Mark tail words via unique sentinel timestamps only when tail exists, or track start/end boundary
        val tailStartSec = cleanTail.firstOrNull()?.start
        val tailBoundaryCount = cleanStable.size

        // Tag via placeholder map using index-less rule processing + exact prefix check when possible
        val processedStable = TextPostProcessor.processWords(cleanStable, rules)
        val processedTail = TextPostProcessor.processWords(cleanTail, rules)

        // Detect if a multi-word rule spans stable -> tail boundary
        val unified = TextPostProcessor.processWords(all, rules)
        if (unified.size == processedStable.size + processedTail.size) {
            return buildPlainTokens(processedStable, isTail = false) + buildPlainTokens(processedTail, isTail = true)
        }

        // Cross-boundary replacement occurred: match stable prefix length, mark remaining tokens as tail
        val out = ArrayList<TaggedToken>(unified.size)
        var matchedPrefix = 0
        while (matchedPrefix < unified.size && matchedPrefix < processedStable.size &&
            unified[matchedPrefix].text == processedStable[matchedPrefix].text
        ) {
            matchedPrefix++
        }
        unified.forEachIndexed { idx, w ->
            val t = w.text.replace('\n', ' ').trim()
            if (t.isNotEmpty()) {
                val isTail = when {
                    tailStartSec != null && idx >= matchedPrefix && w.end >= tailStartSec -> true
                    tailBoundaryCount == 0 -> true
                    else -> idx >= matchedPrefix && cleanTail.isNotEmpty()
                }
                out.add(TaggedToken(text = t, join = w.join, isTail = isTail))
            }
        }
        return out
    }

    private fun extractRecentWindow(
        committedWords: List<TranscriptWord>,
        openPartial: List<TranscriptWord>,
        tailPartial: List<TranscriptWord>,
        maxWords: Int
    ): List<TranscriptWord> {
        if (committedWords.isEmpty()) return emptyList()

        val firstPartial = openPartial.firstOrNull { it.text != "\n" && it.text != "\n\n" && it.text.isNotBlank() }
            ?: tailPartial.firstOrNull { it.text != "\n" && it.text != "\n\n" && it.text.isNotBlank() }
        val lastPartial = tailPartial.lastOrNull { it.text != "\n" && it.text != "\n\n" && it.text.isNotBlank() }
            ?: openPartial.lastOrNull { it.text != "\n" && it.text != "\n\n" && it.text.isNotBlank() }

        val lastCommitted = committedWords.lastOrNull { it.text != "\n" && it.text != "\n\n" && it.text.isNotBlank() }
            ?: return emptyList()

        val hasTiming = lastCommitted.end > 0f || (firstPartial?.start ?: 0f) > 0f
        if (hasTiming && firstPartial != null && firstPartial.start > 0f &&
            (firstPartial.start - lastCommitted.end) > SCENE_PAUSE_GAP_SEC
        ) {
            // New movie scene started after a pause — clear ghost words from the previous scene
            return emptyList()
        }

        val referenceEndSec = maxOf(lastCommitted.end, lastPartial?.end ?: 0f)
        val collected = ArrayList<TranscriptWord>(minOf(maxWords, committedWords.size))
        var prevKeptWord: TranscriptWord? = null

        for (i in committedWords.lastIndex downTo 0) {
            val w = committedWords[i]
            if (w.text == "\n\n") {
                if (collected.isNotEmpty()) break
                continue
            }
            if (w.text == "\n" || w.text.isBlank()) {
                continue
            }
            if (hasTiming) {
                if (prevKeptWord != null && (prevKeptWord.start - w.end) > SCENE_PAUSE_GAP_SEC) {
                    break
                }
                if (referenceEndSec > 0f && w.end > 0f && (referenceEndSec - w.end) > MAX_DIALOGUE_AGE_SEC) {
                    break
                }
            }
            collected.add(w)
            prevKeptWord = w
            if (collected.size >= maxWords) break
        }

        collected.reverse()
        return collected
    }
}
