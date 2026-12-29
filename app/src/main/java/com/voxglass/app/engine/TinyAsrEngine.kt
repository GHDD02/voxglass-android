package com.voxglass.app.engine

import android.content.Context
import android.net.Uri
import com.voxglass.app.data.LanguageMode
import com.voxglass.app.data.TranscriptWord
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import kotlin.math.min

sealed interface LiveAsrUpdate {
    data class LanguageConfirmed(val lang: String, val confidence: Float) : LiveAsrUpdate
    data class Events(val events: List<AsrEvent>) : LiveAsrUpdate
    data class UnsupportedLanguage(val detectedLang: String, val pRu: Float, val pEn: Float) : LiveAsrUpdate
    data object NoSpeech : LiveAsrUpdate
    data class Error(val message: String) : LiveAsrUpdate
}

sealed interface FileAsrUpdate {
    data class Progress(val progress: Float, val stage: String) : FileAsrUpdate
    data class LanguageConfirmed(val lang: String) : FileAsrUpdate
    data class WordsChunk(val words: List<TranscriptWord>, val progress: Float) : FileAsrUpdate
    data class Completed(val lang: String, val durationSec: Float, val waveform: List<Float>) : FileAsrUpdate
    data class UnsupportedLanguage(val detectedLang: String, val pRu: Float, val pEn: Float) : FileAsrUpdate
    data object NoSpeech : FileAsrUpdate
    data class Error(val message: String) : FileAsrUpdate
}

/**
 * Owns the native TinyASR + TinyLID handles on a single dedicated thread pinned to big CPU cores.
 * Enforces strict Russian/English-only language gating before launching ASR.
 */
class TinyAsrEngine {
    private val dispatcher: ExecutorCoroutineDispatcher = Executors.newSingleThreadExecutor { r ->
        Thread(r, "voxglass-asr-bigcore").apply {
            priority = Thread.MAX_PRIORITY - 1
            isDaemon = true
        }
    }.asCoroutineDispatcher()

    @Volatile
    private var modelHandle: Long = 0L

    @Volatile
    private var activeThreads: Int = 1

    private var liveSessionHandle: Long = 0L
    private var liveState: LiveGateState = LiveGateState.IDLE
    private var liveLang: String = ""
    private var liveMode: LanguageMode = LanguageMode.AUTO
    private var liveHotwords: String? = null
    private val preBuffer = FloatAccumulator(maxSamples = 16_000 * 30)
    private var samplesSinceLastCheck: Int = 0

    private enum class LiveGateState {
        IDLE,
        BUFFERING_FOR_LID,
        STREAMING,
        REJECTED
    }

    suspend fun initialize(paths: ModelPaths): Result<Int> = withContext(dispatcher) {
        if (modelHandle != 0L) return@withContext Result.success(activeThreads)
        runCatching {
            NativeBridge.ensureLoaded()
            val bigCores = NativeBridge.nativePinCurrentThreadToBigCores()
            val threads = if (bigCores > 0) bigCores else Runtime.getRuntime().availableProcessors().coerceIn(1, 2)
            activeThreads = threads
            val handle = NativeBridge.nativeLoadModels(
                asrPath = paths.asrPath,
                vadPath = paths.vadPath,
                paraPath = paths.paraPath,
                lidPath = paths.lidPath,
                threads = threads
            )
            check(handle != 0L) { "Не удалось загрузить модели TinyASR" }
            modelHandle = handle
            threads
        }
    }

    suspend fun beginLiveSession(
        mode: LanguageMode,
        hotwordsCaption: String?
    ) = withContext(dispatcher) {
        releaseLiveSessionLocked()
        liveState = LiveGateState.BUFFERING_FOR_LID
        liveMode = mode
        liveLang = ""
        liveHotwords = hotwordsCaption?.takeIf { it.isNotBlank() }
        preBuffer.clear()
        samplesSinceLastCheck = 0
    }

