package com.voxglass.app.ime

import android.content.Context

data class EmojiSearchItem(
    val emoji: String,
    val keywords: String
)

/**
 * Offline RU/EN emoji keyword index + curated Kaomoji and Symbol panels
 * complementing AndroidX EmojiPickerView (Unicode 16.0).
 */
class EmojiCatalog {
    private var entries: List<EmojiSearchItem> = emptyList()

    @Volatile
    var isLoaded: Boolean = false
        private set

    fun loadFromAssets(context: Context) {
        if (isLoaded) return
        synchronized(this) {
            if (isLoaded) return
            entries = runCatching {
                context.assets.open("ime/emoji_search.txt").bufferedReader(Charsets.UTF_8).useLines { lines ->
                    lines.mapNotNull { line ->
                        val tab = line.indexOf('\t')
                        if (tab <= 0) null
                        else EmojiSearchItem(
                            emoji = line.substring(0, tab),
                            keywords = line.substring(tab + 1).lowercase()
                        )
                    }.toList()
                }
            }.getOrDefault(emptyList())
            isLoaded = true
        }
    }

    fun search(query: String, limit: Int = 36): List<String> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return entries.take(limit).map { it.emoji }
        val exactStarts = ArrayList<String>()
        val contains = ArrayList<String>()
        for (item in entries) {
            if (item.emoji == q || item.keywords.split(' ').any { it.startsWith(q) }) {
                exactStarts.add(item.emoji)
            } else if (item.keywords.contains(q)) {
                contains.add(item.emoji)
            }
        }
        return (exactStarts + contains).distinct().take(limit)
    }

    companion object {
        val kaomojiCategories: List<Pair<String, List<String>>> = listOf(
            "Радость" to listOf(
                "(◕‿◕)", "(⌒‿⌒)", "(✧ω✧)", "(*≧ω≦*)", "(^‿^)", "(ﾉ◕ヮ◕)ﾉ*:・ﾟ✧", "＼(＾▽＾)／", "(≧◡≦)"
            ),
            "Любовь" to listOf(
                "(♡‿♡)", "(づ￣ ³￣)づ", "(´,,•ω•,,)♡", "(*˘︶˘*).｡.:*♡", "(♥ω♥*)", "(っ´▽`)っ"
            ),
            "Удивление" to listOf(
                "(°o°)", "(⊙_⊙)", "(ノ°ο°)ノ", "¯\\_(ツ)_/¯", "(o_O)", "(•ิ_•ิ)?"
            ),
            "Грусть" to listOf(
                "(╥_╥)", "(T_T)", "(ಥ_ಥ)", "(._.)", "(>_<)", "(╯︵╰,)"
            ),
            "Котики" to listOf(
                "(=^･ω･^=)", "(=^･ｪ･^=)", "(=①ω①=)", "ฅ^•ﻌ•^ฅ", "(^._.^)", "(=^-ω-^=)"
            )
        )

        val symbolCategories: List<Pair<String, List<String>>> = listOf(
            "Валюты" to listOf("₽", "$", "€", "£", "¥", "₸", "¢", "₿", "₴", "₺"),
            "Стрелки" to listOf("←", "→", "↑", "↓", "↔", "↕", "⇐", "⇒", "↩", "↪", "➜", "➤"),
            "Математика" to listOf("±", "×", "÷", "≈", "≠", "≤", "≥", "∞", "√", "π", "∑", "Δ", "%", "‰"),
            "Типографика" to listOf("«", "»", "„", "“", "—", "–", "…", "•", "·", "§", "№", "°", "¶"),
            "Знаки" to listOf("✓", "✔", "✕", "★", "☆", "♥", "♡", "♦", "♣", "♠", "©", "®", "™", "⚡")
        )
    }
}
