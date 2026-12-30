package com.voxglass.app.ime

import android.content.Context
import android.content.SharedPreferences
import android.text.TextPaint
import androidx.core.graphics.PaintCompat
import androidx.emoji2.text.EmojiCompat
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class EmojiSearchItem(
    val emoji: String,
    val keywords: String
)

data class EmojiItem(
    val primary: String,
    val variants: List<String> = listOf(primary)
)

data class EmojiCategory(
    val id: String,
    val titleRu: String,
    val icon: String,
    val items: List<EmojiItem>
)

/**
 * Offline Unicode 16.0 emoji catalog (all 9 categories, skin-tone/gender/bidirectional variants),
 * RU/EN keyword search index, persistent MRU recents & sticky variants, plus curated Kaomoji and
 * Symbol panels rendered natively in Jetpack Compose with bundled Emoji2 NotoColorEmojiCompat.
 */
class EmojiCatalog {
    private var searchEntries: List<EmojiSearchItem> = emptyList()
    private var rawCategories: List<EmojiCategory> = emptyList()
    private var prefs: SharedPreferences? = null
    private var hasSavedRecents: Boolean = false
    private var initCallbackRegistered: Boolean = false

    private val _categories = MutableStateFlow<List<EmojiCategory>>(emptyList())
    val categories: StateFlow<List<EmojiCategory>> = _categories.asStateFlow()

    private val _recents = MutableStateFlow(DEFAULT_STARTER_EMOJIS)
    val recents: StateFlow<List<String>> = _recents.asStateFlow()

    private val _stickyVariants = MutableStateFlow<Map<String, String>>(emptyMap())
    val stickyVariants: StateFlow<Map<String, String>> = _stickyVariants.asStateFlow()

    @Volatile
    var isLoaded: Boolean = false
        private set

    fun loadFromAssets(context: Context) {
        if (isLoaded) return
        val appCtx = context.applicationContext ?: context
        synchronized(this) {
            if (isLoaded) return

            val sp = appCtx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs = sp
            val savedRecents = sp.getString(KEY_RECENTS, null)
                ?.split(SEP_ITEM)
                ?.filter { it.isNotEmpty() }
                ?.take(MAX_RECENTS)
            if (!savedRecents.isNullOrEmpty()) {
                hasSavedRecents = true
                _recents.value = savedRecents
            } else {
                hasSavedRecents = false
                _recents.value = DEFAULT_STARTER_EMOJIS
            }

            val savedSticky = sp.getString(KEY_STICKY, null)
                ?.split(SEP_ITEM)
                ?.mapNotNull { pair ->
                    val sep = pair.indexOf(SEP_KV)
                    if (sep <= 0 || sep >= pair.lastIndex) null
                    else pair.substring(0, sep) to pair.substring(sep + 1)
                }
                ?.toMap()
                .orEmpty()
            _stickyVariants.value = savedSticky

            searchEntries = runCatching {
                appCtx.assets.open("ime/emoji_search.txt").bufferedReader(Charsets.UTF_8).useLines { lines ->
                    parseSearchLines(lines)
                }
            }.getOrDefault(emptyList())

            val parsed = runCatching {
                appCtx.assets.open("ime/emoji_unicode16.tsv").bufferedReader(Charsets.UTF_8).useLines { lines ->
                    parseUnicode16Tsv(lines)
                }
            }.getOrDefault(emptyList())
            rawCategories = parsed

            val compat = succeededEmojiCompat()
            if (compat != null) {
                val paint = TextPaint()
                _categories.value = filterRenderableCategories(parsed, compat, paint)
                if (!hasSavedRecents) {
                    _recents.value = filterStarterRecents(compat, paint)
                }
            } else {
                // Publish full Unicode 16.0 list immediately so nothing is stripped before EmojiCompat finishes loading
                _categories.value = parsed
                registerEmojiCompatFilterCallback()
            }

            isLoaded = true
        }
    }

