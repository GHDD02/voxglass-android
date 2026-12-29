package com.voxglass.app.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

class TranscriptRepository(private val filesDir: File) {
    private val json = Json { prettyPrint = false; ignoreUnknownKeys = true }
    private val storeFile = File(filesDir, "transcripts.json")
    private val _records = MutableStateFlow(loadInternal())
    val records: StateFlow<List<TranscriptRecord>> = _records.asStateFlow()

    private fun loadInternal(): List<TranscriptRecord> {
        return runCatching {
            if (!storeFile.exists()) return emptyList()
            json.decodeFromString<List<TranscriptRecord>>(storeFile.readText(Charsets.UTF_8))
                .sortedByDescending { it.createdAtMillis }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun upsert(record: TranscriptRecord) {
        val updated = (_records.value.filterNot { it.id == record.id } + record)
            .sortedByDescending { it.createdAtMillis }
        persist(updated)
    }

    @Synchronized
    fun rename(id: String, newTitle: String) {
        val clean = newTitle.trim()
        if (clean.isEmpty()) return
        val updated = _records.value.map {
            if (it.id == id) it.copy(title = clean) else it
        }
        persist(updated)
    }

    @Synchronized
    fun toggleFavorite(id: String) {
        val updated = _records.value.map {
            if (it.id == id) it.copy(isFavorite = !it.isFavorite) else it
        }
        persist(updated)
    }

    @Synchronized
    fun updateWord(recordId: String, wordIndex: Int, newText: String) {
        val clean = newText.trim()
        if (clean.isEmpty()) return
        val updated = _records.value.map { rec ->
            if (rec.id != recordId || wordIndex !in rec.words.indices) rec
            else {
                val words = rec.words.toMutableList()
                words[wordIndex] = words[wordIndex].copy(text = clean)
                rec.copy(words = words)
            }
        }
        persist(updated)
    }

    @Synchronized
    fun addBookmark(recordId: String, bookmark: Bookmark) {
        val updated = _records.value.map { rec ->
            if (rec.id != recordId) rec
            else rec.copy(bookmarks = (rec.bookmarks + bookmark).sortedBy { it.timeSec })
        }
        persist(updated)
    }

    @Synchronized
    fun delete(id: String): TranscriptRecord? {
        val removed = _records.value.find { it.id == id } ?: return null
        val updated = _records.value.filterNot { it.id == id }
        persist(updated)
        return removed
    }

    @Synchronized
    fun restore(record: TranscriptRecord) {
        upsert(record)
    }

    fun filter(query: String, filter: HistoryFilter): List<TranscriptRecord> {
        val q = query.trim().lowercase()
        return _records.value.filter { rec ->
            val matchFilter = when (filter) {
                HistoryFilter.ALL -> true
                HistoryFilter.FAVORITES -> rec.isFavorite
                HistoryFilter.MICROPHONE -> rec.source == TranscriptSource.MICROPHONE
                HistoryFilter.SYSTEM -> rec.source == TranscriptSource.SYSTEM
                HistoryFilter.FILES -> rec.source == TranscriptSource.FILE
            }
            if (!matchFilter) return@filter false
            if (q.isEmpty()) return@filter true
            rec.title.lowercase().contains(q) ||
                joinWordsPlain(rec.words).lowercase().contains(q) ||
                rec.bookmarks.any { it.label.lowercase().contains(q) }
        }
    }

    private fun persist(list: List<TranscriptRecord>) {
        storeFile.parentFile?.mkdirs()
        val tmp = File(storeFile.parentFile, "${storeFile.name}.tmp")
        tmp.writeText(json.encodeToString(list), Charsets.UTF_8)
        if (!tmp.renameTo(storeFile)) {
            storeFile.writeText(json.encodeToString(list), Charsets.UTF_8)
            tmp.delete()
        }
        _records.value = list
    }

    fun pruneOrphanedRecordings(minAgeMillis: Long = 10 * 60_000L) {
        val recDir = File(filesDir, "recordings")
        if (!recDir.exists() || !recDir.isDirectory) return
        val referencedPaths = _records.value.mapNotNull { it.audioPath }.toSet()
        val now = System.currentTimeMillis()
        recDir.listFiles()?.forEach { file ->
            if (file.isFile &&
                file.name.endsWith(".wav", ignoreCase = true) &&
                file.absolutePath !in referencedPaths &&
                (now - file.lastModified()) > minAgeMillis
            ) {
                runCatching { file.delete() }
            }
        }
    }
}
