package com.voxglass.app.engine

import android.content.Context
import android.net.Uri
import com.voxglass.app.data.ContextProfile
import com.voxglass.app.data.LanguageMode
import com.voxglass.app.data.TranscriptWord
import kotlinx.coroutines.ExecutorCoroutineDispatcher
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import kotlin.math.min

sealed interface LiveAsrUpdate {
    data class LanguageConfirmed(val lang: String, val confidence: Float) : LiveAsrUpdate
    data object SessionRolled : LiveAsrUpdate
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
 * Supports configurable beam width (4/8), 3-tier context biasing, live RU/EN switching,
 * accurate pre-buffer/intro timestamp offsets, and cinema soundtrack pause tolerance.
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

    val isModelsLoaded: Boolean
        get() = modelHandle != 0L

    private var liveSessionHandle: Long = 0L
    private var liveState: LiveGateState = LiveGateState.IDLE
    private var liveLang: String = ""
    private var liveMode: LanguageMode = LanguageMode.AUTO
    private var liveContext: ContextProfile = ContextProfile()
    private var liveBeam: Int = 4
    private var liveCinemaMode: Boolean = true
    private var liveFastStart: Boolean = false
    private var liveWordTimeOffsetSec: Float = 0f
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

    suspend fun unloadModelsIfUnused(): Boolean = withContext(dispatcher) {
        if (liveState != LiveGateState.IDLE || liveSessionHandle != 0L || modelHandle == 0L) {
            return@withContext false
        }
        NativeBridge.nativeFreeModels(modelHandle)
        modelHandle = 0L
        true
    }

    suspend fun beginLiveSession(
        mode: LanguageMode,
        profile: ContextProfile,
        beam: Int = 4,
        cinemaMode: Boolean = true,
        fastStart: Boolean = false
    ) = withContext(dispatcher) {
        releaseLiveSessionLocked()
        liveMode = mode
        liveLang = ""
        liveContext = profile
        liveBeam = beam.coerceIn(1, 12)
        liveCinemaMode = cinemaMode
        liveFastStart = fastStart
        liveWordTimeOffsetSec = 0f
        preBuffer.clear()
        samplesSinceLastCheck = 0

        if (fastStart && mode != LanguageMode.AUTO && modelHandle != 0L) {
            val s = NativeBridge.nativeSessionNew(modelHandle, mode.code, beam = liveBeam, lowCpu = 0)
            if (s != 0L) {
                liveSessionHandle = s
                liveLang = mode.code
                liveState = LiveGateState.STREAMING
                if (liveContext.hasContextBias()) {
                    applySessionContext(s, liveContext, liveBeam)
                }
                return@withContext
            }
        }
        liveState = LiveGateState.BUFFERING_FOR_LID
    }

    suspend fun pushLiveAudio(chunk: FloatArray): List<LiveAsrUpdate> = withContext(dispatcher) {
        if (chunk.isEmpty() || modelHandle == 0L) return@withContext emptyList()
        when (liveState) {
            LiveGateState.IDLE, LiveGateState.REJECTED -> emptyList()

            LiveGateState.BUFFERING_FOR_LID -> {
                preBuffer.append(chunk)
                samplesSinceLastCheck += chunk.size
                val total = preBuffer.size
                val minInitial = if (liveFastStart) 8_000 else 16_000
                val recheckInterval = if (liveFastStart) 4_000 else 8_000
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
                val events = parseAndOffsetEvents(raw, liveWordTimeOffsetSec)
                if (events.isEmpty()) emptyList() else listOf(LiveAsrUpdate.Events(events))
            }
        }
    }

    suspend fun updateLiveContext(profile: ContextProfile) = withContext(dispatcher) {
        liveContext = profile
        val s = liveSessionHandle
        if (s != 0L) {
            applySessionContext(s, profile, liveBeam)
        }
    }