    internal fun loadSearchEntriesForTest(lines: Sequence<String>) {
        searchEntries = parseSearchLines(lines)
        isLoaded = true
    }

    fun recordSelection(primary: String, chosen: String = primary) {
        if (chosen.isEmpty()) return
        val updatedRecents: List<String>
        val updatedSticky: Map<String, String>
        val sp: SharedPreferences?
        synchronized(this) {
            val cur = if (hasSavedRecents) _recents.value.toMutableList() else mutableListOf()
            cur.remove(chosen)
            cur.add(0, chosen)
            while (cur.size > MAX_RECENTS) {
                cur.removeAt(cur.lastIndex)
            }
            hasSavedRecents = true
            updatedRecents = cur
            _recents.value = cur

            val sticky = _stickyVariants.value.toMutableMap()
            if (chosen != primary && primary.isNotEmpty()) {
                sticky[primary] = chosen
            } else if (primary.isNotEmpty() && sticky.containsKey(primary)) {
                sticky.remove(primary)
            }
            updatedSticky = sticky
            _stickyVariants.value = sticky
            sp = prefs
        }
        sp?.edit()
            ?.putString(KEY_RECENTS, updatedRecents.joinToString(SEP_ITEM))
            ?.putString(
                KEY_STICKY,
                updatedSticky.entries.joinToString(SEP_ITEM) { "${it.key}$SEP_KV${it.value}" }
            )
            ?.apply()
    }

    fun displayEmojiFor(item: EmojiItem): String = _stickyVariants.value[item.primary] ?: item.primary

