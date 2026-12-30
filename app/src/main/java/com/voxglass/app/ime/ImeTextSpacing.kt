package com.voxglass.app.ime

/**
 * Pure text-spacing, auto-capitalization, double-space period, and cursor-word helpers
 * for VoxGlass Keyboard and Voice Input.
 */
object ImeTextSpacing {
    private val sentenceTerminators = setOf('.', '!', '?', '…')
    private val tightenPunct = setOf(',', '.', '!', '?', ':', ';', '%', ')', ']', '}', '»', '…')
    private val wordChars = Regex("[\\p{L}\\p{N}'’-]")

    fun isWordChar(ch: Char): Boolean = ch.isLetterOrDigit() || ch == '\'' || ch == '’' || ch == '-'

    fun extractCurrentWord(beforeCursor: CharSequence): String {
        if (beforeCursor.isEmpty()) return ""
        var i = beforeCursor.length
        while (i > 0 && isWordChar(beforeCursor[i - 1])) {
            i--
        }
        return beforeCursor.subSequence(i, beforeCursor.length).toString()
    }

    fun shouldAutoCapitalize(
        beforeCursor: CharSequence,
        autoCapEnabled: Boolean,
        isSpecialNoCapField: Boolean = false
    ): Boolean {
        if (!autoCapEnabled || isSpecialNoCapField) return false
        var i = beforeCursor.length - 1
        while (i >= 0 && (beforeCursor[i] == ' ' || beforeCursor[i] == '\t')) {
            i--
        }
        if (i < 0) return true
        val ch = beforeCursor[i]
        return ch == '\n' || ch in sentenceTerminators
    }

    fun isTightenPunct(ch: Char): Boolean = ch in tightenPunct

    fun shouldConvertDoubleSpaceToPeriod(
        beforeCursor: CharSequence,
        doubleSpaceEnabled: Boolean,
        isSpecialField: Boolean = false
    ): Boolean {
        if (!doubleSpaceEnabled || isSpecialField) return false
        if (beforeCursor.length < 2) return false
        if (beforeCursor[beforeCursor.length - 1] != ' ') return false
        val prev = beforeCursor[beforeCursor.length - 2]
        return prev.isLetterOrDigit() || prev == ')' || prev == '"' || prev == '»'
    }

    fun formatVoiceInsert(
        rawText: String,
        beforeCursor: CharSequence,
        afterCursor: CharSequence,
        autoCapEnabled: Boolean
    ): String {
        val cleaned = rawText.trim().replace(Regex("\\s+"), " ")
        if (cleaned.isEmpty()) return ""

        val needsCap = shouldAutoCapitalize(beforeCursor, autoCapEnabled, isSpecialNoCapField = false)
        val cased = if (needsCap && cleaned[0].isLowerCase()) {
            cleaned[0].uppercaseChar() + cleaned.substring(1)
        } else {
            cleaned
        }

        val lastChar = beforeCursor.lastOrNull()
        val startsWithPunct = isTightenPunct(cased[0])
        val needsLeadingSpace = lastChar != null &&
            !lastChar.isWhitespace() &&
            lastChar !in setOf('(', '[', '{', '«', '"', '\'') &&
            !startsWithPunct

        val nextChar = afterCursor.firstOrNull()
        val needsTrailingSpace = nextChar != null &&
            !nextChar.isWhitespace() &&
            !isTightenPunct(nextChar)

        return buildString {
            if (needsLeadingSpace) append(' ')
            append(cased)
            if (needsTrailingSpace) append(' ')
        }
    }

    fun wordDeleteLength(beforeCursor: CharSequence): Int {
        if (beforeCursor.isEmpty()) return 0
        var i = beforeCursor.length
        while (i > 0 && beforeCursor[i - 1].isWhitespace()) i--
        while (i > 0 && isWordChar(beforeCursor[i - 1])) i--
        if (i == beforeCursor.length) {
            i = (beforeCursor.length - 1).coerceAtLeast(0)
        }
        return beforeCursor.length - i
    }
}
