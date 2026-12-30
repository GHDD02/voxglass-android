package com.voxglass.app.ime

import android.content.Context
import kotlin.math.abs
import kotlin.math.min

data class SuggestionItem(
    val text: String,
    val kind: Kind
) {
    enum class Kind {
        COMPLETION,
        CORRECTION,
        WRONG_LAYOUT,
        HOTWORD,
        USER
    }
}

/**
 * Fully offline RU/EN dictionary engine supporting:
 * - ranked prefix completions
 * - conservative Damerau-Levenshtein autocorrect
 * - bidirectional wrong-layout recovery (e.g. "ghbdtn" -> "привет", "руддщ" -> "hello")
 * - integration with VoxGlass HotwordsStore and local learned user words
 */
class ImeDictionaryEngine {
    private var ruWords: List<String> = emptyList()
    private var enWords: List<String> = emptyList()
    private var ruRank: Map<String, Int> = emptyMap()
    private var enRank: Map<String, Int> = emptyMap()
    private var ruByPrefix: Map<String, List<String>> = emptyMap()
    private var enByPrefix: Map<String, List<String>> = emptyMap()
    private var ruByLen: Map<Int, List<String>> = emptyMap()
    private var enByLen: Map<Int, List<String>> = emptyMap()

    @Volatile
    var isLoaded: Boolean = false
        private set

    fun loadFromAssets(context: Context) {
        if (isLoaded) return
        synchronized(this) {
            if (isLoaded) return
            val ru = runCatching {
                context.assets.open("ime/dict_ru.txt").bufferedReader(Charsets.UTF_8).useLines { lines ->
                    lines.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toList()
                }
            }.getOrDefault(emptyList())
            val en = runCatching {
                context.assets.open("ime/dict_en.txt").bufferedReader(Charsets.UTF_8).useLines { lines ->
                    lines.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toList()
                }
            }.getOrDefault(emptyList())
            loadFromLists(ru, en)
        }
    }

    fun loadFromLists(ru: List<String>, en: List<String>) {
        val cleanRu = ru.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
        val cleanEn = en.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.distinct()
        ruWords = cleanRu
        enWords = cleanEn
        ruRank = cleanRu.withIndex().associate { (i, w) -> w to i }
        enRank = cleanEn.withIndex().associate { (i, w) -> w to i }
        ruByPrefix = buildPrefixIndex(cleanRu)
        enByPrefix = buildPrefixIndex(cleanEn)
        ruByLen = cleanRu.groupBy { it.length }
        enByLen = cleanEn.groupBy { it.length }
        isLoaded = true
    }

    private fun buildPrefixIndex(words: List<String>): Map<String, List<String>> {
        val map = HashMap<String, MutableList<String>>(words.size * 2)
        for (w in words) {
            val maxP = min(3, w.length)
            for (len in 1..maxP) {
                val p = w.substring(0, len)
                val list = map.getOrPut(p) { ArrayList(12) }
                if (list.size < 40) list.add(w)
            }
        }
        return map
    }

    fun isKnownWord(raw: String, language: KeyboardLanguage, extraWords: Collection<String> = emptyList()): Boolean {
        val w = raw.trim().lowercase()
        if (w.isEmpty()) return false
        val rank = if (language == KeyboardLanguage.RU) ruRank else enRank
        if (w in rank) return true
        if (language == KeyboardLanguage.RU && w.contains('ё') && w.replace('ё', 'е') in rank) return true
        return extraWords.any { it.equals(w, ignoreCase = true) }
    }

    fun suggest(
        rawPrefix: String,
        language: KeyboardLanguage,
        hotwords: List<String> = emptyList(),
        userWords: List<String> = emptyList(),
        enableAutocorrect: Boolean = true,
        enableWrongLayoutFix: Boolean = true,
        limit: Int = 3
    ): List<SuggestionItem> {
        val prefix = rawPrefix.trim()
        if (prefix.isEmpty()) {
            return defaultQuickWords(language, limit)
        }
        val lower = prefix.lowercase()
        val results = ArrayList<SuggestionItem>(limit + 2)
        val seen = HashSet<String>()

        fun addCandidate(word: String, kind: SuggestionItem.Kind) {
            val cased = preserveCase(prefix, word)
            val key = cased.lowercase()
            if (seen.add(key) && results.size < limit) {
                results.add(SuggestionItem(cased, kind))
            }
        }

        // 1. Check wrong-layout recovery first when input is absent from active dictionary
        if (enableWrongLayoutFix && lower.length >= 2) {
            val activeKnown = isKnownWord(lower, language, userWords + hotwords)
            if (!activeKnown) {
                val altLang = language.toggled()
                val converted = if (language == KeyboardLanguage.EN) {
                    LayoutSwitcher.convertEnToRu(lower)
                } else {
                    LayoutSwitcher.convertRuToEn(lower)
                }
                if (converted != lower && isKnownWord(converted, altLang, userWords + hotwords)) {
                    addCandidate(converted, SuggestionItem.Kind.WRONG_LAYOUT)
                }
            }
        }

        // 2. Hotwords & user dictionary prefix matches
        for (hw in hotwords) {
            val clean = hw.trim()
            if (clean.length >= lower.length && clean.lowercase().startsWith(lower)) {
                addCandidate(clean, SuggestionItem.Kind.HOTWORD)
            }
        }
        for (uw in userWords) {
            if (uw.length >= lower.length && uw.lowercase().startsWith(lower)) {
                addCandidate(uw, SuggestionItem.Kind.USER)
            }
        }

        // 3. Dictionary ranked prefix matches
        val prefixIndex = if (language == KeyboardLanguage.RU) ruByPrefix else enByPrefix
        val pKey = lower.substring(0, min(3, lower.length))
        val indexed = prefixIndex[pKey].orEmpty()
        for (w in indexed) {
            if (w.startsWith(lower) || (language == KeyboardLanguage.RU && w.replace('ё', 'е').startsWith(lower.replace('ё', 'е')))) {
                addCandidate(w, SuggestionItem.Kind.COMPLETION)
                if (results.size >= limit) break
            }
        }

        // 4. Fuzzy correction fallback if still slots remain
        if (enableAutocorrect && results.size < limit && lower.length >= 3) {
            val matches = findFuzzyMatches(lower, language, maxResults = limit - results.size)
            for (m in matches) {
                addCandidate(m, SuggestionItem.Kind.CORRECTION)
            }
        }

        // 5. Also keep exact typed word if nothing matched
        if (results.isEmpty()) {
            addCandidate(prefix, SuggestionItem.Kind.COMPLETION)
        }
        return results
    }

