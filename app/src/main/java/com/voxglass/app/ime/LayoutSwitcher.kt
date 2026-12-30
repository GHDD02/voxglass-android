package com.voxglass.app.ime

/**
 * Bidirectional RU (ЙЦУКЕН) <-> EN (QWERTY) wrong-layout transliterator.
 * Strictly Russian and English only.
 */
object LayoutSwitcher {
    private const val EN_CHARS = "qwertyuiop[]asdfghjkl;'zxcvbnm,.`"
    private const val RU_CHARS = "йцукенгшщзхъфывапролджэячсмитьбюё"

    private val enToRu: Map<Char, Char> = buildMap {
        for (i in EN_CHARS.indices) {
            put(EN_CHARS[i], RU_CHARS[i])
        }
    }

    private val ruToEn: Map<Char, Char> = buildMap {
        for (i in RU_CHARS.indices) {
            put(RU_CHARS[i], EN_CHARS[i])
        }
    }

    fun convertEnToRu(text: String): String = buildString(text.length) {
        for (ch in text) {
            val lower = ch.lowercaseChar()
            val mapped = enToRu[lower]
            if (mapped != null) {
                append(if (ch.isUpperCase()) mapped.uppercaseChar() else mapped)
            } else {
                append(ch)
            }
        }
    }

    fun convertRuToEn(text: String): String = buildString(text.length) {
        for (ch in text) {
            val lower = ch.lowercaseChar()
            val mapped = ruToEn[lower]
            if (mapped != null) {
                append(if (ch.isUpperCase()) mapped.uppercaseChar() else mapped)
            } else {
                append(ch)
            }
        }
    }

    fun convertAuto(text: String): String {
        val cyr = text.count { it.lowercaseChar() in 'а'..'я' || it.lowercaseChar() == 'ё' }
        val lat = text.count { it.lowercaseChar() in 'a'..'z' }
        return if (cyr >= lat) convertRuToEn(text) else convertEnToRu(text)
    }

    fun looksLikeCyrillicWord(word: String): Boolean =
        word.any { it.lowercaseChar() in 'а'..'я' || it.lowercaseChar() == 'ё' }

    fun looksLikeLatinWord(word: String): Boolean =
        word.any { it.lowercaseChar() in 'a'..'z' }
}
