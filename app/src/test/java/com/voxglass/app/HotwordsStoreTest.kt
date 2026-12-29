package com.voxglass.app

import com.voxglass.app.data.HotwordsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class HotwordsStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun migratesLegacyHotwordsJsonAutomatically() {
        val dir = tempFolder.newFolder("legacy")
        File(dir, "hotwords.json").writeText("[\"TinyASR\",\"Худжанд\",\"tinyasr\"]", Charsets.UTF_8)

        val store = HotwordsStore(dir)
        assertEquals(listOf("TinyASR", "Худжанд"), store.words.value)
        assertEquals("TinyASR, Худжанд", store.asContextCaption())
        assertTrue(File(dir, "context_profile.json").exists())
    }

    @Test
    fun persistsThreeTierContextAndAutoReplaces() {
        val dir = tempFolder.newFolder("profile")
        val store1 = HotwordsStore(dir)
        store1.setContextTitle("Интерстеллар")
        store1.setContextDescription("Купер, Гаргантюа")
        store1.add("VoxGlass")
        store1.addAutoReplace("тайни аср", "TinyASR")

        val store2 = HotwordsStore(dir)
        val p = store2.profile.value
        assertEquals("Интерстеллар", p.title)
        assertEquals("Купер, Гаргантюа", p.description)
        assertEquals(listOf("VoxGlass"), p.hotwords)
        assertEquals(1, p.autoReplaces.size)
        assertEquals("TinyASR", p.autoReplaces[0].to)
        assertEquals(4, p.activeRuleCount())

        store2.removeAutoReplace("тайни аср")
        assertTrue(store2.profile.value.autoReplaces.isEmpty())
    }
}