    suspend fun pushLiveAudio(chunk: FloatArray): List<LiveAsrUpdate> = withContext(dispatcher) {
        if (chunk.isEmpty() || modelHandle == 0L) return@withContext emptyList()
        when (liveState) {
            LiveGateState.IDLE, LiveGateState.REJECTED -> emptyList()

            LiveGateState.BUFFERING_FOR_LID -> {
                preBuffer.append(chunk)
                samplesSinceLastCheck += chunk.size
                val total = preBuffer.size
                val minInitial = 16_000 // ~1.0 s before first check
                val recheckInterval = 8_000 // recheck every 0.5 s
                if (total < minInitial || samplesSinceLastCheck < recheckInterval) {
                    return@withContext emptyList()
                }
                samplesSinceLastCheck = 0
                runLiveLanguageGateAndMaybeStart(exact = false, isFinal = false)
            }

            LiveGateState.STREAMING -> {
                val s = liveSessionHandle
                if (s == 0L) return@withContext emptyList()
                val raw = NativeBridge.nativeSessionPush(s, chunk, 0, chunk.size)
                val events = runCatching { AsrJsonParser.parseEvents(raw) }.getOrDefault(emptyList())
                if (events.isEmpty()) emptyList() else listOf(LiveAsrUpdate.Events(events))
            }
        }
    }

    suspend fun updateLiveHotwords(hotwordsCaption: String?) = withContext(dispatcher) {
        val clean = hotwordsCaption?.takeIf { it.isNotBlank() }
        liveHotwords = clean
        val s = liveSessionHandle
        if (s != 0L) {
            NativeBridge.nativeSessionSetContext(s, null, null, clean, 1.5f)
        }
    }

    suspend fun finishLiveSession(): List<LiveAsrUpdate> = withContext(dispatcher) {
        val out = mutableListOf<LiveAsrUpdate>()
        when (liveState) {
            LiveGateState.BUFFERING_FOR_LID -> {
                if (preBuffer.size > 0 && modelHandle != 0L) {
                    val gateUpdates = runLiveLanguageGateAndMaybeStart(exact = true, isFinal = true)
                    out.addAll(gateUpdates)
                    if (liveState == LiveGateState.STREAMING && liveSessionHandle != 0L) {
                        val rawFinish = NativeBridge.nativeSessionFinish(liveSessionHandle)
                        val events = runCatching { AsrJsonParser.parseEvents(rawFinish) }.getOrDefault(emptyList())
                        if (events.isNotEmpty()) out.add(LiveAsrUpdate.Events(events))
                    }
                } else {
                    out.add(LiveAsrUpdate.NoSpeech)
                }
            }

            LiveGateState.STREAMING -> {
                if (liveSessionHandle != 0L) {
                    val rawFinish = NativeBridge.nativeSessionFinish(liveSessionHandle)
                    val events = runCatching { AsrJsonParser.parseEvents(rawFinish) }.getOrDefault(emptyList())
                    if (events.isNotEmpty()) out.add(LiveAsrUpdate.Events(events))
                }
            }

            LiveGateState.IDLE, LiveGateState.REJECTED -> Unit
        }
        releaseLiveSessionLocked()
        out
    }

    suspend fun abortLiveSession() = withContext(dispatcher) {
        releaseLiveSessionLocked()
    }

    private fun runLiveLanguageGateAndMaybeStart(
        exact: Boolean = false,
        isFinal: Boolean = false
    ): List<LiveAsrUpdate> {
        val buf = preBuffer.snapshot()
        val rawGate = NativeBridge.nativeDetectLanguage(
            handle = modelHandle,
            pcm = buf,
            offset = 0,
            length = buf.size,
            exact = exact,
            isFinal = isFinal,
            mode = liveMode.code
        )
        val result = runCatching { AsrJsonParser.parseGate(rawGate) }.getOrElse {
            return listOf(LiveAsrUpdate.Error("Ошибка проверки языка: ${it.message}"))
        }

        return when (result.status) {
            GateStatus.NEED_MORE_SPEECH -> {
                // Keep buffering (cap tail at 16s during long silence) without rejecting early
                preBuffer.keepTail(16_000 * 16)
                emptyList()
            }

            GateStatus.NO_SPEECH -> {
                if (isFinal) {
                    liveState = LiveGateState.REJECTED
                    listOf(LiveAsrUpdate.NoSpeech)
                } else {
                    preBuffer.keepTail(16_000 * 16)
                    emptyList()
                }
            }

            GateStatus.UNSUPPORTED_LANGUAGE -> {
                liveState = LiveGateState.REJECTED
                preBuffer.clear()
                listOf(
                    LiveAsrUpdate.UnsupportedLanguage(
                        detectedLang = result.topLang,
                        pRu = result.pRu,
                        pEn = result.pEn
                    )
                )
            }

            GateStatus.OK -> {
                val chosenLang = result.lang.ifEmpty { "ru" }
                val s = NativeBridge.nativeSessionNew(modelHandle, chosenLang, beam = 4, lowCpu = 0)
                if (s == 0L) {
                    liveState = LiveGateState.REJECTED
                    return listOf(LiveAsrUpdate.Error("Не удалось создать сессию распознавания"))
                }
                liveSessionHandle = s
                liveLang = chosenLang
                liveState = LiveGateState.STREAMING
                liveHotwords?.let {
                    NativeBridge.nativeSessionSetContext(s, null, null, it, 1.5f)
                }
                val updates = mutableListOf<LiveAsrUpdate>(
                    LiveAsrUpdate.LanguageConfirmed(
                        lang = chosenLang,
                        confidence = if (chosenLang == "ru") result.pRu else result.pEn
                    )
                )
                val replayBuf = normalizeQuietBuffer(buf)
                val replayRaw = NativeBridge.nativeSessionPush(s, replayBuf, 0, replayBuf.size)
                preBuffer.clear()
                val events = runCatching { AsrJsonParser.parseEvents(replayRaw) }.getOrDefault(emptyList())
                if (events.isNotEmpty()) {
                    updates.add(LiveAsrUpdate.Events(events))
                }
                updates
            }
        }
    }

