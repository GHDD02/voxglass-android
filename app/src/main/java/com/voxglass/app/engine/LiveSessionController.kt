package com.voxglass.app.engine

import android.content.Context
import android.content.Intent
import androidx.annotation.VisibleForTesting
import com.voxglass.app.data.AppSettingsStore
import com.voxglass.app.data.Bookmark
import com.voxglass.app.data.HotwordsStore
import com.voxglass.app.data.LanguageMode
import com.voxglass.app.data.TextPostProcessor
import com.voxglass.app.data.TranscriptRecord
import com.voxglass.app.data.TranscriptRepository
import com.voxglass.app.data.TranscriptSource
import com.voxglass.app.data.TranscriptWord
import com.voxglass.app.data.formatDuration
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.UUID

data class LiveRejectionState(
    val isNoSpeech: Boolean,
    val detectedLang: String? = null
)

data class LiveSessionState(
    val modelState: ModelInstallState = ModelInstallState.Idle,
    val engineReady: Boolean = false,
    val engineError: String? = null,
    val selectedSource: TranscriptSource = TranscriptSource.MICROPHONE,
    val selectedLangMode: LanguageMode = LanguageMode.AUTO,
    val isRecording: Boolean = false,
    val isPaused: Boolean = false,
    val isDetectingLang: Boolean = false,
    val detectedLang: String = "",
    val elapsedSec: Float = 0f,
    val waveform: List<Float> = emptyList(),
    val words: List<TranscriptWord> = emptyList(),
    val openPartial: List<TranscriptWord> = emptyList(),
    val tailPartial: List<TranscriptWord> = emptyList(),
    val bookmarks: List<Bookmark> = emptyList(),
    val rejection: LiveRejectionState? = null,
    val lastRecord: TranscriptRecord? = null,
    val subtitleLines: List<SubtitleLine> = emptyList(),
    val subtitleLastActivityMs: Long = 0L,
    val overlayRunning: Boolean = false,
    val subtitlesVisible: Boolean = true
)

/**
 * Application-scoped single source of truth for TinyASR live recognition,
 * lazy model installation, subtitle line wrapping, and transcript auto-saving.
 * Runs independently of MainActivity so floating bubble, movie subtitles, and IME dictation coexist safely.
 */
