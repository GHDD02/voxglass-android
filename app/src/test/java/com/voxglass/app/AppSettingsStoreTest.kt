package com.voxglass.app

import com.voxglass.app.data.AppSettingsStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class AppSettingsStoreTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun persistsAndSanitizesSettingsAcrossInstances() {
        val dir = tempFolder.newFolder("settings")
        val store1 = AppSettingsStore(dir)
        store1.update {
            it.copy(
                highQualityBeam = true,
                dspEnabled = false,
                subtitleFontSp = 99, // clamped to 28
                subtitleMaxLines = 10, // clamped to 3
                subtitleBgAlpha = -1f, // clamped to 0.0f
                subtitleTouchLocked = true
            )
        }

        val store2 = AppSettingsStore(dir)
        val loaded = store2.settings.value
        assertEquals(8, loaded.activeBeam)
        assertFalse(loaded.dspEnabled)
        assertEquals(28, loaded.subtitleFontSp)
        assertEquals(3, loaded.subtitleMaxLines)
        assertEquals(0.0f, loaded.subtitleBgAlpha, 0.001f)
        assertTrue(loaded.subtitleTouchLocked)
    }

    @Test
    fun fallsBackToDefaultsWhenJsonIsCorrupted() {
        val dir = tempFolder.newFolder("corrupt")
        File(dir, "settings.json").writeText("{not valid json", Charsets.UTF_8)
        val store = AppSettingsStore(dir)
        assertEquals(4, store.settings.value.activeBeam)
        assertTrue(store.settings.value.dspEnabled)
        assertEquals(18, store.settings.value.subtitleFontSp)
    }
}
