package com.voxglass.app

import com.voxglass.app.ime.EmojiCatalog
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EmojiCatalogTest {
    private fun resolveAsset(relativePath: String): File {
        val candidates = listOf(
            File("src/main/assets/$relativePath"),
            File("app/src/main/assets/$relativePath")
        )
        return candidates.firstOrNull { it.exists() }
            ?: error("Asset not found: $relativePath (cwd=${File(".").absolutePath})")
    }

    @Test
    fun parseUnicode16Tsv_loadsAllNineCategoriesAnd1700PlusEmojis() {
        val file = resolveAsset("ime/emoji_unicode16.tsv")
        val categories = file.bufferedReader(Charsets.UTF_8).useLines { EmojiCatalog.parseUnicode16Tsv(it) }

        assertEquals(9, categories.size)
        val total = categories.sumOf { it.items.size }
        assertTrue("Expected >= 1700 base emojis, got $total", total >= 1700)
        assertEquals(
            EmojiCatalog.CATEGORY_META.map { it.first },
            categories.map { it.id }
        )
    }

    @Test
    fun parseUnicode16Tsv_containsUnicode151And160Emojis() {
        val file = resolveAsset("ime/emoji_unicode16.tsv")
        val categories = file.bufferedReader(Charsets.UTF_8).useLines { EmojiCatalog.parseUnicode16Tsv(it) }
        val allEmojis = categories.flatMap { c -> c.items.flatMap { it.variants } }.toSet()

        val expected = listOf(
            "🫩", "🫆", "🫜", "🪉", "🪏", "🫟", "🪾",
            "🐦\u200D🔥", "🙂\u200D↔️", "🍋\u200D🟩"
        )
        for (e in expected) {
            assertTrue("Missing expected Unicode 15.1/16.0 emoji: $e", allEmojis.contains(e))
        }
    }

    @Test
    fun parseUnicode16Tsv_multiVariantEntriesAreDeduplicated() {
        val file = resolveAsset("ime/emoji_unicode16.tsv")
        val categories = file.bufferedReader(Charsets.UTF_8).useLines { EmojiCatalog.parseUnicode16Tsv(it) }
        val bowItem = categories.flatMap { it.items }.firstOrNull { it.primary == "🙇" }
            ?: error("Missing 🙇 entry")
        assertTrue("Expected multiple variants for 🙇, got ${bowItem.variants.size}", bowItem.variants.size > 1)
        assertEquals(bowItem.variants.size, bowItem.variants.distinct().size)
    }

    @Test
    fun search_matchesRussianKeywords() {
        val catalog = EmojiCatalog()
        val file = resolveAsset("ime/emoji_search.txt")
        file.bufferedReader(Charsets.UTF_8).useLines { catalog.loadSearchEntriesForTest(it) }

        val fire = catalog.search("огонь")
        assertTrue("Expected fire matches, got $fire", fire.isNotEmpty() && fire.contains("🔥"))

        val smile = catalog.search("улыбка")
        assertTrue("Expected smile matches, got $smile", smile.isNotEmpty())
    }
}
