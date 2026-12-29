package com.voxglass.app.data

import java.util.Locale

object TextPostProcessor {
    private val leadingPunctChars = setOf('"', '\'', '«', '(', '[', '{', '“', '„')
    private val trailingPunctChars = setOf(',', '.', '!', '?', ':', ';', '»', ')', ']', '}', '”', '"', '\'', '…')
    private val sentenceEndChars = setOf('.', '!', '?', '…')
    private val joinPunctTokens = setOf(",", ".", "!", "?", ":", ";", "…", ")", "]", "}", "»", "%")

    fun processWords(
        words: List<TranscriptWord>,
        rules: List<AutoReplaceRule>
    ): List<TranscriptWord> {
        if (words.isEmpty()) return emptyList()
        val normalizedRules = rules
            .filter { it.from.isNotBlank() && it.to.isNotBlank() }
            .map { rule ->
                PreparedRule(
                    tokens = rule.from.trim().split(Regex("\\s+")).map { it.lowercase(Locale.ROOT) },
                    replacement = rule.to.trim()
                )
            }
            .sortedByDescending { it.tokens.size }

        val replaced = if (normalizedRules.isEmpty()) {
            words
        } else {
            applyRulesToWords(words, normalizedRules)
        }

        val deduped = collapseStutters(replaced)
        return fixJoinFlags(deduped)
    }

    fun applyRulesToText(text: String, rules: List<AutoReplaceRule>): String {
        if (text.isBlank() || rules.isEmpty()) return text
        var out = text
        val sorted = rules
            .filter { it.from.isNotBlank() && it.to.isNotBlank() }
            .sortedByDescending { it.from.length }
        for (rule in sorted) {
            val pattern = Regex("(?iu)(?<![\\p{L}\\p{N}])${Regex.escape(rule.from.trim())}(?![\\p{L}\\p{N}])")
            out = pattern.replace(out) { m -> preserveLeadingCase(m.value, rule.to.trim()) }
        }
        return out
    }

    private data class PreparedRule(
        val tokens: List<String>,
        val replacement: String
    )

    private data class SplitToken(
        val leading: String,
        val core: String,
        val trailing: String
    )

    private fun splitPunct(raw: String): SplitToken {
        var start = 0
        var end = raw.length
        while (start < end && raw[start] in leadingPunctChars) start++
        while (end > start && raw[end - 1] in trailingPunctChars) end--
        return SplitToken(
            leading = raw.substring(0, start),
            core = raw.substring(start, end),
            trailing = raw.substring(end)
        )
    }

    private fun isBreakToken(word: TranscriptWord): Boolean =
        word.text == "\n" || word.text == "\n\n"

    private fun preserveLeadingCase(sourceCore: String, replacement: String): String {
        if (sourceCore.isEmpty() || replacement.isEmpty()) return replacement
        val firstSrc = sourceCore[0]
        val firstDst = replacement[0]
        return if (firstSrc.isUpperCase() && firstDst.isLowerCase()) {
            firstDst.titlecase(Locale.ROOT) + replacement.substring(1)
        } else {
            replacement
        }
    }

    private fun applyRulesToWords(
        words: List<TranscriptWord>,
        rules: List<PreparedRule>
    ): List<TranscriptWord> {
        val out = ArrayList<TranscriptWord>(words.size)
        var i = 0
        while (i < words.size) {
            val current = words[i]
            if (isBreakToken(current)) {
                out.add(current)
                i++
                continue
            }

            var matched = false
            for (rule in rules) {
                val len = rule.tokens.size
                if (i + len > words.size) continue

                var allMatch = true
                var firstSplit: SplitToken? = null
                var lastSplit: SplitToken? = null
                for (k in 0 until len) {
                    val w = words[i + k]
                    if (isBreakToken(w)) {
                        allMatch = false
                        break
                    }
                    val sp = splitPunct(w.text)
                    // Internal tokens must not cross sentence-ending punctuation
                    if (k < len - 1 && sp.trailing.any { it in sentenceEndChars || it == ',' || it == ';' || it == ':' }) {
                        allMatch = false
                        break
                    }
                    if (sp.core.lowercase(Locale.ROOT) != rule.tokens[k]) {
                        allMatch = false
                        break
                    }
                    if (k == 0) firstSplit = sp
                    if (k == len - 1) lastSplit = sp
                }

                if (allMatch && firstSplit != null && lastSplit != null) {
                    val firstWord = words[i]
                    val lastWord = words[i + len - 1]
                    val cased = preserveLeadingCase(firstSplit.core, rule.replacement)
                    out.add(
                        TranscriptWord(
                            text = "${firstSplit.leading}$cased${lastSplit.trailing}",
                            start = firstWord.start,
                            end = maxOf(firstWord.end, lastWord.end),
                            join = firstWord.join
                        )
                    )
                    i += len
                    matched = true
                    break
                }
            }

            if (!matched) {
                out.add(current)
                i++
            }
        }
        return out
    }

    private fun collapseStutters(words: List<TranscriptWord>): List<TranscriptWord> {
        if (words.size < 2) return words
        val out = ArrayList<TranscriptWord>(words.size)
        for (word in words) {
            if (isBreakToken(word) || out.isEmpty() || isBreakToken(out.last())) {
                out.add(word)
                continue
            }
            val prev = out.last()
            val prevSplit = splitPunct(prev.text)
            val currSplit = splitPunct(word.text)
            val gap = word.start - prev.end
            val sameWord = prevSplit.core.isNotEmpty() &&
                prevSplit.core.equals(currSplit.core, ignoreCase = true)
            val hasPunctBoundary = prevSplit.trailing.any { it in sentenceEndChars || it == ',' || it == ';' || it == ':' }
            val hasTiming = prev.end > 0f || word.start > 0f
            val isStutter = sameWord &&
                !hasPunctBoundary &&
                currSplit.leading.isEmpty() &&
                prevSplit.core.length >= 2 &&
                (!hasTiming || (gap >= -0.05f && gap < 0.45f))

            if (isStutter) {
                // Keep the longer/better-punctuated instance with full span
                val keepText = if (currSplit.trailing.length >= prevSplit.trailing.length) {
                    "${prevSplit.leading}${prevSplit.core}${currSplit.trailing}"
                } else {
                    prev.text
                }
                out[out.lastIndex] = prev.copy(
                    text = keepText,
                    end = maxOf(prev.end, word.end)
                )
            } else {
                out.add(word)
            }
        }
        return out
    }

    private fun fixJoinFlags(words: List<TranscriptWord>): List<TranscriptWord> {
        if (words.isEmpty()) return words
        return words.mapIndexed { idx, w ->
            if (idx > 0 && !isBreakToken(words[idx - 1]) && w.text in joinPunctTokens) {
                w.copy(join = true)
            } else {
                w
            }
        }
    }
}
