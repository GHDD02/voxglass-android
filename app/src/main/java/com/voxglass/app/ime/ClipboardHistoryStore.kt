package com.voxglass.app.ime

import android.content.ClipData
import android.content.ClipDescription
import android.os.Build
import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

@Immutable
@Serializable
data class ClipboardEntry(
    val id: String,
    val text: String,
    val timestampMs: Long,
    val pinned: Boolean = false
)

class ClipboardHistoryStore(
    filesDir: File,
    private val maxEntries: Int = 30
) {
    private val json = Json { prettyPrint = false; ignoreUnknownKeys = true; encodeDefaults = true }
    private val storeFile = File(filesDir, "clipboard_history.json")
    private val _entries = MutableStateFlow(loadInternal())
    val entries: StateFlow<List<ClipboardEntry>> = _entries.asStateFlow()

    private fun loadInternal(): List<ClipboardEntry> = runCatching {
        if (!storeFile.exists()) return emptyList()
        enforceLimit(json.decodeFromString<List<ClipboardEntry>>(storeFile.readText(Charsets.UTF_8)))
    }.getOrDefault(emptyList())

    @Synchronized
    fun addClip(
        rawText: String,
        isSensitive: Boolean = false,
        nowMs: Long = System.currentTimeMillis()
    ): Boolean {
        if (isSensitive) return false
        val cleaned = rawText.trim().take(4_000)
        if (cleaned.isEmpty()) return false
        val current = _entries.value
        val existing = current.firstOrNull { it.text == cleaned }
        val updated = if (existing != null) {
            val refreshed = existing.copy(timestampMs = nowMs)
            val rest = current.filterNot { it.id == existing.id }
            listOf(refreshed) + rest
        } else {
            val entry = ClipboardEntry(
                id = UUID.randomUUID().toString(),
                text = cleaned,
                timestampMs = nowMs,
                pinned = false
            )
            listOf(entry) + current
        }
        persist(enforceLimit(updated))
        return true
    }

    @Synchronized
    fun togglePin(id: String) {
        val next = _entries.value.map { entry ->
            if (entry.id == id) entry.copy(pinned = !entry.pinned) else entry
        }
        persist(enforceLimit(next))
    }

    @Synchronized
    fun delete(id: String) {
        persist(_entries.value.filterNot { it.id == id })
    }

    @Synchronized
    fun clearUnpinned() {
        persist(_entries.value.filter { it.pinned })
    }

    @Synchronized
    fun clearAll() {
        persist(emptyList())
    }

    fun latestQuickPaste(
        maxAgeMs: Long = 180_000L,
        nowMs: Long = System.currentTimeMillis()
    ): ClipboardEntry? {
        return _entries.value
            .maxByOrNull { it.timestampMs }
            ?.takeIf { (nowMs - it.timestampMs) in 0L..maxAgeMs }
    }

    private fun enforceLimit(items: List<ClipboardEntry>): List<ClipboardEntry> {
        val valid = items.filter { it.text.isNotBlank() }
        val pinned = valid.filter { it.pinned }.sortedByDescending { it.timestampMs }
        val unpinned = valid.filterNot { it.pinned }.sortedByDescending { it.timestampMs }
        val keepUnpinned = (maxEntries - pinned.size).coerceAtLeast(0)
        return (pinned + unpinned.take(keepUnpinned))
            .take(maxEntries)
    }

    private fun persist(value: List<ClipboardEntry>) {
        storeFile.parentFile?.mkdirs()
        val encoded = json.encodeToString(value)
        val tmp = File(storeFile.parentFile, "${storeFile.name}.tmp")
        tmp.writeText(encoded, Charsets.UTF_8)
        if (!tmp.renameTo(storeFile)) {
            storeFile.writeText(encoded, Charsets.UTF_8)
            tmp.delete()
        }
        _entries.value = value
    }

    companion object {
        fun isClipSensitive(clipData: ClipData?): Boolean {
            val extras = clipData?.description?.extras ?: return false
            return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                extras.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE, false)
            } else {
                extras.getBoolean("android.content.extra.IS_SENSITIVE", false)
            }
        }
    }
}