    fun search(query: String, limit: Int = 36): List<String> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return searchEntries.take(limit).map { it.emoji }
        val exactStarts = ArrayList<String>()
        val contains = ArrayList<String>()
        for (item in searchEntries) {
            if (item.emoji == q || item.keywords.split(' ').any { it.startsWith(q) }) {
                exactStarts.add(item.emoji)
            } else if (item.keywords.contains(q)) {
                contains.add(item.emoji)
            }
        }
        return (exactStarts + contains).distinct().take(limit)
    }

    private fun succeededEmojiCompat(): EmojiCompat? = runCatching {
        if (EmojiCompat.isConfigured() && EmojiCompat.get().loadState == EmojiCompat.LOAD_STATE_SUCCEEDED) {
            EmojiCompat.get()
        } else {
            null
        }
    }.getOrNull()

    private fun registerEmojiCompatFilterCallback() {
        if (initCallbackRegistered) return
        val configured = runCatching { EmojiCompat.isConfigured() }.getOrDefault(false)
        if (!configured) return
        initCallbackRegistered = true
        runCatching {
            EmojiCompat.get().registerInitCallback(object : EmojiCompat.InitCallback() {
                override fun onInitialized() {
                    Thread {
                        val compat = succeededEmojiCompat() ?: return@Thread
                        val source = synchronized(this@EmojiCatalog) { rawCategories }
                        if (source.isEmpty()) return@Thread
                        val paint = TextPaint()
                        val filtered = filterRenderableCategories(source, compat, paint)
                        val starterFiltered = filterStarterRecents(compat, paint)
                        synchronized(this@EmojiCatalog) {
                            _categories.value = filtered
                            if (!hasSavedRecents) {
                                _recents.value = starterFiltered
                            }
                        }
                    }.apply {
                        name = "voxglass-emoji-filter"
                        isDaemon = true
                        start()
                    }
                }
            })
        }
    }

    private fun canRenderEmoji(compat: EmojiCompat?, paint: TextPaint, emoji: String): Boolean {
        val match = compat?.let {
            runCatching {
                it.getEmojiMatch(emoji, Int.MAX_VALUE) == EmojiCompat.EMOJI_SUPPORTED
            }.getOrDefault(false)
        } ?: false
        return match || runCatching { PaintCompat.hasGlyph(paint, emoji) }.getOrDefault(false)
    }

    private fun filterStarterRecents(compat: EmojiCompat?, paint: TextPaint): List<String> {
        val filtered = DEFAULT_STARTER_POOL.filter { canRenderEmoji(compat, paint, it) }.take(18)
        return filtered.ifEmpty { DEFAULT_STARTER_EMOJIS }
    }

    private fun filterRenderableCategories(
        source: List<EmojiCategory>,
        compat: EmojiCompat?,
        paint: TextPaint
    ): List<EmojiCategory> {
        if (compat == null) return source
        return source.mapNotNull { category ->
            val items = category.items.mapNotNull { item ->
                val validVariants = item.variants.filter { canRenderEmoji(compat, paint, it) }
                if (validVariants.isEmpty()) {
                    null
                } else {
                    val primary = if (validVariants.contains(item.primary)) item.primary else validVariants.first()
                    EmojiItem(primary = primary, variants = validVariants)
                }
            }
            if (items.isEmpty()) null else category.copy(items = items)
        }
    }

    companion object {
        private const val PREFS_NAME = "voxglass_emoji_prefs"
        private const val KEY_RECENTS = "recents"
        private const val KEY_STICKY = "sticky_variants"
        private const val SEP_ITEM = "\u001F"
        private const val SEP_KV = "\u001E"
        private const val MAX_RECENTS = 27

        val DEFAULT_STARTER_POOL: List<String> = listOf(
            "😀", "😂", "🥰", "😍", "🔥", "❤️", "👍", "🙏", "🎉",
            "✨", "😎", "🥳", "🤝", "💯", "🫨", "🐦\u200D🔥", "🙂\u200D↔️", "🫩",
            "🚀", "💎"
        )

        val DEFAULT_STARTER_EMOJIS: List<String> = DEFAULT_STARTER_POOL.take(18)

        val CATEGORY_META: List<Triple<String, String, String>> = listOf(
            Triple("emotions", "Смайлы и эмоции", "😀"),
            Triple("people", "Люди и жесты", "👋"),
            Triple("animals", "Животные и природа", "🐾"),
            Triple("food", "Еда и напитки", "🍕"),
            Triple("travel", "Путешествия", "✈️"),
            Triple("activity", "Спорт и досуг", "⚽"),
            Triple("objects", "Предметы", "💡"),
            Triple("symbols", "Символы", "💠"),
            Triple("flags", "Флаги", "🏁")
        )

        internal fun parseSearchLines(lines: Sequence<String>): List<EmojiSearchItem> =
            lines.mapNotNull { line ->
                val tab = line.indexOf('\t')
                if (tab <= 0) null
                else EmojiSearchItem(
                    emoji = line.substring(0, tab),
                    keywords = line.substring(tab + 1).lowercase()
                )
            }.toList()

        internal fun parseUnicode16Tsv(lines: Sequence<String>): List<EmojiCategory> {
            val buckets = LinkedHashMap<String, MutableList<EmojiItem>>()
            for (meta in CATEGORY_META) {
                buckets[meta.first] = mutableListOf()
            }
            for (raw in lines) {
                val line = raw.trim()
                if (line.isEmpty()) continue
                val tab = line.indexOf('\t')
                if (tab <= 0 || tab >= line.lastIndex) continue
                val catId = line.substring(0, tab).trim()
                val variants = line.substring(tab + 1)
                    .split(',')
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .distinct()
                if (variants.isEmpty()) continue
                val bucket = buckets[catId] ?: continue
                bucket.add(EmojiItem(primary = variants.first(), variants = variants))
            }
            return CATEGORY_META.mapNotNull { (id, titleRu, icon) ->
                val items = buckets[id].orEmpty()
                if (items.isEmpty()) null
                else EmojiCategory(id = id, titleRu = titleRu, icon = icon, items = items)
            }
        }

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
