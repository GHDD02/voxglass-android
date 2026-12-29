package com.voxglass.app

import com.voxglass.app.data.Bookmark
import com.voxglass.app.data.HistoryFilter
import com.voxglass.app.data.TranscriptRecord
import com.voxglass.app.data.TranscriptRepository
import com.voxglass.app.data.TranscriptSource
import com.voxglass.app.data.TranscriptWord
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class TranscriptRepositoryTest {

    @Test
    fun persistsFiltersEditsDeletesAndRestores() {
        val tmpDir = Files.createTempDirectory("voxglass_repo_test").toFile()
        try {
            val repo = TranscriptRepository(tmpDir)
            val r1 = TranscriptRecord(
                id = "1",
                title = "Звонок по API",
                createdAtMillis = 1000L,
                source = TranscriptSource.MICROPHONE,
                language = "ru",
                durationSec = 10f,
                words = listOf(TranscriptWord("Привет", 0f, 0.5f), TranscriptWord("опечатка", 0.5f, 1f)),
                bookmarks = listOf(Bookmark("b1", 0.5f, "Важный момент", 1))
            )
            val r2 = TranscriptRecord(
                id = "2",
                title = "English podcast",
                createdAtMillis = 2000L,
                source = TranscriptSource.FILE,
                language = "en",
                durationSec = 30f,
                words = listOf(TranscriptWord("Hello", 0f, 0.5f), TranscriptWord("world", 0.5f, 1f)),
                isFavorite = true
            )
            repo.upsert(r1)
            repo.upsert(r2)
            repo.updateWord("1", 1, "исправлено")
            repo.rename("2", "Подкаст EN")

            // Reload from disk
            val reloaded = TranscriptRepository(tmpDir)
            assertEquals(2, reloaded.records.value.size)
            assertEquals("Подкаст EN", reloaded.records.value.first { it.id == "2" }.title)
            assertEquals("исправлено", reloaded.records.value.first { it.id == "1" }.words[1].text)

            assertEquals(1, reloaded.filter("", HistoryFilter.FAVORITES).size)
            assertEquals(1, reloaded.filter("", HistoryFilter.FILES).size)
            assertEquals(1, reloaded.filter("важный момент", HistoryFilter.ALL).size)

            val removed = reloaded.delete("1")
            assertNotNull(removed)
            assertEquals(1, reloaded.records.value.size)
            reloaded.restore(removed!!)
            assertTrue(reloaded.records.value.any { it.id == "1" })
        } finally {
            tmpDir.deleteRecursively()
        }
    }
}
