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
data class AppSettings(
    val isDarkTheme: Boolean = true,
    val fontSizeSp: Int = 16,
    val showTimestamps: Boolean = true,
    val highQualityBeam: Boolean = false,
    val dspEnabled: Boolean = true,
    val micNoiseSuppressor: Boolean = true,
    val cinemaMode: Boolean = true,
    val subtitleFontSp: Int = 18,
    val subtitleMaxLines: Int = 2,
    val subtitleBgAlpha: Float = 0.74f,
    val subtitleTouchLocked: Boolean = false
) {
    val activeBeam: Int
        get() = if (highQualityBeam) 8 else 4
}

class AppSettingsStore(filesDir: File) {
    private val json = Json { prettyPrint = false; ignoreUnknownKeys = true; encodeDefaults = true }
    private val storeFile = File(filesDir, "settings.json")
    private val _settings = MutableStateFlow(loadInternal())
    val settings: StateFlow<AppSettings> = _settings.asStateFlow()

    private fun loadInternal(): AppSettings {
        return runCatching {
            if (!storeFile.exists()) return AppSettings()
            val decoded = json.decodeFromString<AppSettings>(storeFile.readText(Charsets.UTF_8))
            sanitize(decoded)
        }.getOrDefault(AppSettings())
    }

    private fun sanitize(s: AppSettings): AppSettings = s.copy(
        fontSizeSp = s.fontSizeSp.coerceIn(13, 26),
        subtitleFontSp = s.subtitleFontSp.coerceIn(14, 28),
        subtitleMaxLines = s.subtitleMaxLines.coerceIn(1, 3),
        subtitleBgAlpha = if (s.subtitleBgAlpha.isFinite()) s.subtitleBgAlpha.coerceIn(0f, 0.95f) else 0.74f
    )

    @Synchronized
    fun update(transform: (AppSettings) -> AppSettings): AppSettings {
        val next = sanitize(transform(_settings.value))
        persist(next)
        return next
    }

    private fun persist(value: AppSettings) {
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
