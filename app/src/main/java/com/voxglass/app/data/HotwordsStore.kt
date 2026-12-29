package com.voxglass.app.data

import androidx.compose.runtime.Immutable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.io.File

@Immutable
@Serializable
data class AutoReplaceRule(
    val from: String,
    val to: String
)

@Immutable
@Serializable
data class ContextProfile(
    val title: String = "",
    val description: String = "",
    val hotwords: List<String> = emptyList(),
    val autoReplaces: List<AutoReplaceRule> = emptyList()
) {
    fun captionString(): String? = hotwords.takeIf { it.isNotEmpty() }?.joinToString(", ")

    fun activeRuleCount(): Int =
        hotwords.size +
            autoReplaces.size +
            (if (title.isNotBlank()) 1 else 0) +
            (if (description.isNotBlank()) 1 else 0)

    fun hasContextBias(): Boolean =
        title.isNotBlank() || description.isNotBlank() || hotwords.isNotEmpty()
}

class HotwordsStore(filesDir: File) {
    private val json = Json { prettyPrint = false; ignoreUnknownKeys = true; encodeDefaults = true }
    private val profileFile = File(filesDir, "context_profile.json")
    private val legacyFile = File(filesDir, "hotwords.json")

    private val _profile = MutableStateFlow(loadInternal())
    val profile: StateFlow<ContextProfile> = _profile.asStateFlow()

    private val _words = MutableStateFlow(_profile.value.hotwords)
    val words: StateFlow<List<String>> = _words.asStateFlow()

    private fun loadInternal(): ContextProfile {
        val loaded = runCatching {
            if (profileFile.exists()) {
                json.decodeFromString<ContextProfile>(profileFile.readText(Charsets.UTF_8))
            } else if (legacyFile.exists()) {
                val legacyWords = json.decodeFromString<List<String>>(legacyFile.readText(Charsets.UTF_8))
                val migrated = ContextProfile(hotwords = cleanWords(legacyWords))
                writeAtomically(migrated)
                migrated
            } else {
                ContextProfile()
            }
        }.getOrDefault(ContextProfile())

        return loaded.copy(
            title = loaded.title.trim().take(160),
            description = loaded.description.trim().take(600),
            hotwords = cleanWords(loaded.hotwords),
            autoReplaces = cleanRules(loaded.autoReplaces)
        )
    }

    private fun cleanWords(items: List<String>): List<String> =
        items.map { it.trim().replace(Regex("\\s+"), " ") }
            .filter { it.isNotEmpty() }
            .distinctBy { it.lowercase() }
            .take(80)

    private fun cleanRules(items: List<AutoReplaceRule>): List<AutoReplaceRule> =
        items.map {
            AutoReplaceRule(
                from = it.from.trim().replace(Regex("\\s+"), " "),
                to = it.to.trim().replace(Regex("\\s+"), " ")
            )
        }
            .filter { it.from.isNotEmpty() && it.to.isNotEmpty() }
            .distinctBy { it.from.lowercase() }
            .take(120)

    @Synchronized
    fun add(raw: String): Boolean {
        val cleaned = raw.trim().replace(Regex("\\s+"), " ")
        if (cleaned.isEmpty()) return false
        val current = _profile.value
        if (current.hotwords.any { it.equals(cleaned, ignoreCase = true) }) return false
        val next = current.copy(hotwords = (current.hotwords + cleaned).take(80))
        persist(next)
        return true
    }

    @Synchronized
    fun remove(word: String) {
        val current = _profile.value
        persist(current.copy(hotwords = current.hotwords.filterNot { it.equals(word, ignoreCase = true) }))
    }

    @Synchronized
    fun clear() {
        val current = _profile.value
        persist(current.copy(hotwords = emptyList()))
    }

    @Synchronized
    fun setContextTitle(title: String) {
        val cleaned = title.replace('\n', ' ').trim().take(160)
        val current = _profile.value
        if (current.title == cleaned) return
        persist(current.copy(title = cleaned))
    }

    @Synchronized
    fun setContextDescription(description: String) {
        val cleaned = description.trim().take(600)
        val current = _profile.value
        if (current.description == cleaned) return
        persist(current.copy(description = cleaned))
    }

    @Synchronized
    fun addAutoReplace(fromRaw: String, toRaw: String): Boolean {
        val from = fromRaw.trim().replace(Regex("\\s+"), " ")
        val to = toRaw.trim().replace(Regex("\\s+"), " ")
        if (from.isEmpty() || to.isEmpty()) return false
        val current = _profile.value
        val filtered = current.autoReplaces.filterNot { it.from.equals(from, ignoreCase = true) }
        val next = current.copy(autoReplaces = (filtered + AutoReplaceRule(from, to)).take(120))
        persist(next)
        return true
    }

    @Synchronized
    fun removeAutoReplace(from: String) {
        val current = _profile.value
        persist(current.copy(autoReplaces = current.autoReplaces.filterNot { it.from.equals(from, ignoreCase = true) }))
    }

    @Synchronized
    fun clearAutoReplaces() {
        val current = _profile.value
        persist(current.copy(autoReplaces = emptyList()))
    }

    @Synchronized
    fun asContextCaption(): String? = _profile.value.captionString()

    private fun persist(next: ContextProfile) {
        writeAtomically(next)
        _profile.value = next
        _words.value = next.hotwords
    }

    private fun writeAtomically(next: ContextProfile) {
        profileFile.parentFile?.mkdirs()
        val encoded = json.encodeToString(next)
        val tmp = File(profileFile.parentFile, "${profileFile.name}.tmp")
        tmp.writeText(encoded, Charsets.UTF_8)
        if (!tmp.renameTo(profileFile)) {
            profileFile.writeText(encoded, Charsets.UTF_8)
            tmp.delete()
        }
    }
}
