package com.voxglass.app.ime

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
enum class KeyboardThemeMode(val label: String) {
    DARK("Тёмная"),
    LIGHT("Светлая"),
    AUTO("Авто")
}

@Immutable
@Serializable
enum class KeyboardHeightPreset(val label: String, val scale: Float) {
    COMPACT("90%", 0.90f),
    STANDARD("100%", 1.00f),
    TALL("110%", 1.10f)
}

@Immutable
@Serializable
enum class SpacebarSwipeAction(val label: String) {
    CURSOR("Курсор"),
    LANGUAGE("Смена языка")
}

@Immutable
@Serializable
enum class VoiceLangPref(val label: String) {
    AUTO("Авто (RU/EN)"),
    CURRENT("Язык раскладки"),
    RU("Только RU"),
    EN("Только EN")
}

@Immutable
@Serializable
enum class OneHandedMode(val label: String) {
    OFF("Выкл"),
    LEFT("Слева"),
    RIGHT("Справа")
}

@Immutable
@Serializable
data class KeyboardSettings(
    val themeMode: KeyboardThemeMode = KeyboardThemeMode.AUTO,
    val heightPreset: KeyboardHeightPreset = KeyboardHeightPreset.STANDARD,
    val oneHandedMode: OneHandedMode = OneHandedMode.OFF,
    val showNumberRow: Boolean = true,
    val separateYoKey: Boolean = false,
    val showKeyPopup: Boolean = true,
    val hapticEnabled: Boolean = true,
    val hapticStrength: Float = 0.7f,
    val soundEnabled: Boolean = false,
    val holdSpaceVoiceEnabled: Boolean = true,
    val voiceLangPref: VoiceLangPref = VoiceLangPref.AUTO,
    val spacebarSwipeAction: SpacebarSwipeAction = SpacebarSwipeAction.CURSOR,
    val showSuggestions: Boolean = true,
    val autoCorrect: Boolean = true,
    val wrongLayoutFix: Boolean = true,
    val autoCapitalize: Boolean = true,
    val doubleSpacePeriod: Boolean = true,
    val clipboardEnabled: Boolean = true,
    val learnWords: Boolean = true,
    val defaultLanguage: String = "ru",
    val lastActiveLanguage: String = "ru",
    val userDictionary: List<String> = emptyList()
)

class KeyboardSettingsStore(filesDir: File) {
    private val json = Json { prettyPrint = false; ignoreUnknownKeys = true; encodeDefaults = true }
    private val storeFile = File(filesDir, "keyboard_settings.json")
    private val _settings = MutableStateFlow(loadInternal())
    val settings: StateFlow<KeyboardSettings> = _settings.asStateFlow()

    private fun loadInternal(): KeyboardSettings = runCatching {
        if (!storeFile.exists()) return KeyboardSettings()
        sanitize(json.decodeFromString<KeyboardSettings>(storeFile.readText(Charsets.UTF_8)))
    }.getOrDefault(KeyboardSettings())

    private fun sanitize(s: KeyboardSettings): KeyboardSettings = s.copy(
        hapticStrength = if (s.hapticStrength.isFinite()) s.hapticStrength.coerceIn(0.15f, 1.0f) else 0.7f,
        defaultLanguage = if (s.defaultLanguage == "en") "en" else "ru",
        lastActiveLanguage = if (s.lastActiveLanguage == "en") "en" else "ru",
        userDictionary = s.userDictionary
            .map { it.trim().lowercase() }
            .filter { it.length in 2..40 && it.all { ch -> ch.isLetter() || ch == '-' || ch == '\'' } }
            .distinct()
            .takeLast(500)
    )

    @Synchronized
    fun update(transform: (KeyboardSettings) -> KeyboardSettings): KeyboardSettings {
        val next = sanitize(transform(_settings.value))
        persist(next)
        return next
    }

    @Synchronized
    fun setLastActiveLanguage(code: String) {
        val normalized = if (code == "en") "en" else "ru"
        if (_settings.value.lastActiveLanguage == normalized) return
        persist(_settings.value.copy(lastActiveLanguage = normalized))
    }

    @Synchronized
    fun learnUserWord(rawWord: String) {
        val s = _settings.value
        if (!s.learnWords) return
        val word = rawWord.trim().lowercase()
        if (word.length !in 3..32) return
        if (!word.all { it in 'а'..'я' || it == 'ё' || it in 'a'..'z' || it == '-' || it == '\'' }) return
        if (word in s.userDictionary) return
        persist(sanitize(s.copy(userDictionary = s.userDictionary + word)))
    }

    @Synchronized
    fun clearUserDictionary() {
        persist(_settings.value.copy(userDictionary = emptyList()))
    }

    private fun persist(value: KeyboardSettings) {
        storeFile.parentFile?.mkdirs()
        val encoded = json.encodeToString(value)
        val tmp = File(storeFile.parentFile, "${storeFile.name}.tmp")
        tmp.writeText(encoded, Charsets.UTF_8)
        if (!tmp.renameTo(storeFile)) {
            storeFile.writeText(encoded, Charsets.UTF_8)
            tmp.delete()
        }
        _settings.value = value
    }
}