    fun autoCorrectCandidate(
        rawWord: String,
        language: KeyboardLanguage,
        hotwords: List<String> = emptyList(),
        userWords: List<String> = emptyList(),
        enableWrongLayoutFix: Boolean = true
    ): String? {
        val word = rawWord.trim()
        if (word.length < 3) return null
        if (word.any { it.isDigit() || it == '@' || it == '/' || it == ':' }) return null
        if (word.length >= 2 && word.all { it.isUpperCase() }) return null
        val lower = word.lowercase()
        val extras = hotwords + userWords
        if (isKnownWord(lower, language, extras)) return null

        if (enableWrongLayoutFix && lower.length >= 4) {
            val altLang = language.toggled()
            val converted = if (language == KeyboardLanguage.EN) {
                LayoutSwitcher.convertEnToRu(lower)
            } else {
                LayoutSwitcher.convertRuToEn(lower)
            }
            if (converted != lower && isKnownWord(converted, altLang, extras)) {
                return preserveCase(word, converted)
            }
        }

        val maxDist = if (lower.length <= 4) 1 else 2
        val best = findFuzzyMatches(lower, language, maxResults = 1, maxDistance = maxDist).firstOrNull()
        return best?.let { preserveCase(word, it) }
    }

    private fun findFuzzyMatches(
        lower: String,
        language: KeyboardLanguage,
        maxResults: Int,
        maxDistance: Int = if (lower.length <= 4) 1 else 2
    ): List<String> {
        val byLen = if (language == KeyboardLanguage.RU) ruByLen else enByLen
        val rank = if (language == KeyboardLanguage.RU) ruRank else enRank
        val firstChar = lower[0]
        val hits = ArrayList<Pair<String, Int>>()
        val minL = (lower.length - maxDistance).coerceAtLeast(2)
        val maxL = lower.length + maxDistance

        for (len in minL..maxL) {
            val bucket = byLen[len] ?: continue
            for (cand in bucket) {
                // Fast prune: first char match or close transposition
                if (abs(cand.length - lower.length) > maxDistance) continue
                if (cand[0] != firstChar && cand.getOrNull(1) != firstChar) continue
                val d = damerauLevenshtein(lower, cand, maxDistance)
                if (d in 1..maxDistance) {
                    val r = rank[cand] ?: Int.MAX_VALUE
                    hits.add(cand to (d * 100_000 + r))
                }
            }
        }
        return hits.sortedBy { it.second }.take(maxResults).map { it.first }
    }

    private fun defaultQuickWords(language: KeyboardLanguage, limit: Int): List<SuggestionItem> {
        val list = if (language == KeyboardLanguage.RU) {
            listOf("Привет", "Спасибо", "Хорошо")
        } else {
            listOf("Hello", "Thanks", "Okay")
        }
        return list.take(limit).map { SuggestionItem(it, SuggestionItem.Kind.COMPLETION) }
    }

    companion object {
        fun preserveCase(source: String, target: String): String {
            if (source.isEmpty() || target.isEmpty()) return target
            if (source.length >= 2 && source.all { it.isUpperCase() }) return target.uppercase()
            return if (source[0].isUpperCase()) {
                target[0].uppercaseChar() + target.substring(1)
            } else {
                target
            }
        }

        fun damerauLevenshtein(a: String, b: String, maxDist: Int = 2): Int {
            val n = a.length
            val m = b.length
            if (abs(n - m) > maxDist) return maxDist + 1
            if (n == 0) return m
            if (m == 0) return n

            val dp = Array(n + 1) { IntArray(m + 1) }
            for (i in 0..n) dp[i][0] = i
            for (j in 0..m) dp[0][j] = j

            for (i in 1..n) {
                var rowMin = Int.MAX_VALUE
                for (j in 1..m) {
                    val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                    var v = min(
                        min(dp[i - 1][j] + 1, dp[i][j - 1] + 1),
                        dp[i - 1][j - 1] + cost
                    )
                    if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                        v = min(v, dp[i - 2][j - 2] + 1)
                    }
                    dp[i][j] = v
                    if (v < rowMin) rowMin = v
                }
                if (rowMin > maxDist) return maxDist + 1
            }
            return dp[n][m]
        }
    }
}
