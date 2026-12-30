package com.voxglass.app

import com.voxglass.app.ime.ClipboardHistoryStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class ClipboardHistoryStoreTest {

    @Test
    fun skipsSensitiveAndDeduplicatesMovingToTop() {
        val dir = Files.createTempDirectory("vg-clip-test").toFile()
        val store = ClipboardHistoryStore(dir, maxEntries = 5)

        assertFalse(store.addClip("secret123", isSensitive = true, nowMs = 1000L))
        assertTrue(store.addClip("first", nowMs = 1000L))
        assertTrue(store.addClip("second", nowMs = 2000L))
        assertTrue(store.addClip("first", nowMs = 3000L))

        val list = store.entries.value
        assertEquals(2, list.size)
        assertEquals("first", list[0].text)
        assertEquals("second", list[1].text)
    }

    @Test
    fun pinnedItemsSurviveEvictionAndClearUnpinned() {
        val dir = Files.createTempDirectory("vg-clip-pin").toFile()
        val store = ClipboardHistoryStore(dir, maxEntries = 3)

        store.addClip("pinned_one", nowMs = 1000L)
        store.togglePin(store.entries.value.first().id)
        store.addClip("two", nowMs = 2000L)
        store.addClip("three", nowMs = 3000L)
        store.addClip("four", nowMs = 4000L)

        assertEquals(3, store.entries.value.size)
        assertTrue(store.entries.value.any { it.text == "pinned_one" && it.pinned })

        store.clearUnpinned()
        assertEquals(1, store.entries.value.size)
        assertEquals("pinned_one", store.entries.value.first().text)
    }

    @Test
    fun quickPasteExpiresAfterMaxAge() {
        val dir = Files.createTempDirectory("vg-clip-age").toFile()
        val store = ClipboardHistoryStore(dir)
        store.addClip("hello", nowMs = 10_000L)
        assertNotNull(store.latestQuickPaste(maxAgeMs = 60_000L, nowMs = 50_000L))
        assertNull(store.latestQuickPaste(maxAgeMs = 60_000L, nowMs = 120_000L))
    }
}