class LiveSessionController(
    private val appContext: Context,
    private val installer: ModelInstaller,
    private val engine: TinyAsrEngine,
    private val repo: TranscriptRepository,
    private val hotwordsStore: HotwordsStore,
    private val settingsStore: AppSettingsStore,
    private val voiceInputArbiter: VoiceInputArbiter = VoiceInputArbiter()
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val modelLoadMutex = Mutex()
    private var idleUnloadJob: Job? = null

    @Volatile
    private var isMainActivityVisible: Boolean = false

    private val _state = MutableStateFlow(LiveSessionState())
    val state: StateFlow<LiveSessionState> = _state.asStateFlow()

    private val _messages = MutableSharedFlow<String>(extraBufferCapacity = 12)
    val messages: SharedFlow<String> = _messages.asSharedFlow()

    val isLiveRecording: Boolean
        get() = _state.value.isRecording

    private var liveWasRunning = false
    private var discardingLive = false
    private var rejectedLive = false
    private var pendingWavPath: String? = null
    private var liveSessionStartedAt: Long = 0L
    private var sessionTimeOffsetSec: Float = 0f
    private var archivedSessionWords: List<TranscriptWord> = emptyList()
    private var currentSessionWords: List<TranscriptWord> = emptyList()

    @Volatile
    private var subtitleCharsPerLine: Int = 29

    init {
        scope.launch {
            installer.state.collect { mState ->
                _state.update { it.copy(modelState = mState) }
            }
        }
        scope.launch {
            settingsStore.settings.collect {
                rebuildSubtitles(updateTimestamp = false)
            }
        }
        scope.launch {
            hotwordsStore.profile.collect { profile ->
                engine.updateLiveContext(profile)
                rebuildSubtitles(updateTimestamp = false)
            }
        }
        scope.launch {
            LiveCaptureService.status.collect { status ->
                handleCaptureStatus(status)
            }
        }
        scope.launch {
            LiveCaptureService.chunks.collect { chunk ->
                handleCaptureChunk(chunk)
            }
        }
    }

    fun setMainActivityVisible(visible: Boolean) {
        isMainActivityVisible = visible
        if (visible) {
            idleUnloadJob?.cancel()
            idleUnloadJob = null
        } else {
            scheduleIdleModelUnloadIfEligible()
        }
    }

    fun ensureModelsReady() {
        idleUnloadJob?.cancel()
        idleUnloadJob = null
        if (_state.value.engineReady && engine.isModelsLoaded) return
        scope.launch { awaitModelsReady() }
    }

    suspend fun awaitModelsReady(): Result<Unit> = modelLoadMutex.withLock {
        idleUnloadJob?.cancel()
        idleUnloadJob = null
        if (_state.value.engineReady && engine.isModelsLoaded) {
            return@withLock Result.success(Unit)
        }
        _state.update { it.copy(engineError = null) }
        val installResult = installer.ensureInstalled()
        installResult.fold(
            onSuccess = { paths ->
                engine.initialize(paths).fold(
                    onSuccess = {
                        _state.update { it.copy(engineReady = true, engineError = null) }
                        Result.success(Unit)
                    },
                    onFailure = { err ->
                        _state.update {
                            it.copy(
                                engineReady = false,
                                engineError = err.message ?: "Ошибка загрузки TinyASR"
                            )
                        }
                        Result.failure(err)
                    }
                )
            },
            onFailure = { err ->
                _state.update {
                    it.copy(
                        engineReady = false,
                        engineError = err.message ?: "Ошибка распаковки моделей"
                    )
                }
                Result.failure(err)
            }
        )
    }

    fun bootstrapModels() = ensureModelsReady()

    fun scheduleIdleModelUnloadIfEligible(delayMs: Long = IDLE_UNLOAD_DELAY_MS) {
        idleUnloadJob?.cancel()
        idleUnloadJob = scope.launch {
            delay(delayMs)
            val eligible = !isMainActivityVisible &&
                !_state.value.overlayRunning &&
                !isLiveRecording &&
                voiceInputArbiter.currentOwner() == VoiceInputArbiter.Owner.NONE
            if (!eligible) return@launch
            modelLoadMutex.withLock {
                val stillEligible = !isMainActivityVisible &&
                    !_state.value.overlayRunning &&
                    !isLiveRecording &&
                    voiceInputArbiter.currentOwner() == VoiceInputArbiter.Owner.NONE
                if (stillEligible && engine.unloadModelsIfUnused()) {
                    _state.update { it.copy(engineReady = false) }
                }
            }
        }
    }

    fun selectSource(source: TranscriptSource) {
        _state.update { it.copy(selectedSource = source) }
    }

    fun selectLangMode(mode: LanguageMode) {
        _state.update { it.copy(selectedLangMode = mode) }
        if (_state.value.isRecording) {
            scope.launch {
                val updates = engine.switchLiveLanguage(mode)
                applyLiveUpdates(updates)
                if (mode != LanguageMode.AUTO) {
                    _messages.tryEmit("Язык потока: ${mode.label}")
                }
            }
        }
    }

    fun cycleLangMode(): LanguageMode {
        val next = when (_state.value.selectedLangMode) {
            LanguageMode.AUTO -> LanguageMode.RU
            LanguageMode.RU -> LanguageMode.EN
            LanguageMode.EN -> LanguageMode.AUTO
        }
        selectLangMode(next)
        return next
    }

    fun dismissRejection() {
        _state.update { it.copy(rejection = null) }
    }

    fun setOverlayRunning(active: Boolean) {
        _state.update { it.copy(overlayRunning = active) }
        if (active) {
            idleUnloadJob?.cancel()
            idleUnloadJob = null
        } else {
            scheduleIdleModelUnloadIfEligible()
        }
    }

    fun setSubtitlesVisible(visible: Boolean) {
        _state.update { it.copy(subtitlesVisible = visible) }
    }

    fun updateSubtitleMaxChars(chars: Int) {
        subtitleCharsPerLine = chars.coerceIn(18, 60)
        rebuildSubtitles(updateTimestamp = false)
    }

    @VisibleForTesting
    internal fun applyTestPreviewState(transform: (LiveSessionState) -> LiveSessionState) {
        _state.update { current -> transform(current) }
    }

    fun startMicRecording(context: Context = appContext) {
        if (!_state.value.engineReady || !engine.isModelsLoaded) {
            ensureModelsReady()
            _messages.tryEmit("Модели ещё загружаются")
            return
        }
        if (!voiceInputArbiter.acquire(VoiceInputArbiter.Owner.LIVE_SESSION)) {
            _messages.tryEmit("Микрофон занят голосовым вводом клавиатуры")
            return
        }
        idleUnloadJob?.cancel()
        idleUnloadJob = null
        val settings = settingsStore.settings.value
        scope.launch {
            prepareLiveState(TranscriptSource.MICROPHONE)
            engine.beginLiveSession(
                mode = _state.value.selectedLangMode,
                profile = hotwordsStore.profile.value,
                beam = settings.activeBeam,
                cinemaMode = settings.cinemaMode
            )
            LiveCaptureService.startMic(
                context = context,
                dspEnabled = settings.dspEnabled,
                micNoiseSuppressor = settings.micNoiseSuppressor
            )
        }
    }

    fun startSystemRecording(context: Context = appContext, resultCode: Int, data: Intent) {
        if (!_state.value.engineReady || !engine.isModelsLoaded) {
            ensureModelsReady()
            _messages.tryEmit("Модели ещё загружаются")
            return
        }
        if (!voiceInputArbiter.acquire(VoiceInputArbiter.Owner.LIVE_SESSION)) {
            _messages.tryEmit("Движок занят голосовым вводом клавиатуры")
            return
        }
        idleUnloadJob?.cancel()
        idleUnloadJob = null
        val settings = settingsStore.settings.value
        scope.launch {
            prepareLiveState(TranscriptSource.SYSTEM)
            engine.beginLiveSession(
                mode = _state.value.selectedLangMode,
                profile = hotwordsStore.profile.value,
                beam = settings.activeBeam,
                cinemaMode = settings.cinemaMode
            )
            LiveCaptureService.startSystem(
                context = context,
                resultCode = resultCode,
                data = data,
                dspEnabled = settings.dspEnabled
            )
        }
    }

    fun togglePauseRecording(context: Context = appContext) {
        if (_state.value.isPaused) {
            LiveCaptureService.resume(context)
        } else {
            LiveCaptureService.pause(context)
        }
    }

    fun finishRecording(context: Context = appContext) {
        discardingLive = false
        LiveCaptureService.stop(context)
    }

    fun discardRecording(context: Context = appContext) {
        discardingLive = true
        LiveCaptureService.stop(context)
        _messages.tryEmit("Запись сброшена")
    }

    fun addBookmarkNow() {
        val st = _state.value
        val time = st.elapsedSec
        val wordIdx = st.words.lastIndex.coerceAtLeast(-1)
        val snippet = st.words.takeLast(4).joinToString(" ") { it.text }.ifBlank { "Момент ${formatDuration(time)}" }
        val bm = Bookmark(
            id = UUID.randomUUID().toString(),
            timeSec = time,
            label = snippet.take(48),
            wordIndex = wordIdx
        )
        _state.update { it.copy(bookmarks = (it.bookmarks + bm).sortedBy { b -> b.timeSec }) }
        _messages.tryEmit("Метка добавлена: ${formatDuration(time)}")
    }

    fun bookmarkLiveWord(wordIndex: Int) {
        val st = _state.value
        val w = st.words.getOrNull(wordIndex) ?: return
        val bm = Bookmark(
            id = UUID.randomUUID().toString(),
            timeSec = w.start,
            label = w.text.take(48),
            wordIndex = wordIndex
        )
        _state.update { it.copy(bookmarks = (it.bookmarks + bm).sortedBy { b -> b.timeSec }) }
        st.lastRecord?.let { rec -> repo.addBookmark(rec.id, bm) }
        _messages.tryEmit("★ Метка на ${formatDuration(w.start)}")
    }

    fun editLiveWord(wordIndex: Int, newText: String) {
        val clean = newText.trim()
        if (clean.isEmpty()) return
        _state.update { st ->
            if (wordIndex !in st.words.indices) st
            else {
                val updated = st.words.toMutableList()
                updated[wordIndex] = updated[wordIndex].copy(text = clean)
                if (st.isRecording) {
                    if (wordIndex < archivedSessionWords.size) {
                        val arch = archivedSessionWords.toMutableList()
                        arch[wordIndex] = arch[wordIndex].copy(text = clean)
                        archivedSessionWords = arch
                    } else {
                        val localIdx = wordIndex - archivedSessionWords.size
                        if (localIdx in currentSessionWords.indices) {
                            val cur = currentSessionWords.toMutableList()
                            cur[localIdx] = cur[localIdx].copy(text = clean)
                            currentSessionWords = cur
                        }
                    }
                } else {
                    archivedSessionWords = updated
                    currentSessionWords = emptyList()
                }
                val updatedRec = st.lastRecord?.copy(words = updated)
                if (updatedRec != null) repo.upsert(updatedRec)
                st.copy(words = updated, lastRecord = updatedRec)
            }
        }
        rebuildSubtitles(updateTimestamp = false)
        _messages.tryEmit("Слово обновлено")
    }

    private fun prepareLiveState(source: TranscriptSource) {
        discardingLive = false
        rejectedLive = false
        liveSessionStartedAt = System.currentTimeMillis()
        pendingWavPath = null
        sessionTimeOffsetSec = 0f
        archivedSessionWords = emptyList()
        currentSessionWords = emptyList()
        _state.update {
            it.copy(
                selectedSource = source,
                isRecording = true,
                isPaused = false,
                isDetectingLang = true,
                detectedLang = "",
                elapsedSec = 0f,
                waveform = emptyList(),
                words = emptyList(),
                openPartial = emptyList(),
                tailPartial = emptyList(),
                bookmarks = emptyList(),
                rejection = null,
                lastRecord = null,
                subtitleLines = emptyList(),
                subtitleLastActivityMs = 0L
            )
        }
    }

    private suspend fun handleCaptureStatus(status: CaptureStatus) {
        if (status.error != null) {
            _messages.tryEmit(status.error)
            if (!status.isRunning && !liveWasRunning) {
                voiceInputArbiter.release(VoiceInputArbiter.Owner.LIVE_SESSION)
                scheduleIdleModelUnloadIfEligible()
                _state.update {
                    it.copy(
                        isRecording = false,
                        isPaused = false,
                        isDetectingLang = false
                    )
                }
            }
        }
        if (status.isRunning) {
            liveWasRunning = true
            pendingWavPath = status.wavPath
            _state.update {
                it.copy(
                    isRecording = true,
                    isPaused = status.isPaused,
                    elapsedSec = status.elapsedSec
                )
            }
        } else if (liveWasRunning) {
            liveWasRunning = false
            val shouldDiscard = discardingLive
            val wasRejected = rejectedLive
            val wavToFinish = status.wavPath ?: pendingWavPath
            discardingLive = false
            rejectedLive = false
            try {
                when {
                    wasRejected -> {
                        engine.abortLiveSession()
                        deleteQuietly(wavToFinish)
                        _state.update {
                            it.copy(
                                isRecording = false,
                                isPaused = false,
                                isDetectingLang = false,
                                openPartial = emptyList(),
                                tailPartial = emptyList()
                            )
                        }
                    }
                    shouldDiscard -> {
                        engine.abortLiveSession()
                        deleteQuietly(wavToFinish)
                        clearLiveState()
                    }
                    else -> {
                        finalizeLiveSession(wavToFinish, status.elapsedSec)
                    }
                }
            } finally {
                voiceInputArbiter.release(VoiceInputArbiter.Owner.LIVE_SESSION)
                scheduleIdleModelUnloadIfEligible()
            }
        }
    }

    private suspend fun handleCaptureChunk(chunk: CaptureChunk) {
        if (!_state.value.isRecording || _state.value.isPaused) return
        val peak = (chunk.rms * 4.2f).coerceIn(0.08f, 1f)
        _state.update { st ->
            st.copy(
                waveform = (st.waveform + peak).takeLast(96),
                elapsedSec = chunk.elapsedSec
            )
        }
        val updates = engine.pushLiveAudio(chunk.pcm16k)
        applyLiveUpdates(updates)
    }

    private suspend fun finalizeLiveSession(wavPath: String?, elapsedSec: Float) {
        val updates = engine.finishLiveSession()
        applyLiveUpdates(updates)

        val rules = hotwordsStore.profile.value.autoReplaces
        val cleanedWords = TextPostProcessor.processWords(_state.value.words, rules)

        _state.update {
            it.copy(
                isRecording = false,
                isPaused = false,
                isDetectingLang = false,
                words = cleanedWords,
                openPartial = emptyList(),
                tailPartial = emptyList()
            )
        }
        rebuildSubtitles(updateTimestamp = false)

        val st = _state.value
        if (st.rejection != null || cleanedWords.isEmpty()) {
            deleteQuietly(wavPath)
            return
        }

        val createdAt = liveSessionStartedAt.takeIf { it > 0L } ?: System.currentTimeMillis()
        val dateTitle = SimpleDateFormat("dd MMM HH:mm", Locale.forLanguageTag("ru")).format(Date(createdAt))
        val record = TranscriptRecord(
            id = UUID.randomUUID().toString(),
            title = "${st.selectedSource.label} · $dateTitle",
            createdAtMillis = createdAt,
            source = st.selectedSource,
            language = st.detectedLang.ifEmpty { "ru" },
            durationSec = maxOf(elapsedSec, cleanedWords.lastOrNull()?.end ?: 0f),
            words = cleanedWords,
            bookmarks = st.bookmarks,
            waveform = st.waveform,
            audioPath = wavPath
        )
        repo.upsert(record)
        _state.update { it.copy(lastRecord = record) }
        _messages.tryEmit("Сохранено в историю (${record.wordCount} сл.)")
    }

    private fun deleteQuietly(path: String?) {
        if (path.isNullOrBlank()) return
        runCatching { File(path).delete() }
    }

    private fun clearLiveState() {
        archivedSessionWords = emptyList()
        currentSessionWords = emptyList()
        sessionTimeOffsetSec = 0f
        _state.update {
            it.copy(
                isRecording = false,
                isPaused = false,
                isDetectingLang = false,
                detectedLang = "",
                elapsedSec = 0f,
                waveform = emptyList(),
                words = emptyList(),
                openPartial = emptyList(),
                tailPartial = emptyList(),
                bookmarks = emptyList(),
                rejection = null,
                subtitleLines = emptyList(),
                subtitleLastActivityMs = 0L
            )
        }
    }

    private fun shiftWords(words: List<TranscriptWord>, offsetSec: Float): List<TranscriptWord> {
        if (offsetSec <= 0.001f || words.isEmpty()) return words
        return words.map { w ->
            if (w.text == "\n" || w.text == "\n\n") w
            else w.copy(start = w.start + offsetSec, end = w.end + offsetSec)
        }
    }

    private fun applyLiveUpdates(updates: List<LiveAsrUpdate>) {
        if (updates.isEmpty()) return
        val rules = hotwordsStore.profile.value.autoReplaces
        var contentChanged = false
        for (u in updates) {
            when (u) {
                is LiveAsrUpdate.LanguageConfirmed -> {
                    _state.update {
                        it.copy(
                            isDetectingLang = false,
                            detectedLang = u.lang,
                            rejection = null
                        )
                    }
                }

                LiveAsrUpdate.SessionRolled -> {
                    archivedSessionWords = archivedSessionWords + currentSessionWords
                    currentSessionWords = emptyList()
                    sessionTimeOffsetSec = maxOf(
                        _state.value.elapsedSec,
                        archivedSessionWords.lastOrNull()?.end ?: 0f
                    )
                }

                is LiveAsrUpdate.Events -> {
                    val rollOffset = sessionTimeOffsetSec
                    _state.update { st ->
                        var sessionWords = currentSessionWords
                        var open = st.openPartial
                        var tail = st.tailPartial
                        var wordsChanged = false
                        for (ev in u.events) {
                            when (ev) {
                                is AsrEvent.Commit -> {
                                    sessionWords = sessionWords + shiftWords(ev.words, rollOffset)
                                    wordsChanged = true
                                }
                                is AsrEvent.Replace -> {
                                    sessionWords = shiftWords(ev.words, rollOffset)
                                    wordsChanged = true
                                }
                                is AsrEvent.Partial -> {
                                    open = shiftWords(ev.open, rollOffset)
                                    tail = shiftWords(ev.tail, rollOffset)
                                }
                                is AsrEvent.Eou -> Unit
                            }
                        }
                        contentChanged = true
                        if (wordsChanged) {
                            currentSessionWords = sessionWords
                            val combined = TextPostProcessor.processWords(archivedSessionWords + sessionWords, rules)
                            st.copy(
                                words = combined,
                                openPartial = open,
                                tailPartial = tail
                            )
                        } else {
                            // Preserve exact `words` list instance on partial-only updates to avoid O(N) churn & recomposition
                            st.copy(openPartial = open, tailPartial = tail)
                        }
                    }
                }

                is LiveAsrUpdate.UnsupportedLanguage -> {
                    archivedSessionWords = emptyList()
                    currentSessionWords = emptyList()
                    sessionTimeOffsetSec = 0f
                    _state.update {
                        it.copy(
                            isDetectingLang = false,
                            words = emptyList(),
                            openPartial = emptyList(),
                            tailPartial = emptyList(),
                            subtitleLines = emptyList(),
                            rejection = LiveRejectionState(
                                isNoSpeech = false,
                                detectedLang = u.detectedLang
                            )
                        )
                    }
                    if (_state.value.isRecording) {
                        rejectedLive = true
                        LiveCaptureService.stop(appContext)
                    }
                }

                LiveAsrUpdate.NoSpeech -> {
                    _state.update {
                        it.copy(
                            isDetectingLang = false,
                            rejection = LiveRejectionState(isNoSpeech = true)
                        )
                    }
                }

                is LiveAsrUpdate.Error -> {
                    _messages.tryEmit(u.message)
                }
            }
        }
        if (contentChanged) {
            rebuildSubtitles(updateTimestamp = true)
        }
    }

    private fun rebuildSubtitles(updateTimestamp: Boolean) {
        val st = _state.value
        val settings = settingsStore.settings.value
        val rules = hotwordsStore.profile.value.autoReplaces
        val now = System.currentTimeMillis()
        val snap = SubtitleCaptionBuffer.build(
            committedWords = st.words,
            openPartial = st.openPartial,
            tailPartial = st.tailPartial,
            maxLines = settings.subtitleMaxLines,
            maxCharsPerLine = subtitleCharsPerLine,
            rules = rules,
            nowMs = now
        )
        _state.update {
            it.copy(
                subtitleLines = snap.lines,
                subtitleLastActivityMs = if (updateTimestamp && snap.lines.isNotEmpty()) {
                    now
                } else {
                    it.subtitleLastActivityMs
                }
            )
        }
    }

    companion object {
        const val IDLE_UNLOAD_DELAY_MS = 180_000L
    }
}
