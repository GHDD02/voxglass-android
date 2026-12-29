package com.voxglass.app.engine

import com.voxglass.app.data.TranscriptWord
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

enum class GateStatus {
    OK,
    NO_SPEECH,
    UNSUPPORTED_LANGUAGE,
    NEED_MORE_SPEECH
}

data class LanguageDetectionResult(
    val status: GateStatus,
    val lang: String,
    val pRu: Float,
    val pEn: Float,
    val topLang: String,
    val topProb: Float,
    val speechSec: Float
)

sealed interface AsrEvent {
    data class Commit(val words: List<TranscriptWord>) : AsrEvent
    data class Replace(val words: List<TranscriptWord>) : AsrEvent
    data class Partial(val open: List<TranscriptWord>, val tail: List<TranscriptWord>) : AsrEvent
    data class Eou(val at: Float, val probability: Float) : AsrEvent
}

@Serializable
private data class RawGateJson(
    val status: String = "NO_SPEECH",
    val lang: String = "",
    val pRu: Float = 0f,
    val pEn: Float = 0f,
    val topLang: String = "",
    val topProb: Float = 0f,
    val speechSec: Float = 0f
)

@Serializable
private data class RawWordJson(
    val text: String,
    val start: Float = 0f,
    val end: Float = 0f,
    val join: Boolean = false
)

@Serializable
private data class RawEventJson(
    val type: String,
    val words: List<RawWordJson> = emptyList(),
    val open: List<RawWordJson> = emptyList(),
    val tail: List<RawWordJson> = emptyList(),
    val at: Float = 0f,
    val p: Float = 0f
)

object AsrJsonParser {
    private val json = Json { ignoreUnknownKeys = true }

    fun parseGate(rawJson: String): LanguageDetectionResult {
        val dto = json.decodeFromString<RawGateJson>(rawJson)
        val status = when (dto.status) {
            "OK" -> GateStatus.OK
            "NO_SPEECH" -> GateStatus.NO_SPEECH
            "NEED_MORE_SPEECH" -> GateStatus.NEED_MORE_SPEECH
            else -> GateStatus.UNSUPPORTED_LANGUAGE
        }
        return LanguageDetectionResult(
            status = status,
            lang = dto.lang,
            pRu = dto.pRu,
            pEn = dto.pEn,
            topLang = dto.topLang,
            topProb = dto.topProb,
            speechSec = dto.speechSec
        )
    }

    fun parseEvents(rawJson: String): List<AsrEvent> {
        if (rawJson.isBlank() || rawJson == "[]") return emptyList()
        val list = json.decodeFromString<List<RawEventJson>>(rawJson)
        return list.mapNotNull { ev ->
            when (ev.type) {
                "commit" -> AsrEvent.Commit(ev.words.map { it.toModel() })
                "replace" -> AsrEvent.Replace(ev.words.map { it.toModel() })
                "partial" -> AsrEvent.Partial(
                    open = ev.open.map { it.toModel() },
                    tail = ev.tail.map { it.toModel() }
                )
                "eou" -> AsrEvent.Eou(ev.at, ev.p)
                else -> null
            }
        }
    }

    fun parseWords(rawJson: String?): List<TranscriptWord> {
        if (rawJson.isNullOrBlank() || rawJson == "[]") return emptyList()
        return json.decodeFromString<List<RawWordJson>>(rawJson).map { it.toModel() }
    }

    private fun RawWordJson.toModel() = TranscriptWord(
        text = text,
        start = start,
        end = end,
        join = join
    )
}

object NativeBridge {
    @Volatile
    private var loaded: Boolean = false

    fun ensureLoaded() {
        if (!loaded) {
            synchronized(this) {
                if (!loaded) {
                    System.loadLibrary("tinyasr_jni")
                    loaded = true
                }
            }
        }
    }

    external fun nativePinCurrentThreadToBigCores(): Int

    external fun nativeLoadModels(
        asrPath: String,
        vadPath: String,
        paraPath: String?,
        lidPath: String,
        threads: Int
    ): Long

    external fun nativeFreeModels(handle: Long)

    external fun nativeDetectLanguage(
        handle: Long,
        pcm: FloatArray,
        offset: Int,
        length: Int,
        exact: Boolean,
        isFinal: Boolean,
        mode: String
    ): String

    external fun nativeSessionNew(
        handle: Long,
        lang: String,
        beam: Int,
        lowCpu: Int
    ): Long

    external fun nativeSessionSetContext(
        sessionHandle: Long,
        title: String?,
        description: String?,
        caption: String?,
        score: Float
    )

    external fun nativeSessionPush(
        sessionHandle: Long,
        pcm: FloatArray,
        offset: Int,
        length: Int
    ): String

    external fun nativeSessionFinish(sessionHandle: Long): String

    external fun nativeSessionFree(sessionHandle: Long)

    external fun nativeFileNew(
        handle: Long,
        lang: String,
        beam: Int
    ): Long

    external fun nativeFileSetContext(
        fileHandle: Long,
        title: String?,
        description: String?,
        caption: String?,
        score: Float
    )

    external fun nativeFilePush(
        fileHandle: Long,
        pcm: FloatArray,
        offset: Int,
        length: Int
    )

    external fun nativeFileFinish(fileHandle: Long)

    external fun nativeFileNext(fileHandle: Long): String?

    external fun nativeFileProgress(fileHandle: Long): Float

    external fun nativeFileFree(fileHandle: Long)

    external fun nativeDspCreate(): Long

    external fun nativeDspReset(dspHandle: Long)

    external fun nativeDspProcessMono(
        dspHandle: Long,
        pcm: FloatArray,
        offset: Int,
        length: Int,
        cinemaMode: Boolean
    )

    external fun nativeDspStereoToMonoCinema(
        dspHandle: Long,
        stereo: FloatArray,
        frames: Int,
        sampleRate: Int
    ): FloatArray

    external fun nativeDspFree(dspHandle: Long)
}