    private fun normalizeQuietBuffer(samples: FloatArray): FloatArray {
        var peak = 0f
        for (v in samples) {
            val a = kotlin.math.abs(v)
            if (a > peak) peak = a
        }
        if (peak < 0.004f || peak >= 0.18f) return samples
        val gain = (0.40f / peak).coerceAtMost(5.0f)
        return FloatArray(samples.size) { i -> (samples[i] * gain).coerceIn(-1f, 1f) }
    }

    private fun releaseLiveSessionLocked() {
        if (liveSessionHandle != 0L) {
            NativeBridge.nativeSessionFree(liveSessionHandle)
            liveSessionHandle = 0L
        }
        preBuffer.clear()
        samplesSinceLastCheck = 0
        liveState = LiveGateState.IDLE
        liveLang = ""
    }

    suspend fun transcribeFile(
        context: Context,
        uri: Uri,
        mode: LanguageMode,
        hotwordsCaption: String?,
        onUpdate: suspend (FileAsrUpdate) -> Unit
    ) {
        if (modelHandle == 0L) {
            onUpdate(FileAsrUpdate.Error("Модели ещё не загружены"))
            return
        }

        val lidBuffer = FloatAccumulator(maxSamples = 16_000 * 30)
        val waveformBins = WaveformCollector(targetBars = 96)
        var detectedDurationSec = 0f
        var fileHandle = 0L
        var chosenLang = ""
        var rejected = false

        try {
            onUpdate(FileAsrUpdate.Progress(0.02f, "Декодирование аудио..."))

            val decodedInfo = AudioDecoder.decodeTo16kMono(
                context = context,
                uri = uri,
                onInfo = { info ->
                    detectedDurationSec = info.durationSec
                }
            ) { chunk, decodeProgress ->
                waveformBins.add(chunk)
                if (rejected) return@decodeTo16kMono

                if (fileHandle == 0L) {
                    lidBuffer.append(chunk)
                    if (lidBuffer.size >= 16_000 * 30) {
                        val decision = detectFileLanguageOnEngine(lidBuffer.snapshot(), mode)
                        when (decision.status) {
                            GateStatus.NO_SPEECH, GateStatus.NEED_MORE_SPEECH -> {
                                rejected = true
                                onUpdate(FileAsrUpdate.NoSpeech)
                                return@decodeTo16kMono
                            }

                            GateStatus.UNSUPPORTED_LANGUAGE -> {
                                rejected = true
                                onUpdate(
                                    FileAsrUpdate.UnsupportedLanguage(
                                        detectedLang = decision.topLang,
                                        pRu = decision.pRu,
                                        pEn = decision.pEn
                                    )
                                )
                                return@decodeTo16kMono
                            }

                            GateStatus.OK -> {
                                chosenLang = decision.lang.ifEmpty { "ru" }
                                onUpdate(FileAsrUpdate.LanguageConfirmed(chosenLang))
                                onUpdate(FileAsrUpdate.Progress(0.10f, "Распознавание (${chosenLang.uppercase()})..."))
                                val initial = lidBuffer.snapshot()
                                lidBuffer.clear()
                                fileHandle = startFileAndPush(chosenLang, hotwordsCaption, initial) { words ->
                                    onUpdate(FileAsrUpdate.WordsChunk(words, decodeProgress.coerceIn(0.1f, 0.96f)))
                                }
                            }
                        }
                    } else {
                        onUpdate(FileAsrUpdate.Progress((decodeProgress * 0.2f).coerceIn(0.02f, 0.18f), "Анализ языка..."))
                    }
                } else {
                    val wordsList = pushFileChunkAndDrain(fileHandle, chunk)
                    val p = (0.12f + decodeProgress * 0.82f).coerceIn(0.12f, 0.95f)
                    if (wordsList.isNotEmpty()) {
                        onUpdate(FileAsrUpdate.WordsChunk(wordsList, p))
                    } else {
                        onUpdate(FileAsrUpdate.Progress(p, "Распознавание (${chosenLang.uppercase()})..."))
                    }
                }
            }

            if (rejected) return

            // Short file (< 30s): run strict language gate once on the whole recording
            if (fileHandle == 0L) {
                if (lidBuffer.size == 0) {
                    onUpdate(FileAsrUpdate.NoSpeech)
                    return
                }
                val decision = detectFileLanguageOnEngine(lidBuffer.snapshot(), mode)
                when (decision.status) {
                    GateStatus.NO_SPEECH, GateStatus.NEED_MORE_SPEECH -> {
                        onUpdate(FileAsrUpdate.NoSpeech)
                        return
                    }

                    GateStatus.UNSUPPORTED_LANGUAGE -> {
                        onUpdate(
                            FileAsrUpdate.UnsupportedLanguage(
                                detectedLang = decision.topLang,
                                pRu = decision.pRu,
                                pEn = decision.pEn
                            )
                        )
                        return
                    }

                    GateStatus.OK -> {
                        chosenLang = decision.lang.ifEmpty { "ru" }
                        onUpdate(FileAsrUpdate.LanguageConfirmed(chosenLang))
                        onUpdate(FileAsrUpdate.Progress(0.35f, "Распознавание (${chosenLang.uppercase()})..."))
                        val initial = lidBuffer.snapshot()
                        lidBuffer.clear()
                        fileHandle = startFileAndPush(chosenLang, hotwordsCaption, initial) { words ->
                            onUpdate(FileAsrUpdate.WordsChunk(words, 0.72f))
                        }
                    }
                }
            }

            if (fileHandle == 0L) {
                onUpdate(FileAsrUpdate.Error("Не удалось инициализировать декодер речи"))
                return
            }

            onUpdate(FileAsrUpdate.Progress(0.95f, "Финальная расстановка абзацев..."))
            val tailWords = finishFileAndDrain(fileHandle)
            if (tailWords.isNotEmpty()) {
                onUpdate(FileAsrUpdate.WordsChunk(tailWords, 0.99f))
            }

            val finalDuration = if (decodedInfo.durationSec > 0f) {
                decodedInfo.durationSec
            } else {
                detectedDurationSec
            }
            onUpdate(
                FileAsrUpdate.Completed(
                    lang = chosenLang,
                    durationSec = finalDuration,
                    waveform = waveformBins.build()
                )
            )
        } catch (ce: kotlinx.coroutines.CancellationException) {
            throw ce
        } catch (t: Throwable) {
            onUpdate(FileAsrUpdate.Error(t.message ?: "Ошибка обработки файла"))
        } finally {
            val h = fileHandle
            if (h != 0L) {
                withContext(dispatcher) {
                    NativeBridge.nativeFileFree(h)
                }
            }
        }
    }

