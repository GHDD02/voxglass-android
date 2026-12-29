package com.voxglass.app.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

class HotwordsStore(filesDir: File) {
    private val json = Json { prettyPrint = false; ignoreUnknownKeys = true }
    private val storeFile = File(filesDir, "hotwords.json")
    private val _words = MutableStateFlow(loadInternal())
    val words: StateFlow<List<String>> = _words.asStateFlow()

    private fun loadInternal(): List<String> {
        return runCatching {
            if (!storeFile.exists()) return emptyList()
            json.decodeFromString<List<String>>(storeFile.readText(Charsets.UTF_8))
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .distinctBy { it.lowercase() }
        }.getOrDefault(emptyList())
    }

    @Synchronized
    fun add(raw: String): Boolean {
        val cleaned = raw.trim().replace(Regex("\\s+"), " ")
        if (cleaned.isEmpty()) return false
        val current = _words.value
        if (current.any { it.equals(cleaned, ignoreCase = true) }) return false
        val next = (current + cleaned).take(80)
        persist(next)
        return true
    }

    @Synchronized
    fun remove(word: String) {
        val next = _words.value.filterNot { it.equals(word, ignoreCase = true) }
        persist(next)
    }

    @Synchronized
    fun clear() {
        persist(emptyList())
    }

    @Synchronized
    fun asContextCaption(): String? {
        val list = _words.value
        return if (list.isEmpty()) null else list.joinToString(", ")
    }

    private fun persist(list: List<String>) {
        storeFile.parentFile?.mkdirs()
        val tmp = File(storeFile.parentFile, "${storeFile.name}.tmp")
        tmp.writeText(json.encodeToString(list), Charsets.UTF_8)
        if (!tmp.renameTo(storeFile)) {
            storeFile.writeText(json.encodeToString(list), Charsets.UTF_8)
            tmp.delete()
        }
        _words.value = list
    }
}