    suspend fun switchLiveLanguage(newMode: LanguageMode): List<LiveAsrUpdate> = withContext(dispatcher) {
        liveMode = newMode
        if (modelHandle == 0L) return@withContext emptyList()

        when (liveState) {
            LiveGateState.IDLE -> emptyList()

            LiveGateState.REJECTED, LiveGateState.BUFFERING_FOR_LID -> {
                liveState = LiveGateState.BUFFERING_FOR_LID
                liveLang = ""
                liveWordTimeOffsetSec = 0f
                preBuffer.clear()
                samplesSinceLastCheck = 0
                emptyList()
            }

            LiveGateState.STREAMING -> {
                if (newMode == LanguageMode.AUTO || newMode.code == liveLang) {
                    return@withContext emptyList()
                }
                val out = mutableListOf<LiveAsrUpdate>()
                val old = liveSessionHandle
                if (old != 0L) {
                    val rawFinish = NativeBridge.nativeSessionFinish(old)
                    val finalEvents = parseAndOffsetEvents(rawFinish, liveWordTimeOffsetSec)
                    if (finalEvents.isNotEmpty()) {
                        out.add(LiveAsrUpdate.Events(finalEvents))
                    }
                    NativeBridge.nativeSessionFree(old)
                    liveSessionHandle = 0L
                }

                val targetLang = newMode.code
                val next = NativeBridge.nativeSessionNew(modelHandle, targetLang, liveBeam, lowCpu = 0)
                if (next == 0L) {
                    liveState = LiveGateState.BUFFERING_FOR_LID
                    liveLang = ""
                    liveWordTimeOffsetSec = 0f
                    out.add(LiveAsrUpdate.Error("Не удалось переключить язык сессии"))
                    return@withContext out
                }
                liveSessionHandle = next
                liveLang = targetLang
                // Reset internal offset; LiveSessionController applies cumulative sessionTimeOffsetSec on roll.
                liveWordTimeOffsetSec = 0f
                if (liveContext.hasContextBias()) {
                    applySessionContext(next, liveContext, liveBeam)
                }
                out.add(LiveAsrUpdate.SessionRolled)
                out.add(LiveAsrUpdate.LanguageConfirmed(targetLang, 1.0f))
                out
            }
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
                        val events = parseAndOffsetEvents(rawFinish, liveWordTimeOffsetSec)
                        if (events.isNotEmpty()) out.add(LiveAsrUpdate.Events(events))
                    }
                } else {
                    out.add(LiveAsrUpdate.NoSpeech)
                }
            }

            LiveGateState.STREAMING -> {
                if (liveSessionHandle != 0L) {
                    val rawFinish = NativeBridge.nativeSessionFinish(liveSessionHandle)
                    val events = parseAndOffsetEvents(rawFinish, liveWordTimeOffsetSec)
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

    private fun parseAndOffsetEvents(rawJson: String, offsetSec: Float): List<AsrEvent> {
        val events = runCatching { AsrJsonParser.parseEvents(rawJson) }.getOrDefault(emptyList())
        if (offsetSec <= 0.001f || events.isEmpty()) return events
        return events.map { ev ->
            when (ev) {
                is AsrEvent.Commit -> AsrEvent.Commit(offsetWords(ev.words, offsetSec))
                is AsrEvent.Replace -> AsrEvent.Replace(offsetWords(ev.words, offsetSec))
                is AsrEvent.Partial -> AsrEvent.Partial(
                    open = offsetWords(ev.open, offsetSec),
                    tail = offsetWords(ev.tail, offsetSec)
                )
                is AsrEvent.Eou -> ev.copy(at = ev.at + offsetSec)
            }
        }
    }

    private fun offsetWords(words: List<TranscriptWord>, offsetSec: Float): List<TranscriptWord> {
        if (offsetSec <= 0.001f || words.isEmpty()) return words
        return words.map { w ->
            if (w.text == "\n" || w.text == "\n\n") w
            else w.copy(start = w.start + offsetSec, end = w.end + offsetSec)
        }
    }

    private fun applySessionContext(sessionHandle: Long, profile: ContextProfile, beam: Int) {
        val score = if (beam >= 8) 1.45f else 1.35f
        NativeBridge.nativeSessionSetContext(
            sessionHandle = sessionHandle,
            title = profile.title.takeIf { it.isNotBlank() },
            description = profile.description.takeIf { it.isNotBlank() },
            caption = profile.captionString(),
            score = score
        )
    }

    private fun applyFileContext(fileHandle: Long, profile: ContextProfile, beam: Int) {
        val score = if (beam >= 8) 1.45f else 1.35f
        NativeBridge.nativeFileSetContext(
            fileHandle = fileHandle,
            title = profile.title.takeIf { it.isNotBlank() },
            description = profile.description.takeIf { it.isNotBlank() },
            caption = profile.captionString(),
            score = score
        )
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

        val tailKeepSamples = if (liveCinemaMode) 16_000 * 20 else 16_000 * 16

        return when (result.status) {
            GateStatus.NEED_MORE_SPEECH -> {
                preBuffer.keepTail(tailKeepSamples)
                emptyList()
            }

            GateStatus.NO_SPEECH -> {
                if (isFinal) {
                    liveState = LiveGateState.REJECTED
                    listOf(LiveAsrUpdate.NoSpeech)
                } else {
                    preBuffer.keepTail(tailKeepSamples)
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
                val s = NativeBridge.nativeSessionNew(modelHandle, chosenLang, beam = liveBeam, lowCpu = 0)
                if (s == 0L) {
                    liveState = LiveGateState.REJECTED
                    return listOf(LiveAsrUpdate.Error("Не удалось создать сессию распознавания"))
                }
                liveSessionHandle = s
                liveLang = chosenLang
                liveState = LiveGateState.STREAMING
                liveWordTimeOffsetSec = preBuffer.totalDroppedSamples / 16_000f
                if (liveContext.hasContextBias()) {
                    applySessionContext(s, liveContext, liveBeam)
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
                val events = parseAndOffsetEvents(replayRaw, liveWordTimeOffsetSec)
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
        liveWordTimeOffsetSec = 0f
        liveFastStart = false
        liveState = LiveGateState.IDLE
        liveLang = ""
    }

    suspend fun transcribeFile(
        context: Context,
        uri: Uri,
        mode: LanguageMode,
        profile: ContextProfile,
        beam: Int = 4,
        dspEnabled: Boolean = true,
        onUpdate: suspend (FileAsrUpdate) -> Unit
    ) {
        if (modelHandle == 0L) {
            onUpdate(FileAsrUpdate.Error("Модели ещё не загружены"))
            return
        }

        val clampedBeam = beam.coerceIn(1, 12)
        val lidBuffer = FloatAccumulator(maxSamples = 16_000 * 30)
        val waveformBins = WaveformCollector(targetBars = 96)
        var detectedDurationSec = 0f
        var fileHandle = 0L
        var dspHandle = 0L
        var chosenLang = ""
        var fileTimeOffsetSec = 0f
        var totalSamplesScanned = 0L
        var rejected = false

        try {
            if (dspEnabled) {
                dspHandle = withContext(dispatcher) {
                    runCatching { NativeBridge.nativeDspCreate() }.getOrDefault(0L)
                }
            }
            onUpdate(FileAsrUpdate.Progress(0.02f, "Декодирование аудио..."))

            val decodedInfo = AudioDecoder.decodeTo16kMono(
                context = context,
                uri = uri,
                onInfo = { info ->
                    detectedDurationSec = info.durationSec
                }
            ) { rawChunk, decodeProgress ->
                val chunk = if (dspHandle != 0L && rawChunk.isNotEmpty()) {
                    withContext(dispatcher) {
                        val copy = rawChunk.copyOf()
                        NativeBridge.nativeDspProcessMono(dspHandle, copy, 0, copy.size, cinemaMode = false)
                        copy
                    }
                } else {
                    rawChunk
                }

                waveformBins.add(chunk)
                totalSamplesScanned += chunk.size
                if (rejected) return@decodeTo16kMono

                if (fileHandle == 0L) {
                    lidBuffer.append(chunk)
                    val maxScanSamples = 16_000L * 300L // scan up to 5 min of intro music/silence
                    if (lidBuffer.size >= 16_000 * 30) {
                        val decision = detectFileLanguageOnEngine(lidBuffer.snapshot(), mode, isFinal = false)
                        when (decision.status) {
                            GateStatus.NO_SPEECH, GateStatus.NEED_MORE_SPEECH -> {
                                if (totalSamplesScanned >= maxScanSamples) {
                                    rejected = true
                                    onUpdate(FileAsrUpdate.NoSpeech)
                                } else {
                                    // Keep last 10s so speech beginning across boundary is never cut off
                                    lidBuffer.keepTail(16_000 * 10)
                                    onUpdate(
                                        FileAsrUpdate.Progress(
                                            (decodeProgress * 0.2f).coerceIn(0.02f, 0.18f),
                                            "Поиск речи во вступлении…"
                                        )
                                    )
                                }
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
                                fileTimeOffsetSec = lidBuffer.totalDroppedSamples / 16_000f
                                onUpdate(FileAsrUpdate.LanguageConfirmed(chosenLang))
                                onUpdate(FileAsrUpdate.Progress(0.10f, "Распознавание (${chosenLang.uppercase()})..."))
                                val initial = lidBuffer.snapshot()
                                lidBuffer.clear()
                                fileHandle = startFileAndPush(chosenLang, profile, clampedBeam, initial, fileTimeOffsetSec) { words ->
                                    onUpdate(FileAsrUpdate.WordsChunk(words, decodeProgress.coerceIn(0.1f, 0.96f)))
                                }
                            }
                        }
                    } else {
                        onUpdate(FileAsrUpdate.Progress((decodeProgress * 0.2f).coerceIn(0.02f, 0.18f), "Анализ языка..."))
                    }
                } else {
                    val wordsList = pushFileChunkAndDrain(fileHandle, chunk, fileTimeOffsetSec)
                    val p = (0.12f + decodeProgress * 0.82f).coerceIn(0.12f, 0.95f)
                    if (wordsList.isNotEmpty()) {
                        onUpdate(FileAsrUpdate.WordsChunk(wordsList, p))
                    } else {
                        onUpdate(FileAsrUpdate.Progress(p, "Распознавание (${chosenLang.uppercase()})..."))
                    }
                }
            }

            if (rejected) return

            if (fileHandle == 0L) {
                if (lidBuffer.size == 0) {
                    onUpdate(FileAsrUpdate.NoSpeech)
                    return
                }
                val decision = detectFileLanguageOnEngine(lidBuffer.snapshot(), mode, isFinal = true)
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
                        fileTimeOffsetSec = lidBuffer.totalDroppedSamples / 16_000f
                        onUpdate(FileAsrUpdate.LanguageConfirmed(chosenLang))
                        onUpdate(FileAsrUpdate.Progress(0.35f, "Распознавание (${chosenLang.uppercase()})..."))
                        val initial = lidBuffer.snapshot()
                        lidBuffer.clear()
                        fileHandle = startFileAndPush(chosenLang, profile, clampedBeam, initial, fileTimeOffsetSec) { words ->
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
            val tailWords = finishFileAndDrain(fileHandle, fileTimeOffsetSec)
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
            val d = dspHandle
            if (h != 0L || d != 0L) {
                withContext(dispatcher) {
                    if (h != 0L) NativeBridge.nativeFileFree(h)
                    if (d != 0L) NativeBridge.nativeDspFree(d)
                }
            }
        }
    }

    private suspend fun detectFileLanguageOnEngine(
        samples: FloatArray,
        mode: LanguageMode,
        isFinal: Boolean
    ): LanguageDetectionResult = withContext(dispatcher) {
        val raw = NativeBridge.nativeDetectLanguage(
            handle = modelHandle,
            pcm = samples,
            offset = 0,
            length = samples.size,
            exact = isFinal,
            isFinal = isFinal,
            mode = mode.code
        )
        AsrJsonParser.parseGate(raw)
    }

    private suspend fun startFileAndPush(
        lang: String,
        profile: ContextProfile,
        beam: Int,
        initialPcm: FloatArray,
        offsetSec: Float,
        onWords: suspend (List<TranscriptWord>) -> Unit
    ): Long {
        val (handle, words) = withContext(dispatcher) {
            val h = NativeBridge.nativeFileNew(modelHandle, lang, beam = beam)
            if (h == 0L) return@withContext 0L to emptyList<TranscriptWord>()
            if (profile.hasContextBias()) {
                applyFileContext(h, profile, beam)
            }
            NativeBridge.nativeFilePush(h, initialPcm, 0, initialPcm.size)
            val collected = mutableListOf<TranscriptWord>()
            while (true) {
                val next = NativeBridge.nativeFileNext(h) ?: break
                collected.addAll(offsetWords(AsrJsonParser.parseWords(next), offsetSec))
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
        pcm: FloatArray,
        offsetSec: Float
    ): List<TranscriptWord> = withContext(dispatcher) {
        NativeBridge.nativeFilePush(handle, pcm, 0, pcm.size)
        val collected = mutableListOf<TranscriptWord>()
        while (true) {
            val next = NativeBridge.nativeFileNext(handle) ?: break
            collected.addAll(offsetWords(AsrJsonParser.parseWords(next), offsetSec))
        }
        collected
    }

    private suspend fun finishFileAndDrain(handle: Long, offsetSec: Float): List<TranscriptWord> = withContext(dispatcher) {
        NativeBridge.nativeFileFinish(handle)
        val collected = mutableListOf<TranscriptWord>()
        while (true) {
            val next = NativeBridge.nativeFileNext(handle) ?: break
            collected.addAll(offsetWords(AsrJsonParser.parseWords(next), offsetSec))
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
    var totalDroppedSamples: Long = 0L
        private set

    fun append(chunk: FloatArray) {
        if (chunk.isEmpty()) return
        if (chunk.size >= maxSamples) {
            totalDroppedSamples += size + (chunk.size - maxSamples)
            data = chunk.copyOfRange(chunk.size - maxSamples, chunk.size)
            size = maxSamples
            return
        }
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
        if (count <= 0) return
        if (count >= size) {
            totalDroppedSamples += size
            size = 0
            return
        }
        data.copyInto(data, destinationOffset = 0, startIndex = count, endIndex = size)
        size -= count
        totalDroppedSamples += count
    }

    fun snapshot(): FloatArray = data.copyOf(size)

    fun clear() {
        size = 0
        totalDroppedSamples = 0L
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