    private suspend fun detectFileLanguageOnEngine(
        samples: FloatArray,
        mode: LanguageMode
    ): LanguageDetectionResult = withContext(dispatcher) {
        val raw = NativeBridge.nativeDetectLanguage(
            handle = modelHandle,
            pcm = samples,
            offset = 0,
            length = samples.size,
            exact = true,
            isFinal = true,
            mode = mode.code
        )
        AsrJsonParser.parseGate(raw)
    }

    private suspend fun startFileAndPush(
        lang: String,
        hotwords: String?,
        initialPcm: FloatArray,
        onWords: suspend (List<TranscriptWord>) -> Unit
    ): Long {
        val (handle, words) = withContext(dispatcher) {
            val h = NativeBridge.nativeFileNew(modelHandle, lang, beam = 4)
            if (h == 0L) return@withContext 0L to emptyList<TranscriptWord>()
            val cleanHotwords = hotwords?.takeIf { it.isNotBlank() }
            if (cleanHotwords != null) {
                NativeBridge.nativeFileSetContext(h, null, null, cleanHotwords, 1.5f)
            }
            NativeBridge.nativeFilePush(h, initialPcm, 0, initialPcm.size)
            val collected = mutableListOf<TranscriptWord>()
            while (true) {
                val next = NativeBridge.nativeFileNext(h) ?: break
                collected.addAll(AsrJsonParser.parseWords(next))
            }
            h to collected
        }
        if (words.isNotEmpty()) {
            onWords(words)
        }
        return handle
    }

    private suspend fun pushFileChunkAndDrain(
        handle: Long,
        pcm: FloatArray
    ): List<TranscriptWord> = withContext(dispatcher) {
        NativeBridge.nativeFilePush(handle, pcm, 0, pcm.size)
        val collected = mutableListOf<TranscriptWord>()
        while (true) {
            val next = NativeBridge.nativeFileNext(handle) ?: break
            collected.addAll(AsrJsonParser.parseWords(next))
        }
        collected
    }

    private suspend fun finishFileAndDrain(handle: Long): List<TranscriptWord> = withContext(dispatcher) {
        NativeBridge.nativeFileFinish(handle)
        val collected = mutableListOf<TranscriptWord>()
        while (true) {
            val next = NativeBridge.nativeFileNext(handle) ?: break
            collected.addAll(AsrJsonParser.parseWords(next))
        }
        collected
    }

    suspend fun release() = withContext(dispatcher) {
        releaseLiveSessionLocked()
        if (modelHandle != 0L) {
            NativeBridge.nativeFreeModels(modelHandle)
            modelHandle = 0L
        }
    }
}

private class FloatAccumulator(private val maxSamples: Int) {
    private var data = FloatArray(16_000 * 4)
    var size: Int = 0
        private set

    fun append(chunk: FloatArray) {
        if (chunk.isEmpty()) return
        if (size + chunk.size > maxSamples) {
            val overflow = size + chunk.size - maxSamples
            dropFirst(overflow)
        }
        val needed = size + chunk.size
        if (needed > data.size) {
            var nextCap = data.size * 2
            while (nextCap < needed) nextCap *= 2
            data = data.copyOf(min(nextCap, maxSamples))
        }
        val copyCount = min(chunk.size, maxSamples - size)
        chunk.copyInto(data, destinationOffset = size, startIndex = 0, endIndex = copyCount)
        size += copyCount
    }

    fun keepTail(keepCount: Int) {
        if (size <= keepCount) return
        dropFirst(size - keepCount)
    }

    private fun dropFirst(count: Int) {
        if (count >= size) {
            size = 0
            return
        }
        data.copyInto(data, destinationOffset = 0, startIndex = count, endIndex = size)
        size -= count
    }

    fun snapshot(): FloatArray = data.copyOf(size)

    fun clear() {
        size = 0
    }
}

private class WaveformCollector(private val targetBars: Int) {
    private val peaks = mutableListOf<Float>()

    fun add(pcm: FloatArray) {
        if (pcm.isEmpty()) return
        var sumSq = 0.0
        for (v in pcm) sumSq += v * v
        val rms = kotlin.math.sqrt(sumSq / pcm.size).toFloat()
        peaks.add((rms * 3.8f).coerceIn(0.06f, 1f))
    }

    fun build(): List<Float> {
        if (peaks.isEmpty()) return List(targetBars) { 0.14f }
        if (peaks.size <= targetBars) return peaks.toList()
        val out = ArrayList<Float>(targetBars)
        val step = peaks.size.toDouble() / targetBars
        for (i in 0 until targetBars) {
            val start = (i * step).toInt()
            val end = ((i + 1) * step).toInt().coerceIn(start + 1, peaks.size)
            var maxV = 0.08f
            for (j in start until end) {
                if (peaks[j] > maxV) maxV = peaks[j]
            }
            out.add(maxV)
        }
        return out
    }
}
